package id.dinduy.splice

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLES30
import java.io.File
import kotlin.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Proyek benchmark yang SELALU sama. Satu segmen = satu fitur di atas video dasar, lalu semuanya sekaligus. */
const val BENCH_ID = "bench-v3"
private val COL = intArrayOf(0xFFFF4D6D.toInt(), 0xFFFFD60A.toInt(), 0xFF00E5A8.toInt(), 0xFF3A86FF.toInt(), 0xFF9D4EDD.toInt(), 0xFFFFFFFF.toInt())
private fun col(i: Int) = COL[i % COL.size]

/** keyframe tiap [step] dtk, berayun di sekitar [mid] */
private fun wave(dur: Double, mid: Double, amp: Double, phase: Int, step: Double = .5) =
    (0..(dur / step).toInt()).map { Kf(it * step, mid + amp * sin(it * .9 + phase)) }

private fun grad(id: String, i: Int, radial: Boolean = false) =
    Fill(id, if (radial) "radial" else "linear", col(i), listOf(GStop("${id}a", 0.0, col(i)), GStop("${id}b", 1.0, col(i + 2))))

private typealias Rows = List<List<Clip>>   // bawah -> atas, satu daftar = satu track
private class BSeg(val name: String, val dur: Double, val build: (s: Double, d: Double, v: Asset, id: String) -> Rows)

private fun vid(v: Asset, id: String, s: Double, d: Double, inn: Double = 0.0) =
    Clip(id, "media", "Bench video", s, d, inn = inn, m = mediaOf(v), au = AudioSpec(mute = true))

private fun fx(id: String, type: String): Effect {
    val def = EFX_DEFS.first { it.type == type }
    // nilai digeser dari netral supaya pass-nya benar-benar jalan
    val p = def.params.mapIndexed { i, q -> q.k to if (q.init != q.def || (type == EFX_CURVE && i > 0)) q.init else q.def + (q.max - q.def) * .25 }.toMap()
    return Effect("$id-$type", type, p = p, ref = if (type == EFX_FILTER) presetRef(COLOR_PRESETS.first().id) else "")
}

private fun texts(s: Double, d: Double, id: String): Rows = (0 until 6).map { i ->
    val k = "$id-t$i"
    val ext = TextExt(align = if (i == 2) "justify" else "center", fill = grad("${k}f", i, i % 3 == 0),
        stroke = StrokeSpec("${k}k", Fill("${k}kf", "solid", 0xFF101010.toInt()), w = 5.0), shadow = ShadowSpec("${k}d", blur = 14.0),
        anim = TextAnim(unit = listOf("char", "word", "line")[i % 3], style = listOf("pop", "slide", "fade", "type")[i % 4],
            order = listOf("fwd", "rev", "mid", "rand")[i % 4], out = i % 2 == 1, dur = d / 2),
        over = i % 2 == 1, onPath = i == 5,
        path = if (i == 5) listOf(VNode("${k}p", -.4, 0.0, ox = .2, oy = -.3), VNode("${k}q", .4, 0.0, ix = -.2, iy = -.3)) else emptyList())
    listOf(Clip(k, "text", "Text", s, d, base = Base(0.0, -210.0 + i * 84), tx = TextSpec("BENCHMARK DINDUY SPLICE ${i + 1}", size = 52.0, bg = i == 3, ext = ext),
        kf = mapOf("x" to wave(d, 0.0, 120.0, i, .25))))
}

private fun shapes(s: Double, d: Double, id: String): Rows = (0 until 16).map { i ->
    val k = "$id-s$i"
    val x = -420.0 + (i % 8) * 120; val y = if (i < 8) -170.0 else 170.0
    val kinds = SHAPES.keys.filter { it != "path" && it != NULL_SHAPE }
    val vp = if (i == 15) listOf(VNode("${k}a", -.5, -.4), VNode("${k}b", .5, -.2, ox = .2, oy = .3), VNode("${k}c", 0.0, .5)) else emptyList()
    val ext = ShapeExt(listOf(grad("${k}f", i), grad("${k}g", i + 1, true)), listOf(StrokeSpec("${k}k", grad("${k}p", i + 3), w = 12.0,
        dash = if (i % 2 == 0) 18.0 else 0.0, gap = 8.0, cap = listOf("butt", "round", "square")[i % 3], join = listOf("miter", "round", "bevel")[i % 3])),
        vp = vp, order = if (i % 2 == 0) listOf("${k}k", "${k}f", "${k}g") else emptyList())
    listOf(Clip(k, "shape", "Shape", s, d, base = Base(x, y, .35, o = .85), sh = ShapeSpec(if (i == 15) "path" else kinds[i % kinds.size], col(i), ext = ext),
        kf = mapOf("y" to wave(d, y, 90.0, i), "r" to wave(d, 0.0, 180.0, i), "f:${k}f:a" to wave(d, 180.0, 180.0, i), "k:${k}k:w" to wave(d, 12.0, 8.0, i))))
}

