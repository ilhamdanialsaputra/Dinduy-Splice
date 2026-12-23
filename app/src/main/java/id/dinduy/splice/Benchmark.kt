package id.dinduy.splice

import android.content.Context
import java.io.File
import kotlin.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Proyek stress test yang SELALU sama (tanpa acak, id tetap). Muat ulang = kembali ke kondisi awal. Jangan ubah tanpa menaikkan versi. */
private const val DUR = 30.0
private val COL = intArrayOf(0xFFFF4D6D.toInt(), 0xFFFFD60A.toInt(), 0xFF00E5A8.toInt(), 0xFF3A86FF.toInt(), 0xFF9D4EDD.toInt(), 0xFFFFFFFF.toInt())
private fun col(i: Int) = COL[i % COL.size]

/** keyframe tiap [step] dtk, berayun di sekitar [mid] */
private fun wave(dur: Double, mid: Double, amp: Double, phase: Int, step: Double = .5) =
    (0..(dur / step).toInt()).map { Kf(it * step, mid + amp * sin(it * .9 + phase)) }

private fun grad(id: String, i: Int, radial: Boolean = false) =
    Fill(id, if (radial) "radial" else "linear", col(i), listOf(GStop("${id}a", 0.0, col(i)), GStop("${id}b", 1.0, col(i + 2))))

private fun efx(id: String) = EFX_DEFS.filter { it.type != EFX_LUT && it.type != EFX_FILTER }
    .map { d -> Effect("$id-${d.type}", d.type, p = d.params.associate { it.k to it.init }) }

private fun benchProject(video: Asset): Project {
    fun media(id: String) = Clip(id, "media", "Bench video", 0.0, DUR, m = mediaOf(video))

    val bg = media("bg").copy(efx = efx("bg"))

    // 4 video tambahan = 5 decoder sekaligus, tiap satu mask beranimasi + blend + warp
    val masks = listOf("rect", "ellipse", "star", "pen")
    val blends = listOf("normal", "screen", "overlay", "multiply")
    val pen = listOf(PenNode(0.0, -.5, -.3, 0.0, .3, 0.0), PenNode(.5, 0.0, 0.0, -.3, 0.0, .3), PenNode(0.0, .5, .3, 0.0, -.3, 0.0), PenNode(-.5, 0.0, 0.0, .3, 0.0, -.3))
    val pips = masks.mapIndexed { i, kind ->
        val x = if (i % 2 == 0) -260.0 else 260.0; val y = if (i < 2) -140.0 else 140.0
        val mk = MaskSpec(kind = kind, pen = if (kind == "pen") pen else emptyList(), w = .8, h = .8, f = .05)
        val warp = WarpSpec(4, List(32) { n -> sin(n * 1.7 + i) * .04 })
        media("pip$i").copy(
            inn = 1.0 + i * 1.3, speed = if (i % 2 == 0) 1.0 else 1.25, au = AudioSpec(mute = true), bm = blends[i], base = Base(x, y, .45),
            fx = FxSpec(mk = mk, wp = warp), efx = efx("pip$i").take(3),
            kf = mapOf("x" to wave(DUR, x, 60.0, i), "r" to wave(DUR, 0.0, 12.0, i), "mr" to wave(DUR, 0.0, 90.0, i), "mf" to wave(DUR, .08, .07, i), "mx" to wave(DUR, .5, .08, i)),
        )
    }

    // 16 shape: 2 fill gradient + stroke putus-putus; separuhnya stroke di BAWAH fill
    val kinds = SHAPES.keys.filter { it != "path" }
    fun shape(i: Int): Clip {
        val a = "s${i}f"; val b = "s${i}g"; val k = "s${i}k"
        val x = -420.0 + (i % 8) * 120; val y = if (i < 8) -200.0 else 200.0
        val ext = ShapeExt(
            fills = listOf(grad(a, i), grad(b, i + 1, true).copy()), order = if (i % 2 == 0) listOf(k, a, b) else emptyList(),
            strokes = listOf(StrokeSpec(k, grad("${k}p", i + 3), w = 12.0, dash = 18.0, gap = 8.0)),
        )
        return Clip("shape$i", "shape", "Shape $i", 0.0, DUR, base = Base(x, y, .35, o = .85), sh = ShapeSpec(kinds[i % kinds.size], col(i), ext = ext),
            kf = mapOf("y" to wave(DUR, y, 90.0, i), "r" to wave(DUR, 0.0, 180.0, i), "s" to wave(DUR, .35, .12, i),
                "f:$a:a" to wave(DUR, 180.0, 180.0, i), "k:$k:w" to wave(DUR, 12.0, 8.0, i)))
    }

    // 6 baris teks, ganti klip tiap 3 dtk supaya animasi per huruf jalan terus
    val styles = listOf("pop", "slide", "fade", "type")
    val texts = (0 until 6).map { r ->
        Track("tt$r", (0 until 10).map { n ->
            val id = "tx$r-$n"
            val ext = TextExt(fill = grad("${id}f", r + n), stroke = StrokeSpec("${id}k", Fill("${id}kf", "solid", 0xFF101010.toInt()), w = 5.0),
                shadow = ShadowSpec("${id}d", blur = 14.0), anim = TextAnim(style = styles[(r + n) % 4]), over = r % 2 == 1)
            Clip(id, "text", "Text", n * 3.0, 3.0, base = Base(0.0, -210.0 + r * 84),
                tx = TextSpec("BENCHMARK DINDUY SPLICE ${r + 1}.${n + 1}", size = 54.0, ext = ext),
                kf = mapOf("x" to wave(3.0, 0.0, 120.0, r, .25), "r" to wave(3.0, 0.0, 6.0, n, .25)))
        })
    }

    // setengah shape dibungkus group (render offscreen + blend + efek)
    val group = Clip("grp", GROUP, "Bench group", 0.0, DUR, children = (8 until 16).map { Track("gt$it", listOf(shape(it))) },
        bm = "screen", efx = efx("grp").take(2), kf = mapOf("r" to wave(DUR, 0.0, 8.0, 2), "s" to wave(DUR, 1.0, .1, 4)))

    // indeks 0 = lapis teratas
    val tracks = texts + (0 until 8).map { Track("st$it", listOf(shape(it))) } + Track("g", listOf(group)) +
        pips.mapIndexed { i, c -> Track("pt$i", listOf(c)) } + Track("bgt", listOf(bg))
    return Project("bench-v2", "BENCHMARK v2", CanvasSpec(1000, 563, "16:9", 16, 9), 30, tracks, System.currentTimeMillis())
}

suspend fun installBenchmark(ctx: Context) {
    val file = File(ctx.filesDir, "benchmark_v2.mp4")
    withContext(Dispatchers.IO) { ctx.assets.open("benchmark.mp4").use { i -> file.outputStream().use { i.copyTo(it) } } }
    val video = Asset("bench-video", "benchmark.mp4", "video", file.absolutePath, dur = 43.43, w = 768, h = 576)
    (ctx.applicationContext as App).repo.save(benchProject(video))
}
