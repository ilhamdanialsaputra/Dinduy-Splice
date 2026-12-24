package id.dinduy.splice

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Template System: parser toleran, ekstraksi paket, lapisan baseOffset, macro slider, slot. */
class TemplateTest {
    @get:Rule val tmp = TemporaryFolder()

    private val canvas = CanvasSpec(563, 1000, "9:16", 9, 16)
    private val square = Asset("a1", "square", "image", "/x/square.jpg", w = 1000, h = 1000)
    private val wide = Asset("a2", "wide", "image", "/x/wide.jpg", w = 1600, h = 900)

    private fun photo(id: String = "c1", start: Double = 0.0) = cMedia(square, start, 4.0).copy(id = id, slotId = "hero")
    private fun project(vararg clips: Clip, controls: List<MacroControl>? = null) =
        Project("p", "t", canvas, tracks = clips.mapIndexed { i, c -> Track("t$i", listOf(c)) }, ts = 0L, controls = controls)
    private fun slide(c: Clip) = withKf(c, "x", listOf(0.0 to -400.0, 2.0 to 0.0), LIVE_EASE)

    /** bingkai terlihat di kanvas [kiri, atas, lebar, tinggi], untuk layer tanpa rotasi / skew */
    private fun window(p: Project, t: Double, id: String): DoubleArray {
        val l = renderFrame(p, t).first { it.c.id == id }
        val (bw, bh) = mediaBox(l.c.m!!, p.canvas.w.toFloat(), p.canvas.h.toFloat())
        val cp = l.cp ?: doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0)
        return doubleArrayOf(
            l.x + l.s * bw * (cp[0] - .5), l.y + l.s * bh * (cp[1] - .5),
            l.s * bw * (1 - cp[0] - cp[2]), l.s * bh * (1 - cp[1] - cp[3]),
        )
    }

    @Test fun newFieldsAreNotWrittenWhenUnused() {
        val json = Json { encodeDefaults = true }
        val text = json.encodeToString(Project.serializer(), project(cMedia(square, 0.0)))
        for (k in listOf("slotId", "textSlotId", "baseOffset", "controls")) assertFalse(k, k in text)
    }

    @Test fun parserSurvivesBrokenInput() {
        val src = """
        {"name":"Demo","canvas":{"rw":9,"rh":16},"tracks":[
          {"clips":[{"type":"media","dur":3,"slotId":"s1","speed":null,"hidden":"false","m":{"kind":"image","path":"assets/media/a.jpg"},
             "kf":{"x":[{"t":1,"v":0},{"t":0,"v":"-300","ease":{"t":"bezier","p":[0.1]}},{"v":5}]},
             "fx":{"mk":{"kind":"ellipse"},"wp":{"c":3,"p":[1,2]}},
             "efx":[{"id":"e1","type":"blur","p":{"rad":8}},{"id":"e2","type":"laser"}]}]},
          {"clips":[{"type":"text","dur":3,"textSlotId":"title","tx":{"text":"Halo","color":"#FF0000","size":"abc"}}]},
          {"clips":[{"dur":3,"sh":{"shape":"blob","fill":4294901760}}]}
        ],"controls":[{"id":"amp","value":5,"targets":[{"props":["x"]}]}]}
        """
        val warn = ArrayList<String>()
        val p = TemplateParser.parse(src, warn)
        val (media, text, shape) = p.tracks.map { it.clips[0] }
        assertEquals(listOf(0.0, 1.0), media.kf["x"]!!.map { it.t })
        assertEquals(-300.0, media.kf["x"]!![0].v, 1e-9)
        assertEquals(4, media.kf["x"]!![0].ease.p.size)
        assertEquals("native", media.m!!.fit)
        assertEquals(1.0, media.speed, 1e-9)
        assertTrue(media.fx!!.wp.p.isEmpty())
        assertEquals(1, media.efx.size)
        assertEquals(0xFFFF0000.toInt(), text.tx!!.color)
        assertEquals(120.0, text.tx!!.size, 1e-9)
        assertEquals("shape", shape.type)
        assertEquals("square", shape.sh!!.shape)
        assertEquals(0xFFFF0000.toInt(), shape.sh!!.fill)
        assertEquals(2.0, p.controls!![0].value, 1e-9)
        assertTrue(warn.isNotEmpty())
        assertEquals(563, p.canvas.w)
        renderFrame(p, .5)   // tidak boleh melempar
    }

    @Test(expected = TemplateException::class) fun parserRejectsNonJson() { TemplateParser.parse("halo", ArrayList()) }

    /* ---------------- paket ---------------- */

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }
    private val fakeProbe = object : AssetProbe { override fun probe(file: File, kind: String) = AssetInfo(1000, 1000, 0.0) }
    private fun manager(root: File) = TemplatePackageManager(root, fakeProbe, { name, _ -> name })

    @Test fun installsWrappedPackageWithFallbacks() {
        val json = """
        {"canvas":{"rw":9,"rh":16},"tracks":[
          {"clips":[{"type":"media","dur":2,"m":{"kind":"image","path":"assets/media/a.jpg"}}]},
          {"clips":[{"type":"media","dur":2,"m":{"kind":"video","path":"assets/media/gone.mp4"}}]},
          {"clips":[{"type":"text","dur":2,"tx":{"text":"A","font":"assets/fonts/good.ttf"}}]},
          {"clips":[{"type":"text","dur":2,"tx":{"text":"B","font":"assets/fonts/Nope-Mono.ttf"}}]},
          {"clips":[{"type":"text","dur":2,"tx":{"text":"C","font":"assets/fonts/broken.ttf"}}]}
        ]}"""
        val root = tmp.newFolder("templates")
        val bytes = zip(
            "Pack/project.json" to json.toByteArray(),
            "Pack/assets/media/a.jpg" to byteArrayOf(1, 2, 3),
            "Pack/assets/fonts/Good.ttf" to byteArrayOf(0, 1, 0, 0, 9),
            "Pack/assets/fonts/broken.ttf" to "not a font".toByteArray(),
            "__MACOSX/Pack/project.json" to byteArrayOf(0),
        )
        val r = manager(root).install(ByteArrayInputStream(bytes), now = 123L)
        val clips = r.project.tracks.map { it.clips[0] }
        assertEquals(r.dir.name, r.project.id)
        assertEquals(123L, r.project.ts)
        assertTrue(File(clips[0].m!!.path!!).isFile)
        assertTrue(clips[0].m!!.path!!.startsWith(r.dir.absolutePath))
        assertEquals("sample", clips[1].m!!.kind)
        assertNull(clips[1].m!!.path)
        assertTrue(File(clips[2].tx!!.font).isFile)
        assertEquals("mono", clips[3].tx!!.font)
        assertEquals("sans", clips[4].tx!!.font)
        assertEquals(3, r.warnings.size)
        assertEquals(listOf(r.dir.name), root.list()!!.toList())   // tidak ada folder staging tersisa

        TemplatePackageManager.removeUnused(root, listOf(r.project), listOf(r.project.withFreshIds().copy(id = "copy")))
        assertTrue(r.dir.isDirectory)
        TemplatePackageManager.removeUnused(root, listOf(r.project), emptyList())
        assertFalse(r.dir.exists())
    }

    @Test fun rejectsZipSlipAndLeavesNothing() {
        val root = tmp.newFolder("templates")
        try {
            manager(root).install(ByteArrayInputStream(zip("../../evil.txt" to byteArrayOf(1))))
            fail("harus ditolak")
        } catch (e: TemplateException) { /* benar */ }
        assertTrue(root.list()!!.isEmpty())
        assertFalse(File(root.parentFile, "evil.txt").exists())
    }

    @Test(expected = TemplateException::class) fun rejectsPackageWithoutProject() {
        manager(tmp.newFolder("t")).install(ByteArrayInputStream(zip("assets/a.txt" to byteArrayOf(1))))
    }

    @Test fun unsavedInstallIsDiscardable() {
        val root = tmp.newFolder("templates")
        val json = """{"tracks":[{"clips":[{"type":"text","dur":1,"tx":{"text":"A"}}]}]}"""
        val r = manager(root).install(ByteArrayInputStream(zip("project.json" to json.toByteArray())))
        assertEquals(listOf(r.dir), TemplatePackageManager.leftovers(root))
        TemplatePackageManager.discard(r)
        assertFalse(r.dir.exists())
    }

    @Test fun assetLookupStaysInsideAssets() {
        val dir = tmp.newFolder("d")
        File(dir, "assets").mkdirs(); File(dir, "assets/a.txt").writeText("x"); File(dir, "secret.txt").writeText("x")
        val l = AssetLookup(dir)
        assertNotNull(l.find("assets/a.txt")); assertNotNull(l.find("./A.TXT"))
        assertNull(l.find("../secret.txt")); assertNull(l.find("secret.txt")); assertNull(l.find(File(dir, "secret.txt").absolutePath))
    }

    /* ---------------- baseOffset ---------------- */

    @Test fun baseOffsetKeepsFrameAndKeyframes() {
        val plain = project(slide(photo()))
        val moved = plain.setSlotOffset("hero", MediaOffset(x = .1, s = 1.5))
        assertEquals(plain.tracks[0].clips[0].kf, moved.tracks[0].clips[0].kf)
        for (t in listOf(0.0, .7, 1.9, 3.0)) assertArrayEquals(window(plain, t, "c1"), window(moved, t, "c1"), 1e-6)
        val l = renderFrame(moved, 3.0)[0]
        assertEquals(1.5, l.s, 1e-9)
        assertEquals(56.3, l.x, 1e-3)
    }

    @Test fun baseOffsetKeepsMaskInPlace() {
        val masked = photo().copy(fx = FxSpec(mk = MaskSpec("ellipse")))
        val l = renderFrame(project(masked.copy(baseOffset = MediaOffset(.1, 0.0, 1.5))), 1.0)[0]
        val fx = l.fx!!
        assertEquals(0.0, l.x + l.s * fx.mx * 563, .01)
        assertEquals(.7 * 563, l.s * fx.mw * 563, .01)
    }

    @Test fun baseOffsetIsClampedSoFrameStaysFilled() {
        assertNull(clampedOffset(photo().copy(baseOffset = MediaOffset(x = .4))))   // tanpa zoom / crop tidak ada ruang geser
        assertEquals(.5, clampedOffset(photo().copy(baseOffset = MediaOffset(x = 9.0, s = 2.0)))!!.x, 1e-9)
    }

    /* ---------------- macro slider ---------------- */

    @Test fun macroScalesAmplitudeWithoutTouchingStoredKeys() {
        val ctl = MacroControl("amp", value = .5, targets = listOf(MacroTarget(listOf("x"))))
        val p = project(slide(photo()), controls = listOf(ctl))
        assertEquals(listOf(-200.0, 0.0), applyControls(p).tracks[0].clips[0].kf["x"]!!.map { it.v })
        assertEquals(-200.0, renderFrame(p, 0.0)[0].x, 1e-9)
        assertEquals(-400.0, p.tracks[0].clips[0].kf["x"]!![0].v, 1e-9)
        val neutral = p.setControl("amp", 1.0)
        assertSame(neutral, applyControls(neutral))
        assertNull(p.bakeControls().controls)
    }

    @Test fun macroScalesEffectIntensityWithinLimits() {
        val c = photo().copy(efx = listOf(Effect("e1", EFX_BLUR, p = mapOf("rad" to 20.0))))
        fun rad(v: Double) = applyControls(project(c, controls = listOf(MacroControl("b", value = v, max = 50.0, targets = listOf(MacroTarget(listOf("efx:blur")))))))
            .tracks[0].clips[0].efx[0].p["rad"]!!
        assertEquals(40.0, rad(2.0), 1e-9)
        assertEquals(100.0, rad(50.0), 1e-9)
        assertEquals(0.0, rad(0.0), 1e-9)
    }

    @Test fun splitKeepsSlotAndMacroTarget() {
        val ctl = MacroControl("amp", value = .5, targets = listOf(MacroTarget(listOf("x"), clipIds = listOf("c1"))))
        val (p, right) = splitClip(project(slide(photo()), controls = listOf(ctl)), 1.0, "c1")!!
        assertEquals(listOf("c1", right), p.controls!![0].targets[0].clipIds)
        assertEquals(2, p.mediaSlots().single().clips.size)
        val copy = p.withFreshIds()
        assertEquals(copy.tracks.flatMap { t -> t.clips.map { it.id } }, copy.controls!![0].targets[0].clipIds)
    }

    /* ---------------- ganti isi slot ---------------- */

    @Test fun replacingSlotKeepsFrameAcrossAspectRatios() {
        val before = project(slide(photo("c1")), photo("c2", start = 4.0).copy(baseOffset = MediaOffset(s = 2.0)))
        val r = before.replaceMediaSlot("hero", wide)
        assertEquals(2, r.replaced)
        for (t in listOf(0.0, 1.0, 3.0)) assertArrayEquals(window(before, t, "c1"), window(r.project, t, "c1"), .01)
        val c = r.project.tracks[0].clips[0]
        assertEquals("/x/wide.jpg", c.m!!.path)
        assertEquals(before.tracks[0].clips[0].kf["x"], c.kf["x"])
        assertNull(r.project.tracks[1].clips[0].baseOffset)
        // ganti balik: skala dan crop kembali seperti semula (galat tidak menumpuk)
        val back = r.project.replaceMediaSlot("hero", square).project.tracks[0].clips[0]
        assertEquals(1.0, back.base.s, 1e-3)
        assertEquals(0.0, back.m!!.cl, 1e-3)
    }

    @Test fun replacingTextSlotChangesEveryStackedLayer() {
        val a = cText("Lama", 0.0, 2.0).copy(textSlotId = "title")
        val b = cText("Lama", 0.0, 2.0).copy(textSlotId = "title")
        val other = cText("Tetap", 0.0, 2.0)
        val p = project(a, b, other).replaceTextSlot("title", "Baru")
        assertEquals(listOf("Baru", "Baru", "Tetap"), p.tracks.map { it.clips[0].tx!!.text })
        assertEquals(2, p.textSlots().single().clips.size)
    }
}