private fun pips(s: Double, d: Double, v: Asset, id: String, make: (Int, Clip) -> Clip): Rows = (0 until 4).map { i ->
    val x = if (i % 2 == 0) -240.0 else 240.0; val y = if (i < 2) -130.0 else 130.0
    listOf(make(i, vid(v, "$id-p$i", s, d, 4.0 + i * 3).copy(base = Base(x, y, .45))))
}

private fun masks(s: Double, d: Double, v: Asset, id: String): Rows = pips(s, d, v, id) { i, c ->
    val pen = listOf(PenNode(0.0, -.5, -.3, 0.0, .3, 0.0), PenNode(.5, 0.0, 0.0, -.3, 0.0, .3), PenNode(0.0, .5, .3, 0.0, -.3, 0.0), PenNode(-.5, 0.0, 0.0, .3, 0.0, -.3))
    val kind = listOf("rect", "ellipse", "star", "pen")[i]
    val more = listOf(MaskSpec(kind = "ellipse", op = "sub", w = .3, h = .3), MaskSpec(kind = "rect", op = "int", w = .9, h = .6, f = .1), MaskSpec(kind = "poly", op = "add", x = .8, w = .3, h = .3))
    c.copy(fx = FxSpec(MaskSpec(kind = kind, pen = if (kind == "pen") pen else emptyList(), w = .8, h = .8, inv = i == 1), more = if (i == 0) more else emptyList()),
        kf = mapOf("mr" to wave(d, 0.0, 90.0, i, .25), "mf" to wave(d, .08, .07, i, .25), "mx" to wave(d, .5, .1, i, .25)))
}

private fun warps(s: Double, d: Double, v: Asset, id: String): Rows = pips(s, d, v, id) { i, c ->
    c.copy(fx = FxSpec(wp = WarpSpec(3 + i % 3, List((3 + i % 3) * (3 + i % 3) * 2) { sin(it * 1.7 + i) * .05 })),
        kf = mapOf("w0x" to wave(d, 0.0, .15, i, .25), "w3y" to wave(d, 0.0, .15, i + 1, .25)))
}

private fun plan(): List<BSeg> = buildList {
    add(BSeg("video saja (patokan)", 3.0) { _, _, _, _ -> emptyList() })
    add(BSeg("teks + animasi + path", 3.0) { s, d, _, id -> texts(s, d, id) })
    add(BSeg("shape + fill/stroke", 3.0) { s, d, _, id -> shapes(s, d, id) })
    add(BSeg("mask x4 + tumpukan", 3.0) { s, d, v, id -> masks(s, d, v, id) })
    add(BSeg("warp x4", 3.0) { s, d, v, id -> warps(s, d, v, id) })
    add(BSeg("chroma key x4", 3.0) { s, d, v, id -> pips(s, d, v, id) { _, c -> c.copy(fx = FxSpec(ky = KeySpec(mode = "chroma"))) } })
    add(BSeg("semua blend mode", 3.0) { s, d, _, id -> BLEND_MODES.mapIndexed { i, b ->
        listOf(Clip("$id-b$i", "shape", "Blend", s, d, base = Base(-420.0 + (i % 7) * 140, if (i < 7) -100.0 else 100.0, .6), sh = ShapeSpec("circle", col(i)), bm = b.id)) } })
    add(BSeg("semua transisi", 7.0) { s, _, v, id -> listOf(TRANS.mapIndexed { i, t -> vid(v, "$id-x$i", s + i, 1.0, 2.0 + i * 4).copy(trans = Trans(t.first, .8)) }) })
    add(BSeg("reverse, ramp, freeze, audio", 3.0) { s, d, v, id -> pips(s, d, v, id) { i, c -> when (i) {
        0 -> c.copy(tm = TimeSpec(rev = true))
        1 -> c.copy(tm = TimeSpec(ramp = listOf(RampPt(0.0, .5), RampPt(10.0, 2.0), RampPt(30.0, .5))))
        2 -> c.copy(tm = TimeSpec(frz = true))
        else -> c.copy(speed = 2.0, au = AudioSpec(fi = 1.0, fo = 1.0, pit = 3.0), kf = mapOf("v" to wave(d, .7, .3, 0)))
    } } })
    add(BSeg("group, parenting, crop, skew", 3.0) { s, d, v, id ->
        val parent = Clip("$id-par", "shape", "Parent", s, d, base = Base(-200.0, 0.0, .5), sh = ShapeSpec("square", col(2)), kf = mapOf("r" to wave(d, 0.0, 45.0, 1)))
        val child = Clip("$id-ch", "shape", "Child", s, d, base = Base(-100.0, 80.0, .25), sh = ShapeSpec("circle", col(3)), par = ParentLink(parent.id, -200.0, 0.0, .5, 0.0))
        val crop = vid(v, "$id-cr", s, d, 8.0).let { it.copy(m = it.m!!.copy(cl = .15, ct = .1, cr = .15, cb = .1, cq = .5), base = Base(230.0, 0.0, .6, skx = 15.0, ar = .8)) }
        val group = Clip("$id-g", GROUP, "Group", s, d, children = shapes(0.0, d, "$id-gs").take(8).mapIndexed { i, r -> Track("$id-gt$i", r) },
            kf = mapOf("r" to wave(d, 0.0, 10.0, 2)), efx = listOf(fx("$id-g", EFX_BLUR)))
        listOf(listOf(crop), listOf(parent), listOf(child), listOf(group))
    })
    for (def in EFX_DEFS) if (def.type != EFX_LUT) add(BSeg("efek: ${def.name}", 2.0) { s, d, v, id -> listOf(listOf(vid(v, "$id-e", s, d, 12.0).copy(efx = listOf(fx(id, def.type))))) })
    add(BSeg("SEMUA SEKALIGUS", 6.0) { s, d, v, id ->
        listOf(listOf(vid(v, "$id-base", s, d, 1.0).copy(efx = EFX_DEFS.filter { it.type != EFX_LUT }.map { fx(id, it.type) }))) +
            masks(s, d, v, "$id-m") + warps(s, d, v, "$id-w") + shapes(s, d, "$id-s") + texts(s, d, "$id-t")
    })
}

private fun benchProject(video: Asset): Project {
    var at = 0.0
    val rows = ArrayList<List<Clip>>()
    plan().forEachIndexed { n, g ->
        // video dasar ada di setiap segmen supaya selisih ke "patokan" = biaya fiturnya (segmen transisi membawa videonya sendiri)
        if (g.name != "semua transisi" && g.name != "SEMUA SEKALIGUS") rows.add(listOf(vid(video, "g$n-base", at, g.dur, 1.0)))
        rows.addAll(g.build(at, g.dur, video, "g$n"))
        at += g.dur
    }
    val tracks = rows.mapIndexed { i, c -> Track("tr$i", c) }.asReversed()
    return Project(BENCH_ID, "BENCHMARK v3", CanvasSpec(1000, 563, "16:9", 16, 9), 30, tracks, System.currentTimeMillis())
}

/* Tahap yang diukur per frame (waktu CPU di thread GL, ms/frame). Waktu GPU diukur terpisah oleh [GpuTimer]. */
internal const val ST_VIDEO = 0; internal const val ST_PREROLL = 1; internal const val ST_EVAL = 2; internal const val ST_TEXT = 3; internal const val ST_MASK = 4
internal const val ST_SHAPE = 5; internal const val ST_DRAW = 6; internal const val ST_FX = 7; internal const val ST_BLEND = 8; internal const val ST_SWAP = 9
private val ST_NAMES = arrayOf("video", "preroll", "eval", "teks", "mask", "shape", "gambar", "efek", "blend", "swap")

private const val BENCH_ROUNDS = 3

/** Median, terendah, tertinggi. [v] tidak boleh kosong. */
internal fun medianRange(v: List<Double>): Triple<Double, Double, Double> {
    val s = v.sorted(); val n = s.size
    val med = if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    return Triple(med, s.first(), s.last())
}

/**
 * Statistik per segmen selama proyek benchmark diputar; masuk ke "Copy report".
 * Satu sesi = 1 putaran pemanasan (dibuang: proxy, cache, self-test) + [BENCH_ROUNDS] putaran terukur. Putaran dihitung hanya bila mulai dari 0
 * dan sampai ujung. Editor mengulang otomatis sampai [done].
 */
object BenchLog {
    private class S {
        var frames = 0; var n = 0; var wall = 0L; var gl = 0L; var glMax = 0L; var layers = 0; var heat = 0
        val stage = LongArray(ST_NAMES.size); var gpu = 0L; var gpuN = 0
        val mask = LongArray(3); var text = 0L; var shape = 0L; var shapeN = 0; var atlasN = 0; var shapeGl = 0L; var respec = 0; var deferred = 0
    }
    private val segs by lazy { plan() }
    private val total by lazy { segs.sumOf { it.dur } }
    private val results = ArrayList<Map<Int, S>>()
    private var round = HashMap<Int, S>()
    private var roundNo = 0; private var fromStart = false; private var closed = false
    private var cur = -1; private var lastT = 0.0; private var lastNs = 0L
    private var active = false; private var started = false
    @Volatile var done = false; private set

    @Synchronized fun reset() {
        results.clear(); round = HashMap(); roundNo = 0; fromStart = false; closed = false
        lastT = 0.0; lastNs = 0L; active = false; started = false; done = false
    }

    @Synchronized fun begin(t: Double) {
        if (!started || (t < 1.0 && lastT > 2.0)) { round = HashMap(); lastNs = 0L; closed = false; fromStart = t < 1.0; started = true }
        lastT = t
        if (t >= total - 1e-3) { active = false; return }     // frame di ujung proyek kosong (0 layer): tidak dihitung
        var end = 0.0; cur = segs.indexOfFirst { end += it.dur; t < end }
        if (cur < 0) cur = segs.lastIndex
        active = true
    }

    private fun seg(): S? = if (active) round.getOrPut(cur) { S() } else null

    @Synchronized fun end(gl: Long, swap: Long, layers: Int, heat: Int) {
        val s = seg() ?: return
        val now = System.nanoTime()
        if (lastNs != 0L && now - lastNs < 2_000_000_000L) { s.wall += now - lastNs; s.n++ }
        lastNs = now
        s.frames++; s.gl += gl; s.glMax = maxOf(s.glMax, gl); s.layers = maxOf(s.layers, layers); s.heat = maxOf(s.heat, heat); s.stage[ST_SWAP] += swap
        active = false
        if (!closed && fromStart && lastT >= total - .5) {
            closed = true
            if (roundNo > 0) { results.add(round); if (results.size > BENCH_ROUNDS) results.removeAt(0) }
            roundNo++
            if (results.size >= BENCH_ROUNDS) done = true
        }
    }

    @Synchronized fun stage(id: Int, ns: Long) { val s = seg() ?: return; s.stage[id] += ns }
    @Synchronized fun maskSplit(ns: LongArray) { val s = seg() ?: return; for (i in 0 until 3) s.mask[i] += ns[i] }
    @Synchronized fun deferred(on: Boolean) { val s = seg() ?: return; if (on) s.deferred++ }
    @Synchronized fun atlasHit() { val s = seg() ?: return; s.atlasN++ }
    @Synchronized fun raster(type: String, ns: Long) {
        val s = seg() ?: return
        when (type) {
            "text" -> s.text += ns
            "shape" -> { s.shape += ns; s.shapeN++; s.shapeGl += richGlNs; richGlNs = 0L; s.respec += richRespec; richRespec = 0 }
        }
    }
    /** Tujuan hasil timer GPU: hasilnya baru datang beberapa frame kemudian. */
    @Synchronized fun gpuTarget(): Any? = seg()
    @Synchronized fun gpu(target: Any?, ns: Long) { val s = target as? S ?: return; s.gpu += ns; s.gpuN++ }

    private fun f(v: Double) = String.format(java.util.Locale.US, "%.1f", v)
    private fun range(v: List<Double>): String {
        if (v.isEmpty()) return "-"
        val (m, lo, hi) = medianRange(v)
        return if (v.size == 1) f(m) else "${f(m)} [${f(lo)}-${f(hi)}]"
    }

    private fun table(): String = buildString {
        val rounds: List<Map<Int, S>> = if (results.isEmpty()) listOf(round) else results
        append("engine=v10\n=== BENCHMARK v3 per segmen (target 30 fps = 33 ms/frame, resolusi dikunci penuh) ===\n")
        if (results.isEmpty()) append("BELUM LENGKAP: putaran pemanasan atau belum ada putaran penuh, jangan dipakai membandingkan\n")
        else append("putaran terukur: ${results.size}/$BENCH_ROUNDS (pemanasan dibuang). Angka = median [terendah-tertinggi]; preview dibatasi fps proyek, lihat gl / gpu untuk sisa ruang\n")
        var at = 0.0
        segs.forEachIndexed { i, g ->
            append("${at.toInt()}s ${g.name}")
            at += g.dur
            val l = rounds.mapNotNull { it[i] }.filter { it.n > 0 && it.wall > 0L && it.frames > 0 }
            if (l.isEmpty()) { append(": belum diputar\n"); return@forEachIndexed }
            fun per(x: (S) -> Double) = l.map { x(it) / it.frames }
            fun med(x: (S) -> Double) = medianRange(per(x)).first
            val gpu = l.filter { it.gpuN > 0 }.map { it.gpu / 1e6 / it.gpuN }
            append("\n  fps ${range(l.map { it.n * 1e9 / it.wall })} | gl ${range(per { it.gl / 1e6 })} maks ${f(l.maxOf { it.glMax } / 1e6)} | gpu ${range(gpu)} | layer ${l.maxOf { it.layers }} | thermal ${l.joinToString("/") { it.heat.toString() }}\n  ms:")
            for (k in ST_NAMES.indices) append(" ${ST_NAMES[k]} ${f(med { it.stage[k] / 1e6 })}")
            if (l.any { s -> s.mask.sum() > 0L }) append("\n  mask rinci: ikat ${f(med { it.mask[0] / 1e6 })} unggah ${f(med { it.mask[1] / 1e6 })} gambar ${f(med { it.mask[2] / 1e6 })}")
            append("\n  raster teks ${f(med { it.text / 1e6 })} | shape ${f(med { it.shapeN.toDouble() })}x ${f(med { it.shape / 1e6 })}ms (GL ${f(med { it.shapeGl / 1e6 })}, atlas ${f(med { it.atlasN.toDouble() })}x, alokasi ${f(med { it.respec.toDouble() })}x) | tunda ${f(med { it.deferred * 100.0 })}%\n")
        }
    }

    @Synchronized fun report(): String = if (!started) "" else table()
}

/** Waktu GPU satu frame lewat GL_EXT_disjoint_timer_query (bila perangkat punya). Semua dipanggil di thread GL; hanya dipakai saat benchmark. */
internal class GpuTimer {
    private var supported: Boolean? = null
    private val ids = IntArray(SLOTS); private val target = arrayOfNulls<Any>(SLOTS); private val pending = BooleanArray(SLOTS)
    private var head = 0; private var open = false
    private val v = IntArray(1)

    fun begin() {
        if (supported == null) {
            val ok = GLES20.glGetString(GLES20.GL_EXTENSIONS)?.contains("GL_EXT_disjoint_timer_query") == true
            if (ok) GLES30.glGenQueries(SLOTS, ids, 0)
            Diag.log("timer GPU: " + (if (ok) "tersedia" else "tidak didukung"))
            supported = ok
        }
        if (supported != true) return
        poll()
        if (pending[head]) return      // GPU tertinggal jauh: frame ini tidak diukur
        target[head] = BenchLog.gpuTarget()
        GLES30.glBeginQuery(TIME_ELAPSED, ids[head]); open = true
    }

    fun end() {
        if (!open) return
        GLES30.glEndQuery(TIME_ELAPSED); open = false
        pending[head] = true; head = (head + 1) % SLOTS
    }

    private fun poll() {
        GLES20.glGetIntegerv(GPU_DISJOINT, v, 0)
        val disjoint = v[0] != 0       // frekuensi GPU berubah di tengah ukur: hasil dibuang
        for (i in 0 until SLOTS) {
            if (!pending[i]) continue
            GLES30.glGetQueryObjectuiv(ids[i], GLES30.GL_QUERY_RESULT_AVAILABLE, v, 0)
            if (v[0] == 0) continue
            GLES30.glGetQueryObjectuiv(ids[i], GLES30.GL_QUERY_RESULT, v, 0)
            pending[i] = false
            if (!disjoint) BenchLog.gpu(target[i], v[0].toLong() and 0xFFFFFFFFL)
        }
    }

    /** konteks GL hilang: objek query ikut hilang */
    fun reset() { supported = null; pending.fill(false); head = 0; open = false }

    private companion object { const val SLOTS = 6; const val TIME_ELAPSED = 0x88BF; const val GPU_DISJOINT = 0x8FBB }
}

suspend fun installBenchmark(ctx: Context) {
    val file = File(ctx.filesDir, "benchmark_v3.mp4")
    withContext(Dispatchers.IO) { ctx.assets.open("benchmark.mp4").use { i -> file.outputStream().use { i.copyTo(it) } } }
    val video = Asset("bench-video", "benchmark.mp4", "video", file.absolutePath, dur = 43.43, w = 768, h = 576)
    (ctx.applicationContext as App).repo.save(benchProject(video))
}
