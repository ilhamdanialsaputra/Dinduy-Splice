package id.dinduy.splice

import android.graphics.Bitmap
import android.graphics.RectF
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLUtils
import kotlin.math.*

/* =====================================================================================
 * GlCompositor.kt — kompositor GL SATU-SATUNYA: dipakai PreviewEngine (layar) dan export
 * (Surface encoder). Digambar dengan kode yang sama => hasil identik. Dipanggil dari satu
 * thread yang memegang konteks EGL.
 * ===================================================================================== */

internal interface VideoTex {
    val oes: Boolean
    val tex: Int
    val texM: FloatArray
    val dispW: Int
    val dispH: Int
    val hasFrame: Boolean
}

internal interface CompEnv {
    /** Tekstur video untuk layer ini (sudah di-latch di thread GL), atau null -> placeholder. */
    fun videoFor(l: Layer): VideoTex?
    fun isMissing(l: Layer): Boolean
    fun isMissingPath(path: String): Boolean
    fun addMissing(path: String)
    /** Muat gambar; [done] dipanggil di thread GL (preview: async, export: langsung). */
    fun loadImage(path: String, done: (Bitmap?) -> Unit)
    fun redraw()
}

internal class PvRaster {
    var tex = 0; var tw = 0; var th = 0
    var aw = 0; var ah = 0   // ukuran penyimpanan tekstur yang sudah dialokasikan (jalur Skia maupun GPU)
    var l = 0f; var t = 0f; var r = 0f; var b = 0f
    var bw = 0f; var bh = 0f
    var bmp: Bitmap? = null
    val sig = DoubleArray(10); var sigA: String? = null; var sigB: String? = null
    /** kualitas turun selama playback bila isi berubah tiap frame: 0 penuh, 1 separuh resolusi */
    var lod = 0; var chg = 0; var chgFrame = -10L; var planFrame = -1L
    var used = 0L; var valid = false
    /** kotak di atlas shape (-1 = memakai tekstur sendiri) dan ukurannya dalam sel; saat di atlas, aw / ah = ukuran isi */
    var slot = -1; var cw = 0; var ch = 0; var noAtlasFrame = -1L
}

/** mask bertumpuk yang tepinya dihitung persis; sama dengan ukuran array uStackA di shader layer */
private const val STACK_EXACT_MAX = 8

internal class PvImg { var tex = 0; var w = 0; var h = 0; var state = 0; var tries = 0 }

/** SDF jalur pen (tekstur R16F) untuk satu klip */
internal class PvPen { var tex = 0; var sig = 0; var tw = 0; var th = 0; /** isi yang sedang terunggah (SdfKey) */ var key: Any? = null
    /** titik poligon untuk tepi persis (RG32F, satu baris) */ var ptsTex = 0; var ptsN = 0; var ptsKey: Any? = null }

private val RASTER_POOL = java.util.concurrent.Executors.newFixedThreadPool((Runtime.getRuntime().availableProcessors() - 2).coerceIn(1, 3)) { r ->
    Thread(r, "splice-raster").apply { isDaemon = true; priority = Thread.NORM_PRIORITY + 1 }
}
private val POOL_PAINTER: ThreadLocal<Painter> = object : ThreadLocal<Painter>() { override fun initialValue() = Painter() }

/** Saklar fitur: false = efek warna selalu lewat jalur tangkapan + pass seperti sebelumnya */
const val USE_INLINE_FX = true

/** Saklar fitur: false = mask dihitung di CPU (SdfPool) seperti sebelumnya */
const val USE_GPU_MASK = true
/** Shape polos (fill + garis solid) diraster di GPU (GlVec); dijaga self-test, jatuh ke Skia bila gagal. */
const val USE_GPU_VEC = true
/** Saklar fitur: false = shape bergaya kaya (gradien / stroke bercap / titik vektor) selalu lewat Skia di CPU seperti sebelumnya */
const val USE_GPU_VEC_RICH = true
/** Saklar fitur: false = tiap shape GPU punya tekstur + pergantian attachment sendiri (perilaku v8), untuk dibandingkan */
const val USE_SHAPE_ATLAS = true

/** Saklar fitur: false = efek / blend / komposit mengolah seluruh kanvas seperti dulu (untuk mencari penyebab bila ada layer yang terpotong) */
const val USE_LAYER_BOUNDS = true

/** Kunci hasil SDF / cakupan: memuat ISI mask (bukan hash), jadi layer berbeda tidak pernah bertukar hasil. */
internal data class SdfKey(val kind: Int, val src: Any, val tw: Int, val th: Int, val bw: Float, val bh: Float)

/**
 * Hasil SDF / cakupan mask yang dibagi antar layer dan antar compositor (preview + export), plus pembangun di latar belakang.
 *  - Klip duplikat dengan mask yang sama menghitung SEKALI (dulu tiap layer menghitung sendiri tiap frame).
 *  - Saat PLAYBACK preview, bentuk baru dihitung di thread terpisah dan thread GL memakai bentuk terbaru yang sudah selesai (selisih 1-2 frame pada
 *    bentuk mask yang beranimasi), jadi menghitung mask tidak lagi menahan seluruh frame (video ikut patah). Saat jeda / scrub / export: sinkron dan tepat.
 */
private object SdfPool {
    private val lock = Any()
    private val data = object : LinkedHashMap<SdfKey, FloatArray>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SdfKey, FloatArray>?): Boolean = size > 24
    }
    private val want = HashMap<String, SdfKey>()                              // id layer -> kunci TERBARU yang diminta (yang lama dibuang)
    private val doneFor = HashMap<String, Pair<SdfKey, FloatArray>>()         // id layer -> hasil terakhir yang selesai
    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)
    private val exec = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "SpliceSdf").also { it.isDaemon = true; it.priority = Thread.NORM_PRIORITY - 1 } }

    fun get(k: SdfKey): FloatArray? = synchronized(lock) { data[k] }
    fun has(k: SdfKey): Boolean = synchronized(lock) { data.containsKey(k) }
    fun put(k: SdfKey, v: FloatArray) { synchronized(lock) { data[k] = v } }
    fun done(layer: String): Pair<SdfKey, FloatArray>? = synchronized(lock) { doneFor[layer] }
    fun forget(layer: String) { synchronized(lock) { want.remove(layer); doneFor.remove(layer) } }

    @Suppress("UNCHECKED_CAST")
    fun compute(k: SdfKey): FloatArray =
        if (k.kind == 1) buildCoverage(k.src as List<Triple<MaskNow, String, Float>>, k.tw, k.th, k.bw, k.bh)
        else buildPenSdf(k.src as List<PenNode>, k.tw, k.th)

    fun request(layer: String, k: SdfKey) { synchronized(lock) { want[layer] = k }; kick() }

    private fun kick() {
        if (!busy.compareAndSet(false, true)) return
        exec.execute {
            try {
                while (true) {
                    var layer = ""
                    val k: SdfKey = synchronized(lock) {
                        // prioritas: yang dibutuhkan SEKARANG (id polos) lebih dulu, lalu frame berikutnya (#1), lalu #2
                        var best: String? = null; var bp = Int.MAX_VALUE
                        for (id in want.keys) { val pr = if (id.endsWith("#1")) 1 else if (id.endsWith("#2")) 2 else 0; if (pr < bp) { bp = pr; best = id } }
                        if (best == null) null else { layer = best; want.remove(best) }
                    } ?: break
                    val v: FloatArray = get(k) ?: try { compute(k).also { put(k, it) } } catch (t: Throwable) { Diag.warn("sdf latar belakang gagal", t); continue }
                    if (!layer.contains('#')) synchronized(lock) { doneFor[layer] = k to v }
                }
            } finally {
                busy.set(false)
                if (synchronized(lock) { want.isNotEmpty() }) kick()
            }
        }
    }

    fun clear() { synchronized(lock) { data.clear(); want.clear(); doneFor.clear() } }
}


internal class GlCompositor(private val env: CompEnv) {
    private lateinit var pOes: GlProg
    private lateinit var p2d: GlProg
    private lateinit var quad: GlQuad
    private lateinit var mesh: GlMesh
    private val pens = HashMap<String, PvPen>()
    /** buffer native untuk unggah SDF / cakupan mask (dipakai ulang antar rebuild) */
    private var penBuf: java.nio.FloatBuffer? = null
    /** mode edit preview: id klip yang digambar dengan 'hantu' (versi tanpa mask, samar) di belakangnya, dan latar kotak-kotak untuk melihat transparansi */
    @Volatile var ghostId: String? = null
    @Volatile var checker = false
    /** zoom / geser tampilan sedang dipegang jari: raster yang sudah ada dipakai ulang (hanya diperhalus saat jari lepas), supaya tidak ada lonjakan CPU per langkah skala */
    @Volatile var viewBusy = false
    private var patOn = false
    private var white = 0
    private var curProg: GlProg? = null
    private val painter = Painter()
    private val freeTex = ArrayList<Int>()
    private val rasters = HashMap<String, PvRaster>()
    private val imgs = HashMap<String, PvImg>()
    private val mvp = FloatArray(16)
    private val sigTmp = DoubleArray(10)
    private val cropTmp = FloatArray(5)
    private val zCmp = Comparator<Layer> { a, b -> a.z.compareTo(b.z) }
    private var frameNo = 0L
    private var vw = 0; private var vh = 0
    private var curSt = GlStage(1f, 0f, 0f, 1000f, 1000f)
    private var ready = false
    /** pre-komposisi efek tingkat group: satu FBO per kedalaman group (dibuat hanya saat dibutuhkan) */
    private class Fbo { var fbo = 0; var tex = 0; var w = 0; var h = 0 }
    private val fbos = ArrayList<Fbo>()
    private var curFbo = 0
    private val fxM = FloatArray(16)
    private var effects: GlEffects? = null
    /** transisi pustaka (assets/transitions) */
    private var gltr: GlTransitions? = null
    private var tiler: GlTile? = null
    private val tileJob = TileJob()
    /** transform tambahan [a, b, c, d, tx, ty] saat menggambar isi group di ruang group; [outerMb] = per sampel motion blur */
    private var outer: DoubleArray? = null
    private var outerMb: Array<DoubleArray>? = null
    /** kotak kanvas penuh dalam UV viewport (boleh di luar 0..1 saat tampilan diperbesar) */
    private val canvasUv = FloatArray(4)
    /** selama sampel motion blur: raster teks / shape tidak dibangun ulang */
    private var mbLock = false
    /** blend mode (Blend.kt): null bila shader gagal dikompilasi -> layer ber-blend digambar sebagai Normal */
    private var blender: GlBlend? = null
    /** waktu bangun ulang raster teks / shape frame ini; bila berat saat playback, tiap layer dibangun ulang bergiliran 2 frame sekali */
    private var rebuildNs = 0L; private var rasterHeavy = false
    private fun deferRaster(ent: PvRaster, id: String): Boolean =
        rasterHeavy && ent.valid && Perf.playing && !Perf.exporting && ((frameNo + id.hashCode()) and 1L) != 0L
    private var rootFbo = 0; private var rootOpaque = false
    /** SDF pen / cakupan mask di GPU (null = tidak tersedia / gagal self-test -> jalur CPU SdfPool) */
    private var gpuMask: GlMask? = null
    private var gpuVec: GlVec? = null
    /** shape KAYA (gradien, stroke bercap / berjoin / putus-putus, titik vektor) di GPU; null = tidak tersedia, semuanya lewat Skia */
    private var gpuRich: GlVecRich? = null
    // ---- statistik jalur render (dibaca + direset log diagnostik tiap detik): tahu shape / mask berat jatuh ke GPU atau CPU ----
    private var cShapeGpu = 0; private var cRichGpu = 0; private var cSkia = 0; private var cRichFail = 0; private var cRichOut = 0; private var cMaskGpu = 0; private var cMaskCpu = 0
    fun pathStats(): String {
        val s = "raster gpu=$cShapeGpu kaya=$cRichGpu skia=$cSkia kayaGagal=$cRichFail kayaDiluar=$cRichOut mask gpu=$cMaskGpu cpu=$cMaskCpu"
        cShapeGpu = 0; cRichGpu = 0; cSkia = 0; cRichFail = 0; cRichOut = 0; cMaskGpu = 0; cMaskCpu = 0
        return s
    }
    private val rPath = android.graphics.Path(); private val rBlk = RectF(); private val rDraw = RichDraw()

    // ---- atlas shape ----
    private var atlas: ShapeAtlas? = null
    private var atlasFull = false; private var atlasRepackFrame = -1000L; private var atlasBound = false
    private val atlasM = FloatArray(16)
    private val spriteM = FloatArray(16)
    /** waktu CPU di dalam drawSeq yang dicatat di tahap lain (raster, mask, efek, blend), supaya tahap 'gambar' tidak menghitungnya dua kali */
    private var subNs = 0L
    private val maskTimes = LongArray(3)
    private fun stageSub(stage: Int, n0: Long) { val d = System.nanoTime() - n0; subNs += d; BenchLog.stage(stage, d) }

    private fun newAtlas(size: Int): ShapeAtlas? {
        val a = ShapeAtlas(size)
        val ok = runCatching { a.create() }.getOrDefault(false)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, curFbo)
        if (!ok) Diag.log("atlas shape $size gagal dibuat, memakai tekstur per shape")
        return if (ok) a else null
    }

    /** Buang semua kotak atlas; isinya dibangun ulang pada frame yang sama. */
    private fun dropAtlasEntries() {
        for (r in rasters.values) if (r.slot >= 0) { atlas?.free(r); r.valid = false }
    }

    /** Dipanggil di awal frame: atlas yang sempat penuh diperbesar (1024 -> 2048), atau disusun ulang paling sering tiap 120 frame. */
    private fun maintainAtlas() {
        val a = atlas ?: return
        // klip yang sudah lama tidak tampil melepas kotaknya, supaya atlas tidak membesar karena isi basi
        var freed = false
        if (atlasFull || frameNo % 30L == 0L) for (r in rasters.values) if (r.slot >= 0 && frameNo - r.used > 60L) { leaveAtlas(r); freed = true }
        if (!atlasFull) return
        atlasFull = false
        if (freed) return       // coba lagi dengan ruang yang baru lepas; kalau masih penuh, frame berikutnya memperbesar
        if (a.size < 2048) {
            val b = newAtlas(2048)
            if (b != null) { dropAtlasEntries(); a.release(); atlas = b; atlasRepackFrame = frameNo; Diag.log("atlas shape diperbesar ke 2048") }
        } else if (frameNo - atlasRepackFrame > 120L) { dropAtlasEntries(); atlasRepackFrame = frameNo }
    }

    private fun leaveAtlas(e: PvRaster) {
        if (e.slot < 0) return
        atlas?.free(e); e.slot = -1
        e.valid = false; e.aw = 0; e.ah = 0      // isi di atlas tidak bisa dipakai lagi
    }

    /** Lepas tekstur / bitmap sendiri setelah entri pindah ke atlas. */
    private fun dropOwnStore(e: PvRaster) {
        if (e.tex != 0) { if (freeTex.size < 16) freeTex.add(e.tex) else GLES20.glDeleteTextures(1, intArrayOf(e.tex), 0); e.tex = 0 }
        e.bmp?.recycle(); e.bmp = null
    }

    // ---- efek warna inline ----
    private class InlineOps { val m = IntArray(4); val v = FloatArray(20); val a = FloatArray(4); var n = 0; var curve: List<Float>? = null; var lut: String? = null }
    private val inlBuf = InlineOps()
    private var inl: InlineOps? = null
    private var inlineOk = false

    /** Efek warna layer ini sebagai satu daftar operasi shader, atau null bila tidak memenuhi syarat (blur dll butuh tetangga piksel; > 4 operasi; > 1 kurva / LUT berbeda). */
    private fun inlineOpsOf(passes: List<FxPass>?): InlineOps? {
        if (!inlineOk || passes == null || effects == null) return null
        val o = inlBuf; o.n = 0; o.curve = null; o.lut = null
        loop@ for (p in passes) {
            when (p.type) {
                EFX_BC, EFX_COLOR -> {
                    if (o.n >= 4) return null
                    o.m[o.n] = if (p.type == EFX_BC) 2 else 3
                    for (q in 0 until 5) o.v[o.n * 5 + q] = p.v.getOrElse(q) { 0f }
                    o.n++
                }
                EFX_CURVE -> {
                    if (o.n >= 4) return null
                    val cv = o.curve; if (cv != null && cv != p.v) return null
                    o.curve = p.v; o.m[o.n] = 4; o.n++
                }
                EFX_FILTER, EFX_LUT -> {
                    if (LutStore.get(p.ref) == null) continue@loop   // LUT hilang: dilewati (sama dengan jalur tangkapan)
                    if (o.n >= 4) return null
                    val lr = o.lut; if (lr != null && lr != p.ref) return null
                    o.lut = p.ref; o.m[o.n] = 5; o.a[o.n] = p.a; o.n++
                }
                else -> return null
            }
        }
        return o
    }

    private fun setInline(pr: GlProg) {
        if (pr.fxN < 0) return
        val o = inl
        if (o == null || o.n == 0) { GLES20.glUniform1i(pr.fxN, 0); return }
        GLES20.glUniform1i(pr.fxN, o.n)
        GLES20.glUniform1iv(pr.fxOp, 4, o.m, 0); GLES20.glUniform1fv(pr.fxV, 20, o.v, 0); GLES20.glUniform1fv(pr.fxAm, 4, o.a, 0)
        val fxr = effects
        val cv = o.curve; if (cv != null) fxr?.bindCurveForInline(cv)
        val lr = o.lut; if (lr != null) fxr?.bindLutForInline(lr, pr.fxLutMin, pr.fxLutScale, pr.fxLutSize)
    }
    /** kotak kanvas dalam piksel GL (x, y, lebar, tinggi) untuk scissor dan batas sampel efek */
    private val sc = IntArray(4)

    // ---- batas area layer (piksel GL): efek, blend, dan komposit hanya mengolah kotak layer (+ jangkauan efek), bukan seluruh kanvas ----
    // Tiap issue() (satu-satunya penggambar) menambah kotaknya; layer / group berefek membuka akumulasi baru (bbPush) dan menggabungkan area
    // terlihatnya ke induk saat selesai (bbPop). bbFull = tidak diketahui (warp, group yang bertransformasi): pakai seluruh kanvas seperti dulu.
    private var bbOn = false; private var bbFull = false
    private var bx0 = 0f; private var by0 = 0f; private var bx1 = 0f; private var by1 = 0f
    private val bbSt = FloatArray(6 * 16); private var bbDepth = 0
    /** area terlihat F (x y w h) dan area pass G (F + jangkauan efek lagi), terjepit ke kotak kanvas */
    private val fxVis = IntArray(4); private val fxG = IntArray(4); private var fxVisKnown = false

    private fun bbReset() { bbOn = false; bbFull = false }
    private fun bbAdd(x0: Float, y0: Float, x1: Float, y1: Float) {
        if (!bbOn) { bx0 = x0; by0 = y0; bx1 = x1; by1 = y1; bbOn = true }
        else { if (x0 < bx0) bx0 = x0; if (y0 < by0) by0 = y0; if (x1 > bx1) bx1 = x1; if (y1 > by1) by1 = y1 }
    }
    private fun bbTrack(l: Float, t: Float, r: Float, b: Float) {
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (i in 0 until 4) {
            val px = if ((i and 1) == 0) l else r; val py = if ((i and 2) == 0) t else b
            val gx = ((mvp[0] * px + mvp[4] * py + mvp[12]) * .5f + .5f) * vw
            val gy = ((mvp[1] * px + mvp[5] * py + mvp[13]) * .5f + .5f) * vh
            if (gx < x0) x0 = gx; if (gx > x1) x1 = gx; if (gy < y0) y0 = gy; if (gy > y1) y1 = gy
        }
        if (!(x0 <= x1 && y0 <= y1)) { bbFull = true; return }
        bbAdd(x0, y0, x1, y1)
    }
    private fun bbPush() {
        if (bbDepth < 16) {
            val o = bbDepth * 6
            bbSt[o] = if (bbOn) 1f else 0f; bbSt[o + 1] = if (bbFull) 1f else 0f
            bbSt[o + 2] = bx0; bbSt[o + 3] = by0; bbSt[o + 4] = bx1; bbSt[o + 5] = by1
        }
        bbDepth++; bbReset(); fxVisKnown = false
    }
    private fun bbPop(vx0: Float, vy0: Float, vx1: Float, vy1: Float, full: Boolean) {
        bbDepth--
        if (bbDepth < 16) {
            val o = bbDepth * 6
            bbOn = bbSt[o] > 0f; bbFull = bbSt[o + 1] > 0f
            bx0 = bbSt[o + 2]; by0 = bbSt[o + 3]; bx1 = bbSt[o + 4]; by1 = bbSt[o + 5]
            if (full) bbFull = true else bbAdd(vx0, vy0, vx1, vy1)
        } else bbFull = true
    }
    /** jangkauan spasial (px layar) semua efek: hanya blur melebarkan hasil; efek warna mengolah piksel yang sama */
    private fun effectReach(passes: List<FxPass>, k: Float): Float {
        var d = 0f
        for (p in passes) if (p.type == EFX_BLUR) {
            val sg = p.a * k * .5f; if (sg < .3f) continue
            var lv = 0; while (sg / (1 shl lv) > 4f && lv < 5) lv++
            d += ceil(sg * 3f) + (1 shl (lv + 1)) + 2f
        }
        return d
    }
    private fun setVis(known: Boolean, reach: Float) {
        fxVisKnown = known
        if (!known) { for (i in 0 until 4) { fxVis[i] = sc[i]; fxG[i] = sc[i] }; return }
        val sx0 = sc[0]; val sy0 = sc[1]; val sx1 = sc[0] + sc[2]; val sy1 = sc[1] + sc[3]
        val pf = reach + 2f; val pg = 2f * reach + 4f
        val f0 = max(sx0, floor(bx0 - pf).toInt()); val f1 = max(sy0, floor(by0 - pf).toInt())
        val f2 = min(sx1, ceil(bx1 + pf).toInt()); val f3 = min(sy1, ceil(by1 + pf).toInt())
        fxVis[0] = f0; fxVis[1] = f1; fxVis[2] = max(0, f2 - f0); fxVis[3] = max(0, f3 - f1)
        val g0 = max(sx0, floor(bx0 - pg).toInt()); val g1 = max(sy0, floor(by0 - pg).toInt())
        val g2 = min(sx1, ceil(bx1 + pg).toInt()); val g3 = min(sy1, ceil(by1 + pg).toInt())
        fxG[0] = g0; fxG[1] = g1; fxG[2] = max(0, g2 - g0); fxG[3] = max(0, g3 - g1)
    }
    private fun visEmpty() = fxVis[2] <= 0 || fxVis[3] <= 0
    /** akhir layer / group berefek: gabungkan area terlihatnya ke induk dan pulihkan scissor kanvas */
    private fun endLayerVis() {
        val vx0 = fxVis[0].toFloat(); val vy0 = fxVis[1].toFloat()
        bbPop(vx0, vy0, vx0 + fxVis[2], vy0 + fxVis[3], !fxVisKnown)
        for (i in 0 until 4) fxVis[i] = sc[i]
        fxVisKnown = false
        GLES20.glScissor(sc[0], sc[1], sc[2], sc[3])
    }
    private val fxClip = Clip("fx", "media", "fx", 0.0, 1.0)
    private val fp = object : FrameProvider {
        override fun frame(l: Layer): Bitmap? = null
        override fun missing(l: Layer): Boolean = env.isMissing(l)
    }

    /** Harus dipanggil dengan konteks EGL sudah current. */
    fun init() {
        // program layer dengan efek warna inline; bila gagal dikompilasi / ditautkan, program lama (efek warna lewat jalur tangkapan)
        inlineOk = false
        if (USE_INLINE_FX) {
            try {
                val a = GlProg(true, true)
                val b = try { GlProg(false, true) } catch (t: Throwable) { a.delete(); throw t }
                pOes = a; p2d = b; inlineOk = true
            } catch (t: Throwable) { Diag.warn("shader efek inline gagal, efek warna lewat jalur tangkapan", t) }
        }
        if (!inlineOk) { pOes = GlProg(true); p2d = GlProg(false) }
        quad = GlQuad(); mesh = GlMesh()
        white = newTex2d()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, white)
        val bb = java.nio.ByteBuffer.allocateDirect(4); bb.put(byteArrayOf(-1, -1, -1, -1)); bb.position(0)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bb)
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA); GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        // shader efek gagal dikompilasi -> kompositor tetap jalan, hanya tanpa efek
        effects = runCatching { GlEffects(quad) }.onFailure { Diag.warn("shader efek gagal", it) }.getOrNull()
        gltr = runCatching { GlTransitions(quad) }.getOrNull()
        tiler = runCatching { GlTile(quad) }.onFailure { Diag.warn("shader tile gagal, memakai ubin kanvas", it) }.getOrNull()
        blender = runCatching { GlBlend(quad) }.onFailure { Diag.warn("shader blend gagal", it) }.getOrNull()
        gpuMask = if (USE_GPU_MASK) runCatching { GlMask(quad).also { it.init() } }.getOrNull()?.takeIf { it.ok } else null
        gpuVec = if (USE_GPU_VEC) runCatching { GlVec(quad).also { it.init() } }.getOrNull()?.takeIf { it.ok } else null
        gpuRich = if (USE_GPU_VEC_RICH) runCatching { GlVecRich(quad).also { it.init() } }.getOrNull()?.takeIf { it.feat != 0 } else null
        // atlas hanya bila render dengan offset terbukti identik di kedua jalur shape
        val atlasOk = USE_SHAPE_ATLAS && (gpuVec != null || gpuRich != null) && gpuVec?.originOk != false && gpuRich?.originOk != false
        atlas = if (atlasOk) { curFbo = 0; newAtlas(1024) } else null
        Diag.log("atlas shape: " + (if (atlas != null) "aktif" else "mati"))
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)   // self-test mask mengubah state
        curProg = null; ready = true
    }

    fun release() {
        if (!ready) return
        runCatching { clearCaches() }
        runCatching { atlas?.release() }; atlas = null
        runCatching { releaseFbos() }
        runCatching { effects?.release() }; effects = null
        runCatching { blender?.release() }; blender = null
        runCatching { gltr?.release() }; gltr = null
        runCatching { tiler?.release() }; tiler = null
        runCatching { gpuMask?.release() }; gpuMask = null
        runCatching { gpuVec?.release() }; gpuVec = null
        runCatching { gpuRich?.release() }; gpuRich = null
        runCatching { pOes.delete(); p2d.delete(); quad.delete(); mesh.delete() }
        freeTex.clear(); ready = false
    }

    fun resetState() { rasters.clear(); imgs.clear(); pens.clear(); freeTex.clear(); fbos.clear(); effects = null; gltr = null; tiler = null; blender = null; gpuMask = null; gpuVec = null; gpuRich = null; atlas = null; curFbo = 0; curProg = null }

    /**
     * Gambar satu frame ke framebuffer yang sedang current (viewport vw x vh), tanpa swap.
     * Persis urutan lama PreviewEngine.drawFrame: clear transparan, scissor ke area kanvas, isi bg, layer terurut z.
     */
    fun render(p: Project, layers: List<Layer>, st: GlStage, vw: Int, vh: Int) {
        if (!ready) return
        frameNo++
        // histeresis: nyala di atas 10 ms, mati di bawah 3 ms
        rasterHeavy = if (rasterHeavy) rebuildNs > 3_000_000L else rebuildNs > 10_000_000L
        rebuildNs = 0L
        this.vw = vw; this.vh = vh; curSt = st
        curProg = null
        run { val b = IntArray(1); GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, b, 0); curFbo = b[0] }
        rootFbo = curFbo; rootOpaque = ((p.canvas.bg ushr 24) and 0xFF) == 0xFF
        maintainAtlas()
        BenchLog.deferred(rasterHeavy)
        startTexts(layers, p.canvas.w.toFloat(), p.canvas.h.toFloat(), st)
        var n0 = System.nanoTime()
        gpuMask?.let { prepareMasks(it, layers, p.canvas.w.toFloat(), p.canvas.h.toFloat()) }
        BenchLog.stage(ST_MASK, System.nanoTime() - n0)
        gpuMask?.let { it.takeTimes(maskTimes); BenchLog.maskSplit(maskTimes) }
        n0 = System.nanoTime()
        if (gpuVec != null || gpuRich != null) prepareShapes(gpuVec, gpuRich, layers, p.canvas.w.toFloat(), p.canvas.h.toFloat(), st)
        BenchLog.stage(ST_SHAPE, System.nanoTime() - n0)
        finishTexts()
        GLES20.glViewport(0, 0, vw, vh)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val W = p.canvas.w.toFloat(); val H = p.canvas.h.toFloat(); val k = st.k
        val hw = (if (st.raw) st.aw else min(st.aw, W)) / 2f * k; val hh = (if (st.raw) st.ah else min(st.ah, H)) / 2f * k
        val x0 = floor(st.cx - hw).toInt().coerceIn(0, vw); val x1 = ceil(st.cx + hw).toInt().coerceIn(0, vw)
        val y0 = floor(st.cy - hh).toInt().coerceIn(0, vh); val y1 = ceil(st.cy + hh).toInt().coerceIn(0, vh)
        canvasUv[0] = (st.cx - W / 2f * k) / vw; canvasUv[1] = (vh - (st.cy + H / 2f * k)) / vh
        canvasUv[2] = (st.cx + W / 2f * k) / vw; canvasUv[3] = (vh - (st.cy - H / 2f * k)) / vh
        if (x1 > x0 && y1 > y0) {
            sc[0] = x0; sc[1] = vh - y1; sc[2] = x1 - x0; sc[3] = y1 - y0
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST); GLES20.glScissor(sc[0], sc[1], sc[2], sc[3])
            val bg = p.canvas.bg
            val ba = ((bg ushr 24) and 0xFF) / 255f
            GLES20.glClearColor(((bg shr 16) and 0xFF) / 255f * ba, ((bg shr 8) and 0xFF) / 255f * ba, (bg and 0xFF) / 255f * ba, ba)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            if (checker) {
                patOn = true
                val dl = Layer(fxClip, 0.0, 0.0, 1.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, null, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
                setMvp(dl, st)
                issue(p2d, false, white, GL_ID4, -W / 2, -H / 2, W / 2, H / 2, 1f, 1f, 1f, 1f, W / 2, H / 2, dl, W, H)
                patOn = false
            }
            bbDepth = 0; bbReset(); fxVisKnown = false; for (i in 0 until 4) fxVis[i] = sc[i]
            val ordered = if (layers.size > 1) layers.sortedWith(zCmp) else layers
            subNs = 0L
            val d0 = System.nanoTime()
            drawSeq(ordered, 0, W, H, st)
            BenchLog.stage(ST_DRAW, System.nanoTime() - d0 - subNs)
            if (frameNo % 30L == 0L) trimRasterBytes()   // raster yang dibangun saat playback tidak lewat prune(): batasi memori berkala
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        }
    }

    /**
     * Bangun SDF / cakupan mask semua layer di GPU SEBELUM adegan digambar (framebuffer adegan belum punya pekerjaan tertunda, jadi pergantian
     * framebuffer ini murah di GPU tile-based). Yang gagal / tidak berlaku dibiarkan ke jalur CPU di setFx.
     */
    private fun prepareMasks(gm: GlMask, layers: List<Layer>, W: Float, H: Float) {
        var did = false
        for (l in layers) {
            val fx = l.fx ?: continue
            if (fx.mt != 5 && fx.mt != 6) continue
            val m = l.c.m ?: continue
            val (bw, bh) = mediaBox(m, W, H)
            val key = maskKeyOf(fx, bw / max(bh, 1f), bw, bh) ?: continue
            var e = pens[l.c.id]; if (e == null) { e = PvPen(); pens[l.c.id] = e }
            if (e.tex != 0 && e.key == key) continue
            if (gm.render(e, key)) cMaskGpu++; did = true        // gagal pun bisa sudah mengganti framebuffer / state: selalu dipulihkan
        }
        if (did) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, curFbo)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glEnable(GLES20.GL_BLEND); curProg = null
        }
    }

    fun prune(p: Project) = pruneRasters(p)

    private fun releaseFbos() {
        for (f in fbos) {
            if (f.fbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(f.fbo), 0)
            if (f.tex != 0) GLES20.glDeleteTextures(1, intArrayOf(f.tex), 0)
        }
        fbos.clear()
    }

    private fun bindFbo(id: Int) { GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, id); curFbo = id }

    /** FBO untuk kedalaman group `depth`, seukuran viewport. null bila gagal -> pemanggil memakai jalur datar (tanpa efek group). */
    private fun fboFor(depth: Int): Fbo? {
        if (depth >= 6) return null
        while (fbos.size <= depth) fbos.add(Fbo())
        val f = fbos[depth]
        if (f.fbo != 0 && f.w == vw && f.h == vh) return f
        return try {
            val ids = IntArray(1)
            if (f.tex == 0) { GLES20.glGenTextures(1, ids, 0); f.tex = ids[0] }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, f.tex); glTexInit(GLES20.GL_TEXTURE_2D)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, vw, vh, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            if (f.fbo == 0) { GLES20.glGenFramebuffers(1, ids, 0); f.fbo = ids[0] }
            val keep = curFbo
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f.fbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, f.tex, 0)
            val ok = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, keep)
            if (ok) { f.w = vw; f.h = vh; f } else null
        } catch (e: Throwable) { null }
    }

    /** Gambar layer terurut z. Layer yang punya efek group di kedalaman `depth` dikelompokkan (anak group berdempetan) dan dirender sebagai SATU objek. */
    private fun drawSeq(ls: List<Layer>, depth: Int, W: Float, H: Float, st: GlStage) {
        var i = 0
        while (i < ls.size) {
            val j = unitEnd(ls, i, depth)
            val tg = unitTrn(ls[i], depth)
            if (tg != null && !tg.incoming && j < ls.size) {
                // sisi keluar diikuti sisi masuk (z berurutan): digambar terpisah lalu dicampur shader transisi
                val n = unitTrn(ls[j], depth)
                if (n != null && n.incoming && n.pair == tg.pair) {
                    val e = unitEnd(ls, j, depth)
                    if (drawTransition(ls.subList(i, j), ls.subList(j, e), tg, depth, W, H, st)) { i = e; continue }
                }
            }
            drawUnit(ls.subList(i, j), depth, W, H, st)
            i = j
        }
    }

    /** Akhir satu "objek" pada kedalaman `depth`: satu layer, atau seluruh anak sebuah group ber-FBO. */
    private fun unitEnd(ls: List<Layer>, i: Int, depth: Int): Int {
        val l = ls[i]
        if (l.gfx.size <= depth) return i + 1
        val gid = l.gfx[depth].id; var j = i + 1
        while (j < ls.size && ls[j].gfx.size > depth && ls[j].gfx[depth].id == gid) j++
        return j
    }

    private fun unitTrn(l: Layer, depth: Int): TrnTag? = if (l.gfx.size > depth) l.gfx[depth].trn else l.trn

    private fun drawUnit(run: List<Layer>, depth: Int, W: Float, H: Float, st: GlStage) {
        val l = run[0]
        if (l.gfx.size <= depth) drawLayer(l, W, H, st) else drawGroup(run, l.gfx[depth], depth, W, H, st)
    }

    private fun clearBound() {
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST); GLES20.glScissor(sc[0], sc[1], sc[2], sc[3])
    }

    private fun visibleUv() = floatArrayOf((sc[0] + .5f) / vw, (sc[1] + .5f) / vh, (sc[0] + sc[2] - .5f) / vw, (sc[1] + sc[3] - .5f) / vh)

    private fun drawTransition(a: List<Layer>, b: List<Layer>, tg: TrnTag, depth: Int, W: Float, H: Float, st: GlStage): Boolean {
        val tr = gltr ?: return false
        if (depth >= 4) return false
        val parent = curFbo
        val ba = tr.buffer(depth * 2, vw, vh, parent) ?: return false
        val bb = tr.buffer(depth * 2 + 1, vw, vh, parent) ?: return false
        bbPush()
        try {
            bindFbo(ba.fbo); clearBound(); drawUnit(a, depth, W, H, st)
            bindFbo(bb.fbo); clearBound(); drawUnit(b, depth, W, H, st)
            bindFbo(parent)
            GLES20.glViewport(0, 0, vw, vh)
            GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST); GLES20.glScissor(sc[0], sc[1], sc[2], sc[3])
            tr.draw(tg.type, ba.tex, bb.tex, tg.p, tg.params, canvasUv, visibleUv(), W / H)
            curProg = null
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        } finally {
            bindFbo(parent)
            fxVisKnown = false
            endLayerVis()
        }
        return true
    }

    private fun drawGroup(run: List<Layer>, fx: GroupFx, depth: Int, W: Float, H: Float, st: GlStage) {
        val f = fboFor(depth)
        if (f == null) { drawSeq(run, depth + 1, W, H, st); return }
        bbPush()
        try { drawGroupBody(run, fx, depth, W, H, st, f) } finally { endLayerVis() }
    }

    private fun drawGroupBody(run: List<Layer>, fx: GroupFx, depth: Int, W: Float, H: Float, st: GlStage, f: Fbo) {
        val parent = curFbo
        val inSpace = drawGroupSpace(run, fx, depth, W, H, st, f)
        if (inSpace == null) {
            bindFbo(f.fbo)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
            drawSeq(run, depth + 1, W, H, st)
            bindFbo(parent)
        }
        // transformasi group (transisi) baru diterapkan saat komposit: kotak anak bukan kotak hasil -> pakai seluruh kanvas
        if (fx.dx != 0.0 || fx.dy != 0.0 || fx.dr != 0.0 || fx.sm != 1.0 || fx.clip != null) bbFull = true
        val tex = inSpace ?: applyEffects(f.tex, fx.efx, st)
        if (visEmpty()) return
        // komposit tekstur group ke kotak kanvas (efek group: geser/skala/putar/clip/opacity berlaku pada SELURUH isi)
        val ly = Layer(fxClip, 0.0, 0.0, 1.0, 0.0, 1.0, fx.dx, fx.dy, fx.dr, fx.sm, fx.clip, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        if (fx.bm != BM_NORMAL && blender != null) {
            // hasil group sudah utuh di `tex`; bila bertransformasi (transisi), gambar dulu ke buffer kosong, baru di-blend
            var t = tex
            val moved = fx.dx != 0.0 || fx.dy != 0.0 || fx.dr != 0.0 || fx.sm != 1.0 || fx.clip != null
            var ready = true
            if (moved) {
                val sc2 = blender?.scratch(vw, vh)
                if (sc2 == null) ready = false
                else {
                    val keep = curFbo
                    bindFbo(sc2.first)
                    GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
                    GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                    GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
                    composite(tex, ly, 1.0, W, H, st)
                    bindFbo(keep)
                    t = sc2.second
                }
            }
            if (ready && blendTo(t, fx.bm, fx.o)) return
        }
        composite(tex, ly, fx.o, W, H, st)
    }

    /**
     * Blend [tex] (premultiplied, seukuran viewport) dengan isi framebuffer aktif memakai [mode], lalu pulihkan state GL.
     * false bila gagal (belum ada yang digambar): pemanggil menempel biasa.
     */
    private fun blendTo(tex: Int, mode: Int, o: Double): Boolean {
        val b = blender ?: return false
        val n0 = System.nanoTime()
        val ok = b.apply(tex, curFbo, vw, vh, mode, o.coerceIn(0.0, 1.0).toFloat(), fxVis)   // hanya area terlihat layer yang disalin / ditimpa
        stageSub(ST_BLEND, n0)
        bindFbo(curFbo)
        GLES20.glViewport(0, 0, vw, vh)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST); GLES20.glScissor(sc[0], sc[1], sc[2], sc[3])
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        curProg = null
        return ok
    }

    /** Tempel tekstur seukuran viewport (isi kotak kanvas) ke framebuffer aktif. */
    private fun composite(tex: Int, ly: Layer, o: Double, W: Float, H: Float, st: GlStage) {
        val k = st.k
        val sx0 = st.cx - W / 2f * k; val sx1 = st.cx + W / 2f * k; val sy0 = st.cy - H / 2f * k; val sy1 = st.cy + H / 2f * k
        java.util.Arrays.fill(fxM, 0f)
        fxM[0] = (sx1 - sx0) / vw; fxM[12] = sx0 / vw
        fxM[5] = (sy1 - sy0) / vh; fxM[13] = 1f - sy1 / vh
        fxM[10] = 1f; fxM[15] = 1f
        setMvp(ly, st)
        issue(p2d, false, tex, fxM, -W / 2, -H / 2, W / 2, H / 2, 1f, 1f, 1f, o.coerceIn(0.0, 1.0).toFloat(), W / 2, H / 2, ly, W, H)
    }

    /**
     * Jalankan tumpukan efek (bila ada), lalu pulihkan state GL. Framebuffer tujuan = [curFbo]. Menyetel [fxVis] (area terlihat) dan scissor ke area itu:
     * komposit / blend yang menyusul hanya menyentuh kotak layer (+ jangkauan blur), bukan seluruh kanvas.
     */
    private fun applyEffects(src: Int, passes: List<FxPass>?, st: GlStage): Int {
        val fxr = effects
        val run = passes != null && fxr != null
        // efek katalog (partikel, gerak, dll) bisa mengisi di luar kotak layer: seluruh kanvas
        val wide = passes != null && passes.any { fxInfo(it.type) != null }
        setVis(USE_LAYER_BOUNDS && bbOn && !bbFull && !wide, if (passes != null) effectReach(passes, st.k) else 0f)
        var out = src
        if (run) {
            val bounds = floatArrayOf((sc[0] + .5f) / vw, (sc[1] + .5f) / vh, (sc[0] + sc[2] - .5f) / vw, (sc[1] + sc[3] - .5f) / vh)
            val n0 = System.nanoTime()
            out = fxr!!.apply(src, vw, vh, bounds, passes!!, st.k, fxG, canvasUv)
            stageSub(ST_FX, n0)
        }
        bindFbo(curFbo)
        GLES20.glViewport(0, 0, vw, vh)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST); GLES20.glScissor(fxVis[0], fxVis[1], fxVis[2], fxVis[3])
        curProg = null
        return out
    }

    /** Layer ber-efek: gambar dulu ke tangkapan (opacity 1), olah, baru tempel dengan opacity layer. */
    private fun drawWithEffects(l: Layer, W: Float, H: Float, st: GlStage) {
        val bm = if (blender != null) l.bm else BM_NORMAL
        val tileAt = l.efx?.indexOfFirst { it.type == FX_TILE } ?: -1
        // motion blur + distorsi: lewat ruang layer juga (walau sedang diam, supaya tampilannya tidak berganti jalur di tengah gerak)
        val warpBlur = l.efx != null && (l.mbCfg != null || l.c.efx.any { it.on && it.type == EFX_MOBLUR }) && l.efx!!.any { fxInfo(it.type)?.cat == "Distort" }
        if ((tileAt >= 0 || warpBlur) && tiler != null) {
            val cap = effects?.capture(vw, vh)
            if (cap != null) {
                bbPush()
                try { if (drawTiled(l, tileAt, W, H, st, cap, bm)) return } finally { endLayerVis() }
            }
        }
        if (bm == BM_NORMAL && l.efx != null && l.mb == null) {
            // efek warna saja: dijalankan di shader layer (satu gambar, tanpa tangkapan / pass / komposit)
            val ops = inlineOpsOf(l.efx)
            if (ops != null) { inl = ops; try { drawLayer0(l, W, H, st) } finally { inl = null }; return }
        }
        // Screen (dan Multiply di atas latar opak) bisa dihitung blending bawaan GPU: tanpa FBO tangkapan, tanpa salin backdrop, hasil sama.
        if (l.efx == null && l.mb == null && (bm == BM_SCREEN || bm == BM_MULTIPLY && curFbo == rootFbo && rootOpaque)) {
            val srcF = if (bm == BM_SCREEN) GLES20.GL_ONE else GLES20.GL_DST_COLOR
            val dstF = if (bm == BM_SCREEN) GLES20.GL_ONE_MINUS_SRC_COLOR else GLES20.GL_ONE_MINUS_SRC_ALPHA
            GLES20.glBlendFuncSeparate(srcF, dstF, GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            try { drawLayer0(l, W, H, st) } finally { GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA) }
            return
        }
        val cap = if (l.efx != null || l.mb != null) effects?.capture(vw, vh) else if (bm != BM_NORMAL) blender?.capture(vw, vh) else null
        if (cap == null) { drawLayer0(l, W, H, st); return }
        bbPush()
        try { drawCaptured(l, W, H, st, cap, bm) } finally { endLayerVis() }
    }

    private fun drawCaptured(l: Layer, W: Float, H: Float, st: GlStage, cap: Pair<Int, Int>, bm: Int) {
        val parent = curFbo
        bindFbo(cap.first)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        val o = l.o
        try { l.o = 1.0; if (l.mb != null) drawMotion(l, W, H, st) else drawLayer0(l, W, H, st) } finally { l.o = o; bindFbo(parent) }
        val tex = applyEffects(cap.second, l.efx, st)
        if (visEmpty()) return   // seluruh layer di luar kanvas: tidak ada yang perlu ditempel
        // layer ber-blend: hasil (sudah ber-efek) di-blend dengan isi di bawahnya; gagal -> ditempel Normal
        if (bm != BM_NORMAL && blendTo(tex, bm, o)) return
        val ly = Layer(fxClip, 0.0, 0.0, 1.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, null, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        composite(tex, ly, o, W, H, st)
    }

    /** Bagian kanvas yang terlihat dalam koordinat kanvas (pusat = 0, y ke bawah): [x0, y0, x1, y1]; null bila kosong. */
    private fun visRect(st: GlStage): FloatArray? {
        val k = st.k
        val x0 = (sc[0] - st.cx) / k; val x1 = (sc[0] + sc[2] - st.cx) / k
        val y0 = (vh - sc[1] - sc[3] - st.cy) / k; val y1 = (vh - sc[1] - st.cy) / k
        return if (x1 - x0 < 1f || y1 - y0 < 1f) null else floatArrayOf(x0, y0, x1, y1)
    }

    /** Tambah pose ke [job], lewat transform luar [o] ([a, b, c, d, tx, ty]) bila sedang menggambar di dalam ruang group. */
    private fun addPoseIn(job: TileJob, o: DoubleArray?, lin: DoubleArray, x: Double, y: Double) {
        if (o == null) job.addPose(lin, x, y)
        else job.addPose(linMul(doubleArrayOf(o[0], o[1], o[2], o[3]), lin), o[0] * x + o[2] * y + o[4], o[1] * x + o[3] * y + o[5])
    }

    /** Parameter ubin dari efek "tile" (urutan sama dengan FxCatalog); [p] null = tanpa ubin (hanya transform + blur). */
    private fun tileParams(job: TileJob, p: FxPass?) {
        if (p == null) { job.tiles = 1f; job.angle = 0f; job.stagger = 0f; job.edge = 2f; job.offX = 0f; job.offY = 0f; return }
        fun v(i: Int, d: Float) = p.v.getOrElse(i) { d }
        val amt = v(0, 1f)
        job.tiles = 1f + (v(1, 2f) - 1f) * amt
        job.angle = Math.toRadians((v(2, 0f) * amt).toDouble()).toFloat()
        job.stagger = v(3, 0f)
        job.edge = v(4, 0f)
        job.offX = (v(5, 0f) + v(7, 0f) * p.t) * amt
        job.offY = (v(6, 0f) + v(8, 0f) * p.t) * amt
    }

    /**
     * Dari tangkapan pose diam [content] ke gambar akhir: distorsi (sebelum tile di daftar; semuanya bila tanpa tile) di kotak isi,
     * lalu ubin + motion blur menurut pose di [job], lalu efek sisanya sesuai urutan daftar. [job] sudah berisi kotak dan pose.
     */
    private fun tileStage(content: Int, target: Pair<Int, Int>, job: TileJob, passes: List<FxPass>, tileAt: Int, st: GlStage, canvasW: Float, canvasH: Float): Int {
        val fxr = effects ?: return content
        val tl = tiler ?: return content
        val k = st.k
        val parent = curFbo
        val before = if (tileAt >= 0) tileAt else passes.size
        val pre = passes.filterIndexed { i, q -> i < before && fxInfo(q.type)?.cat == "Distort" }
        val post = passes.filterIndexed { i, q -> i != tileAt && (i >= before || fxInfo(q.type)?.cat != "Distort") }
        var tex = content
        if (pre.isNotEmpty()) {
            // "kanvas" distorsi = kotak isi di tangkapan, jadi tepi Mirror-nya tepi layer
            val u0 = (st.cx + (job.srcCx - job.srcW / 2) * k) / vw; val u1 = (st.cx + (job.srcCx + job.srcW / 2) * k) / vw
            val v0 = (vh - (st.cy + (job.srcCy + job.srcH / 2) * k)) / vh; val v1 = (vh - (st.cy + (job.srcCy - job.srcH / 2) * k)) / vh
            val inner = floatArrayOf(u0 + .5f / vw, v0 + .5f / vh, u1 - .5f / vw, v1 - .5f / vh)
            tex = fxr.apply(tex, vw, vh, inner, pre, k, null, floatArrayOf(u0, v0, u1, v1))
        }
        bindFbo(target.first)
        GLES20.glViewport(0, 0, vw, vh)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST); GLES20.glScissor(sc[0], sc[1], sc[2], sc[3])
        GLES20.glDisable(GLES20.GL_BLEND)
        tl.draw(tex, job, canvasUv, visibleUv(), canvasW, canvasH)
        GLES20.glEnable(GLES20.GL_BLEND)
        curProg = null
        bindFbo(parent)
        bbFull = true   // hasil bisa mengisi seluruh kanvas
        return applyEffects(target.second, if (post.isEmpty()) null else post, st)
    }

    /**
     * Layer di RUANG LAYER (Motion tile, atau distorsi + motion blur): tangkap dalam pose diam, lalu [tileStage].
     * false = tak bisa (pemanggil memakai jalur biasa).
     */
    private fun drawTiled(l: Layer, tileAt: Int, W: Float, H: Float, st: GlStage, cap: Pair<Int, Int>, bm: Int): Boolean {
        val fxr = effects ?: return false
        if (tiler == null) return false
        val passes = l.efx ?: return false
        val out = fxr.tileTarget(vw, vh) ?: return false
        val k = st.k
        val vis = visRect(st) ?: return true

        // kotak isi = bingkai layer yang terlihat (crop ikut)
        val (bw, bh) = painter.boxOf(l, W, H)
        val rc = FloatArray(5); cropLocalInto(l.cp, bw, bh, rc)
        val m = l.c.m
        if (l.c.type == "media" && m != null && m.fit == "contain" && m.w > 0 && m.h > 0) {
            val f = min(bw / m.w, bh / m.h); val hw = m.w * f / 2; val hh = m.h * f / 2
            rc[0] = max(rc[0], -hw); rc[1] = max(rc[1], -hh); rc[2] = min(rc[2], hw); rc[3] = min(rc[3], hh)
        }
        // tanpa ubin, teks / shape / stiker diberi ruang supaya distorsi dan bayangannya tidak terpotong kotak
        if (tileAt < 0 && (l.c.type != "media" || spriteOf(m?.path) != null)) {
            val pad = max(rc[2] - rc[0], rc[3] - rc[1]) * .35f
            rc[0] -= pad; rc[1] -= pad; rc[2] += pad; rc[3] += pad
        }
        val rw = rc[2] - rc[0]; val rh = rc[3] - rc[1]
        if (rw < .5f || rh < .5f) return true

        // resolusi tangkapan mengikuti skala terbesar di bukaan shutter (dibatasi bidang terlihat): layer kecil tidak bergerigi
        var mag = linMag(l.drawLin())
        l.mb?.forEach { a -> mag = max(mag, max(abs(a[2]), abs(a[2] * a[8]))) }
        val full = min((vis[2] - vis[0]) / rw, (vis[3] - vis[1]) / rh)
        val fit = min(full, max(mag.toFloat(), full * .05f))
        val cx = (rc[0] + rc[2]) / 2; val cy = (rc[1] + rc[3]) / 2
        val srcCx = (vis[0] + vis[2]) / 2; val srcCy = (vis[1] + vis[3]) / 2

        // 1) tangkapan pose diam
        val parent = curFbo
        val x = l.x; val y = l.y; val s = l.s; val r = l.r; val dx = l.dx; val dy = l.dy; val dr = l.dr; val sm = l.sm
        val ar = l.ar; val skx = l.skx; val sky = l.sky; val o = l.o; val clip = l.clip
        val spaceOuter = outer; val spaceOuterMb = outerMb
        val natural = l.drawLin(); val px = x + dx; val py = y + dy
        l.rsMag = linMag(natural)
        bindFbo(cap.first)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        try {
            outer = null; outerMb = null
            l.x = (srcCx - fit * cx).toDouble(); l.y = (srcCy - fit * cy).toDouble(); l.s = fit.toDouble()
            l.r = 0.0; l.dx = 0.0; l.dy = 0.0; l.dr = 0.0; l.sm = 1.0; l.ar = 1.0; l.skx = 0.0; l.sky = 0.0; l.o = 1.0; l.clip = null
            drawLayer0(l, W, H, st)
        } finally {
            l.x = x; l.y = y; l.s = s; l.r = r; l.dx = dx; l.dy = dy; l.dr = dr; l.sm = sm; l.ar = ar; l.skx = skx; l.sky = sky; l.o = o
            l.clip = clip; l.rsMag = 0.0; outer = spaceOuter; outerMb = spaceOuterMb
            bindFbo(parent)
        }

        val job = tileJob
        job.n = 0
        addPoseIn(job, spaceOuter, natural, px, py)
        l.mb?.let { mb ->
            for (i in mb.indices) {
                val a = mb[i]
                val lin = linOf(a[2], a[2] * a[8], a[9], a[10], a[3])
                val g = a[7].coerceAtLeast(1e-4)
                val drawn = if (a[6] == 0.0 && a[7] == 1.0) lin else linMul(linOf(g, g, 0.0, 0.0, a[6]), lin)
                addPoseIn(job, spaceOuterMb?.takeIf { it.size == mb.size }?.get(i) ?: spaceOuter, drawn, a[0] + a[4], a[1] + a[5])
            }
        }
        if (job.n == 0) return true
        job.rectCx = cx; job.rectCy = cy; job.rectW = rw; job.rectH = rh
        job.srcCx = srcCx; job.srcCy = srcCy; job.srcW = rw * fit; job.srcH = rh * fit
        job.insetX = 1f / max(job.srcW * k, 2f); job.insetY = 1f / max(job.srcH * k, 2f)
        when (clip) {
            is Circ -> { job.clipT = 1; job.clipA[0] = (clip.pct / 100 * sqrt((bw * bw + bh * bh) / 2.0)).toFloat() }
            is Inset -> {
                job.clipT = 2
                job.clipA[0] = -bw / 2 + (clip.left / 100 * bw).toFloat(); job.clipA[1] = -bh / 2 + (clip.top / 100 * bh).toFloat()
                job.clipA[2] = bw / 2 - (clip.right / 100 * bw).toFloat(); job.clipA[3] = bh / 2 - (clip.bottom / 100 * bh).toFloat()
            }
            null -> job.clipT = 0
        }
        tileParams(job, passes.getOrNull(tileAt))

        val done = tileStage(cap.second, out, job, passes, tileAt, st, W, H)
        if (visEmpty()) return true
        if (bm != BM_NORMAL && blendTo(done, bm, o)) return true
        val ly = Layer(fxClip, 0.0, 0.0, 1.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, null, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        composite(done, ly, o, W, H, st)
        return true
    }

    /**
     * Efek group di RUANG GROUP: anak digambar ke [f] tanpa transform group (kanvas group), lalu [tileStage] dengan transform group.
     * null = tak bisa (pemanggil memakai jalur kanvas).
     */
    private fun drawGroupSpace(run: List<Layer>, fx: GroupFx, depth: Int, W: Float, H: Float, st: GlStage, f: Fbo): Int? {
        val space = fx.space ?: return null
        val passes = fx.efx ?: return null
        val fxr = effects ?: return null
        if (tiler == null) return null
        val out = fxr.tileTarget(vw, vh) ?: return null
        val vis = visRect(st) ?: return null
        val full = min((vis[2] - vis[0]) / W, (vis[3] - vis[1]) / H)
        var mag = linMag(doubleArrayOf(space[0], space[1], space[2], space[3]))
        fx.spaceMb?.forEach { mag = max(mag, linMag(doubleArrayOf(it[0], it[1], it[2], it[3]))) }
        val fit = min(full, max(mag.toFloat(), full * .05f))
        val cx = (vis[0] + vis[2]) / 2; val cy = (vis[1] + vis[3]) / 2
        /* dunia -> tangkapan: fit * S^-1 (q) + pusat */
        fun captureOf(s: DoubleArray): DoubleArray? {
            val i = linInv(doubleArrayOf(s[0], s[1], s[2], s[3])) ?: return null
            val a = i[0] * fit; val b = i[1] * fit; val c = i[2] * fit; val d = i[3] * fit
            return doubleArrayOf(a, b, c, d, cx - (a * s[4] + c * s[5]), cy - (b * s[4] + d * s[5]))
        }
        val here = captureOf(space) ?: return null
        val parent = curFbo
        val saved = outer; val savedMb = outerMb
        bindFbo(f.fbo)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        try {
            outer = here
            outerMb = fx.spaceMb?.let { mb -> Array(mb.size) { captureOf(mb[it]) ?: here } }
            drawSeq(run, depth + 1, W, H, st)
        } finally { outer = saved; outerMb = savedMb; bindFbo(parent) }

        // diisi SESUDAH anak digambar: anak bisa memakai tileJob yang sama
        val job = tileJob
        job.n = 0
        addPoseIn(job, saved, doubleArrayOf(space[0], space[1], space[2], space[3]), space[4], space[5])
        fx.spaceMb?.let { mb ->
            for (i in mb.indices) {
                val s = mb[i]
                addPoseIn(job, savedMb?.takeIf { it.size == mb.size }?.get(i) ?: saved, doubleArrayOf(s[0], s[1], s[2], s[3]), s[4], s[5])
            }
        }
        if (job.n == 0) return null
        val k = st.k
        job.rectCx = 0f; job.rectCy = 0f; job.rectW = W; job.rectH = H
        job.srcCx = cx; job.srcCy = cy; job.srcW = W * fit; job.srcH = H * fit
        job.insetX = 1f / max(job.srcW * k, 2f); job.insetY = 1f / max(job.srcH * k, 2f)
        job.clipT = 0
        val tileAt = passes.indexOfFirst { it.type == FX_TILE }
        tileParams(job, passes.getOrNull(tileAt))
        return tileStage(f.tex, out, job, passes, tileAt, st, W, H)
    }

    /** Motion blur: rata-rata beberapa pose di dalam bukaan shutter (penjumlahan berbobot sama di buffer kosong). */
    private fun drawMotion(l: Layer, W: Float, H: Float, st: GlStage) {
        val poses = l.mb ?: return
        val x = l.x; val y = l.y; val s = l.s; val r = l.r; val dx = l.dx; val dy = l.dy; val dr = l.dr; val sm = l.sm
        val ar = l.ar; val skx = l.skx; val sky = l.sky
        val saved = outer
        val perPose = outerMb?.takeIf { it.size == poses.size }
        try {
            l.o = 1.0 / (poses.size + 1)
            drawLayer0(l, W, H, st)     // pose tengah dulu: raster dibangun dari sini
            mbLock = true
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)
            for (i in poses.indices) {
                val a = poses[i]
                l.x = a[0]; l.y = a[1]; l.s = a[2]; l.r = a[3]; l.dx = a[4]; l.dy = a[5]; l.dr = a[6]; l.sm = a[7]
                l.ar = a[8]; l.skx = a[9]; l.sky = a[10]
                if (perPose != null) outer = perPose[i]
                drawLayer0(l, W, H, st)
            }
        } finally {
            outer = saved
            mbLock = false
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            l.x = x; l.y = y; l.s = s; l.r = r; l.dx = dx; l.dy = dy; l.dr = dr; l.sm = sm; l.ar = ar; l.skx = skx; l.sky = sky
        }
    }

    fun clearCaches() {
        for (r in rasters.values) { atlas?.free(r); r.bmp?.recycle(); r.bmp = null; r.valid = false; if (r.tex != 0) { GLES20.glDeleteTextures(1, intArrayOf(r.tex), 0); r.tex = 0 } }
        rasters.clear()
        for (pn in pens.values) { if (pn.tex != 0) GLES20.glDeleteTextures(1, intArrayOf(pn.tex), 0); if (pn.ptsTex != 0) GLES20.glDeleteTextures(1, intArrayOf(pn.ptsTex), 0) }
        pens.clear()
        for (g in imgs.values) { if (g.tex != 0) GLES20.glDeleteTextures(1, intArrayOf(g.tex), 0) }
        imgs.clear()
    }

    fun newTex2d(): Int {
        if (freeTex.isNotEmpty()) return freeTex.removeAt(freeTex.size - 1)
        val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0]); glTexInit(GLES20.GL_TEXTURE_2D)
        return ids[0]
    }


    private fun useProg(p: GlProg) {
        if (curProg !== p) { GLES20.glUseProgram(p.id); GLES20.glUniform1i(p.tex, 0); GLES20.glUniform1i(p.maskTex, 1); curProg = p }
    }


    private fun setMvp(l: Layer, st: GlStage) {
        var m = l.drawLin(); val k = st.k
        var px = l.x + l.dx; var py = l.y + l.dy
        val o = outer
        // di dalam ruang group: konten dipindah dari dunia ke tangkapan; quad komposit (fxClip) tetap di kanvas
        if (o != null && l.c !== fxClip) {
            val nx = o[0] * px + o[2] * py + o[4]; val ny = o[1] * px + o[3] * py + o[5]
            px = nx; py = ny; m = linMul(doubleArrayOf(o[0], o[1], o[2], o[3]), m)
        }
        val tx = st.cx + px.toFloat() * k; val ty = st.cy + py.toFloat() * k
        java.util.Arrays.fill(mvp, 0f)
        // kolom 0 = bayangan sumbu u (a, b), kolom 1 = bayangan sumbu v (c, d); y layar menghadap ke bawah
        mvp[0] = (2.0 * m[0] * k / vw).toFloat(); mvp[1] = (-2.0 * m[1] * k / vh).toFloat()
        mvp[4] = (2.0 * m[2] * k / vw).toFloat(); mvp[5] = (-2.0 * m[3] * k / vh).toFloat()
        mvp[10] = 1f; mvp[12] = 2f * tx / vw - 1f; mvp[13] = 1f - 2f * ty / vh; mvp[15] = 1f
    }

    private fun drawLayer(l: Layer, W: Float, H: Float, st: GlStage) {
        // opacity ~0 + blend Normal = tidak ada piksel yang berubah: lewati seluruh pekerjaan GPU (efek, mask, FBO). Hasil sama persis.
        // Sumber video tetap diminta supaya decoder tetap hangat (fade-in tidak menunggu spin-up).
        if (l.o < 1e-4 && l.bm == BM_NORMAL && l.c.id != ghostId) {
            val m0 = l.c.m
            if (l.c.type == "media" && m0 != null && m0.kind == "video" && m0.path != null && !env.isMissingPath(m0.path)) env.videoFor(l)
            return
        }
        val gid = ghostId; val fxl = l.fx
        if (gid != null && fxl != null && fxl.mt != 0 && l.c.id == gid) {
            // hantu: bagian yang tertutup mask tetap terlihat samar supaya jelas apa yang dipotong
            val mt0 = fxl.mt; val o0 = l.o
            fxl.mt = 0; l.o = o0 * .3
            drawWithEffects(l, W, H, st)
            fxl.mt = mt0; l.o = o0
        }
        drawWithEffects(l, W, H, st)
    }

    private fun drawLayer0(l: Layer, W: Float, H: Float, st: GlStage) {
        val c = l.c; val m = c.m
        val alpha = if (l.o < .999) l.o.coerceIn(0.0, 1.0).toFloat() else 1f
        setMvp(l, st)
        if (c.type == "media" && m != null && m.kind == "video") { drawVideo(l, m, W, H, alpha); return }
        if (c.type == "media" && m != null && m.kind == "image") { drawImage(l, m, W, H, alpha); return }
        drawRaster(l, W, H, st, alpha)
    }

    private fun issue(pr: GlProg, oes: Boolean, tex: Int, texM: FloatArray, l: Float, t: Float, r: Float, b: Float,
                      tr: Float, tg: Float, tb: Float, ta: Float, boxX: Float, boxY: Float, ly: Layer, bw: Float, bh: Float) {
        useProg(pr)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(if (oes) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D, tex)
        GLES20.glUniformMatrix4fv(pr.mvp, 1, false, mvp, 0); GLES20.glUniformMatrix4fv(pr.texM, 1, false, texM, 0)
        GLES20.glUniform4f(pr.rect, l, t, r, b); GLES20.glUniform4f(pr.tint, tr * ta, tg * ta, tb * ta, ta)
        GLES20.glUniform2f(pr.box, boxX, boxY)
        when (val k = ly.clip) {
            is Circ -> { GLES20.glUniform1i(pr.clipT, 1); GLES20.glUniform4f(pr.clipA, (k.pct / 100 * sqrt((bw * bw + bh * bh) / 2.0)).toFloat().coerceAtLeast(0f), 0f, 0f, 0f) }
            is Inset -> {
                val cl = -bw / 2 + (k.left / 100 * bw).toFloat(); val ct = -bh / 2 + (k.top / 100 * bh).toFloat()
                val cr = bw / 2 - (k.right / 100 * bw).toFloat(); val cb = bh / 2 - (k.bottom / 100 * bh).toFloat()
                GLES20.glUniform1i(pr.clipT, 2); GLES20.glUniform4f(pr.clipA, cl, ct, cr, cb)
                GLES20.glUniform2f(pr.clipR, min((cr - cl) / 2, (k.roundPct / 100 * bw).toFloat()), min((cb - ct) / 2, (k.roundPct / 100 * bh).toFloat()))
            }
            null -> GLES20.glUniform1i(pr.clipT, 0)
        }
        val cpv = ly.cp
        if (cpv != null) {
            cropLocalInto(cpv, bw, bh, cropTmp)
            GLES20.glUniform1i(pr.cropOn, 1); GLES20.glUniform4f(pr.crop, cropTmp[0], cropTmp[1], cropTmp[2], cropTmp[3]); GLES20.glUniform1f(pr.cropRad, cropTmp[4])
        } else GLES20.glUniform1i(pr.cropOn, 0)
        GLES20.glUniform1i(pr.pat, if (patOn) 1 else 0)
        val fx = ly.fx
        setFx(pr, fx, ly.c.id, bw, bh, ly)
        setInline(pr)
        val wp = fx?.warp
        if (fx != null && wp != null) { bbFull = true; GLES20.glUniform1i(pr.warpOn, 1); mesh.draw(wp, fx.wc) }   // warp menggeser geometri keluar dari kotak
        else { bbTrack(l, t, r, b); GLES20.glUniform1i(pr.warpOn, 0); quad.draw() }
    }

    /** Kunci hasil mask untuk fx ini (mt 5 = SDF pen, mt 6 = cakupan bertumpuk), atau null. Dipakai frame ini maupun prefetch frame berikutnya. */
    private fun maskKeyOf(fx: FxFrame, aspect: Float, bw: Float, bh: Float): SdfKey? {
        val d = penSdfDims(aspect)
        return when (fx.mt) {
            6 -> fx.stack?.let { SdfKey(1, it, d[0] * 4, d[1] * 4, bw, bh) }
            5 -> fx.pen?.let { SdfKey(0, it, d[0], d[1], 0f, 0f) }
            else -> null
        }
    }

    /** detik per frame tampil (diisi PreviewEngine dari vsync): jarak waktu prefetch */
    @Volatile var frameDt = 1.0 / 60

    /**
     * Saat playback, bentuk mask 1-2 frame BERIKUTNYA dihitung di latar belakang sebelum dibutuhkan (fxAt murni terhadap waktu klip): saat frame itu tiba hasilnya
     * sudah ada dan dipakai TEPAT, tanpa selisih. Bila pekerja tak sempat, thread GL memakai bentuk terbaru yang sudah selesai (selisih 1-2 frame), tidak pernah menunggu.
     */
    private fun prefetchMask(l: Layer, aspect: Float, bw: Float, bh: Float) {
        if (!Perf.playing || Perf.exporting) return
        val dt = frameDt
        for (n in 1..2) {
            val f2 = try { fxAt(l.c, l.tl + n * dt) } catch (t: Throwable) { null } ?: continue
            val key = maskKeyOf(f2, aspect, bw, bh) ?: continue
            if (!SdfPool.has(key)) SdfPool.request(l.c.id + "#" + n, key)
        }
    }

    private fun penTex(id: String, key: SdfKey): PvPen? {
        val cur = pens[id]
        if (cur != null && cur.tex != 0 && cur.key == key) return cur
        val n0 = System.nanoTime()
        try { return penTexBuild(id, key) } finally { stageSub(ST_MASK, n0) }
    }

    private fun penTexBuild(id: String, key: SdfKey): PvPen? {
        return try {
            var e = pens[id]; if (e == null) { e = PvPen(); pens[id] = e }
            if (e.tex == 0 || e.key != key) {
                val ready = SdfPool.get(key)
                if (ready != null) uploadSdf(e, ready, key)
                else if (Perf.playing && !Perf.exporting && e.tex != 0) {
                    // playback: hitung di latar belakang, pakai hasil terbaru yang sudah selesai (jangan menunggu di thread GL)
                    cMaskCpu++
                    SdfPool.request(id, key)
                    val d = SdfPool.done(id)
                    if (d != null && d.first != e.key) uploadSdf(e, d.second, d.first)
                } else {
                    cMaskCpu++
                    val data = SdfPool.compute(key); SdfPool.put(key, data); uploadSdf(e, data, key)
                }
            }
            e
        } catch (t: Throwable) { GLES20.glActiveTexture(GLES20.GL_TEXTURE0); null }
    }

    private val stackA = FloatArray(STACK_EXACT_MAX * 4)
    private val stackOp = IntArray(STACK_EXACT_MAX)

    /** Ikat tekstur titik milik [e] di unit 4 (dibuat bila belum ada). */
    private fun bindPoints(e: PvPen) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
        if (e.ptsTex == 0) {
            val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0); e.ptsTex = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, e.ptsTex)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
            e.ptsKey = null
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, e.ptsTex)
    }

    private fun uploadPoints(pts: FloatArray, w: Int, h: Int) {
        val fb = java.nio.ByteBuffer.allocateDirect(pts.size * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(pts); fb.position(0)
        GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RG32F, w, h, 0, GLES30.GL_RG, GLES20.GL_FLOAT, fb)
    }

    /** Titik poligon pen untuk tepi persis; diambil dari KUNCI tekstur jarak yang sedang terunggah, jadi keduanya selalu bentuk yang sama. */
    @Suppress("UNCHECKED_CAST")
    private fun penPoints(e: PvPen): Int {
        val key = e.key as? SdfKey ?: return 0
        if (key.kind != 0) return 0
        bindPoints(e)
        if (e.ptsKey != key) {
            val pts = penExactPoints(key.src as List<PenNode>, key.tw, key.th)
            e.ptsN = pts.size / 2
            if (e.ptsN > 0) uploadPoints(pts, e.ptsN, 1)
            e.ptsKey = key
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        return e.ptsN
    }

    /** Mask bertumpuk: satu baris titik per mask + aturannya sebagai uniform. 0 = terlalu banyak (tekstur saja). */
    @Suppress("UNCHECKED_CAST")
    private fun stackPoints(pr: GlProg, e: PvPen): Int {
        val key = e.key as? SdfKey ?: return 0
        if (key.kind != 1) return 0
        val st = key.src as List<Triple<MaskNow, String, Float>>
        if (st.isEmpty() || st.size > STACK_EXACT_MAX) return 0
        bindPoints(e)
        if (e.ptsKey != key) {
            val polys = st.map { maskPolyPts(it.first, key.bw, key.bh) }
            val w = polys.maxOf { it.size / 2 }
            e.ptsN = if (w in 1..PEN_EXACT_MAX) w else 0
            if (e.ptsN > 0) {
                val all = FloatArray(w * st.size * 2)
                for (k in polys.indices) polys[k].copyInto(all, w * k * 2)
                uploadPoints(all, w, st.size)
            }
            e.ptsKey = key
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if (e.ptsN == 0) return 0
        for (k in st.indices) {
            val (mk, op, o) = st[k]
            stackA[4 * k] = (maskPolyPts(mk, key.bw, key.bh).size / 2).toFloat()
            stackA[4 * k + 1] = mk.f * .3f * min(key.bw, key.bh)
            stackA[4 * k + 2] = if (mk.inv) 1f else 0f
            stackA[4 * k + 3] = o
            stackOp[k] = when (op) { "sub" -> 1; "int" -> 2; else -> 0 }
        }
        GLES20.glUniform4fv(pr.stackA, st.size, stackA, 0)
        GLES20.glUniform1iv(pr.stackOp, st.size, stackOp, 0)
        GLES20.glUniform1f(pr.stackInit, if (st[0].second == "add") 0f else 1f)
        return st.size
    }

    private fun uploadSdf(e: PvPen, data: FloatArray, key: SdfKey) {
        val fresh = e.tex == 0
        if (fresh) { val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0); e.tex = ids[0] }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, e.tex)
        // satu buffer native dipakai ulang (dulu allocateDirect BARU tiap rebuild: tekanan memori native + GC saat titik pen dianimasikan)
        var fb = penBuf
        if (fb == null || fb.capacity() < data.size) {
            fb = java.nio.ByteBuffer.allocateDirect(data.size * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer(); penBuf = fb
        }
        fb!!.clear(); fb.put(data); fb.flip()
        if (fresh || e.tw != key.tw || e.th != key.th) {
            glTexInit(GLES20.GL_TEXTURE_2D)
            GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_R16F, key.tw, key.th, 0, GLES30.GL_RED, GLES20.GL_FLOAT, fb)
        } else {
            // ukuran sama: isi ulang tanpa mengalokasi ulang penyimpanan tekstur (jauh lebih murah di GPU tile-based)
            GLES30.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, key.tw, key.th, GLES30.GL_RED, GLES20.GL_FLOAT, fb)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        e.key = key; e.sig = key.hashCode(); e.tw = key.tw; e.th = key.th
    }

    /** Kirim efek (mask / key / edit) ke shader. Selalu menulis semua uniform efek, jadi tidak ada sisa dari gambar sebelumnya. */
    private fun setFx(pr: GlProg, fx: FxFrame?, clipId: String, bw: Float, bh: Float, ly: Layer? = null) {
        if (fx == null) { GLES20.glUniform1i(pr.maskT, 0); GLES20.glUniform1i(pr.maskM, 0); GLES20.glUniform1i(pr.stackN, 0); GLES20.glUniform1i(pr.keyT, 0); return }
        var exactN = 0
        var stackN = 0
        var mt = fx.mt
        if (mt != 0) {
            val minD = min(bw, bh)
            val hw = fx.mw * bw / 2f; val hh = fx.mh * bh / 2f
            val corner = fx.mq * min(hw, hh)
            val feather = fx.mf * .3f * minD
            val asp = bw / max(bh, 1f)
            if ((mt == 5 || mt == 6) && ly != null && gpuMask == null) prefetchMask(ly, asp, bw, bh)
            if (mt == 6) {
                val pt = maskKeyOf(fx, asp, bw, bh)?.let { penTex(clipId, it) }
                if (pt == null) mt = 0
                else {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, pt.tex); GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glUniform4f(pr.maskD, 1f / (1.5f * bw), 1f / (1.5f * bh), 0f, 1f)
                    stackN = stackPoints(pr, pt)
                }
            }
            if (mt == 5) {
                val pt = maskKeyOf(fx, asp, bw, bh)?.let { penTex(clipId, it) }
                if (pt == null) mt = 0
                else {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, pt.tex); GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glUniform4f(pr.maskD, 1f / (1.5f * bw), 1f / (1.5f * bh), 1.5f * bw / pt.tw, max(fx.mw, .01f))
                    GLES20.glUniform2f(pr.maskE, pt.tw.toFloat(), pt.th.toFloat())
                    exactN = penPoints(pt)
                }
            }
            GLES20.glUniform1i(pr.maskT, mt)
            if (mt != 0) {
                GLES20.glUniform4f(pr.maskA, fx.mx * bw, fx.my * bh, hw, hh)
                GLES20.glUniform4f(pr.maskB, Math.toRadians(fx.mr.toDouble()).toFloat(), corner, feather, if (fx.inv) 1f else 0f)
            if (mt == 6) { GLES20.glUniform4f(pr.maskA, 0f, 0f, 0f, 0f); GLES20.glUniform4f(pr.maskB, 0f, 0f, 1f, 0f) }
                GLES20.glUniform4f(pr.maskC, fx.mn.toFloat(), fx.minner, 0f, 0f)
            }
        } else GLES20.glUniform1i(pr.maskT, 0)
        GLES20.glUniform1i(pr.maskM, if (mt == 5) exactN else 0)
        GLES20.glUniform1i(pr.stackN, if (mt == 6) stackN else 0)
        GLES20.glUniform1i(pr.keyT, fx.kt)
        if (fx.kt != 0) {
            GLES20.glUniform1i(pr.keyAct, fx.act)
            GLES20.glUniform4f(pr.keyA, fx.ka, fx.kb, fx.kc, 0f)
            GLES20.glUniform4f(pr.keyB, fx.ksoft, fx.kspill, 0f, 0f)
            val k = fx.kcol
            GLES20.glUniform4f(pr.keyC, ((k shr 16) and 0xFF) / 255f, ((k shr 8) and 0xFF) / 255f, (k and 0xFF) / 255f, 1f)
            GLES20.glUniform4f(pr.edit, Math.toRadians(fx.ea.toDouble()).toFloat(), fx.es, fx.eb, 0f)
        }
    }

    private fun drawVideo(l: Layer, m: MediaRef, W: Float, H: Float, alpha: Float) {
        val path = m.path
        if (path == null || env.isMissingPath(path)) { drawRaster(l, W, H, curSt, alpha); return }
        val s = env.videoFor(l)
        val (mw, mh) = mediaBox(m, W, H)   // native: rasio asli; format lama / sample: kanvas
        if (s != null && s.hasFrame) {
            val sw = if (s.dispW > 0) s.dispW else m.w; val sh = if (s.dispH > 0) s.dispH else m.h
            var hw = mw / 2; var hh = mh / 2
            if (sw > 0 && sh > 0) {
                val kx = mw / sw; val ky = mh / sh; val k = if (m.fit != "contain") max(kx, ky) else min(kx, ky)
                hw = sw * k / 2; hh = sh * k / 2
            }
            issue(if (s.oes) pOes else p2d, s.oes, s.tex, s.texM, -hw, -hh, hw, hh, 1f, 1f, 1f, alpha, mw / 2, mh / 2, l, mw, mh)
        } else {
            issue(p2d, false, white, GL_ID4, -mw / 2, -mh / 2, mw / 2, mh / 2, 0.106f, 0.106f, 0.106f, alpha, mw / 2, mh / 2, l, mw, mh)
        }
    }

    private fun drawImage(l: Layer, m: MediaRef, W: Float, H: Float, alpha: Float) {
        val path = m.path
        if (path == null || env.isMissingPath(path)) { drawRaster(l, W, H, curSt, alpha); return }
        var im = imgs[path]
        if (im == null) { im = PvImg(); imgs[path] = im; startLoad(path, im) }
        val (mw, mh) = mediaBox(m, W, H)
        if (im.state == 1) {
            // stiker beranimasi: satu lembar sprite, bingkai dipilih dari waktu klip (preview = export)
            val sp = spriteOf(path)
            val iw = im.w.toFloat() / (sp?.get(0) ?: 1); val ih = im.h.toFloat() / (sp?.get(1) ?: 1)
            val uv = if (sp == null) GL_FLIP else spriteM.also { spriteMatrix(sp, spriteFrame(sp, l.atl), it) }
            val kx = mw / iw; val ky = mh / ih; val k = if (m.fit != "contain") max(kx, ky) else min(kx, ky)
            val hw = iw * k / 2; val hh = ih * k / 2
            issue(p2d, false, im.tex, uv, -hw, -hh, hw, hh, 1f, 1f, 1f, alpha, mw / 2, mh / 2, l, mw, mh)
        } else if (im.state == 2) {
            env.addMissing(path); drawRaster(l, W, H, curSt, alpha)
        } else {
            issue(p2d, false, white, GL_ID4, -mw / 2, -mh / 2, mw / 2, mh / 2, 0.106f, 0.106f, 0.106f, alpha, mw / 2, mh / 2, l, mw, mh)
        }
    }

    private fun startLoad(path: String, im: PvImg) {
        env.loadImage(path) { b ->
            if (b == null) { if (++im.tries < 3 && java.io.File(path).exists()) startLoad(path, im) else im.state = 2 }
            else {
                try {
                    val bb = if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
                    val tex = newTex2d()
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex); GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bb, 0)
                    GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
                    im.tex = tex; im.w = bb.width; im.h = bb.height; im.state = 1
                    if (bb !== b) bb.recycle()
                } catch (e: Throwable) { im.state = 2 }
                b.recycle()
            }
            env.redraw()
        }
    }

    // ---- raster: teks, shape, sample, placeholder (via Painter yang sama dengan export) ----

    private val tmpR = RectF()

    private fun rsIdx(x: Double): Int = Math.round(ln(x.coerceIn(0.2, 6.0)) / ln(2.0) * 4.0).toInt()

    private fun drawRaster(l: Layer, W: Float, H: Float, st: GlStage, alpha: Float) {
        val r = rasterFor(l, W, H, st) ?: return
        val a = atlas
        var tex = r.tex; var m = GL_FLIP
        if (r.slot >= 0 && a != null) { a.texMatrix(r, atlasM); tex = a.tex; m = atlasM }
        issue(p2d, false, tex, m, r.l, r.t, r.r, r.b, 1f, 1f, 1f, alpha, 0f, 0f, l, r.bw, r.bh)
    }

    // hasil rasterPlan (dipakai bersama jalur Skia di rasterFor dan jalur GPU di prepareShapes, supaya keputusan "perlu raster ulang?" identik)
    private var planIdx = 0; private var planA: String? = null; private var planB: String? = null

    /** Hitung kunci raster layer ke sigTmp / planIdx / planA / planB. false = layer tak punya konten raster. */
    private fun rasterPlan(l: Layer, W: Float, H: Float, st: GlStage, ent: PvRaster): Boolean {
        val c = l.c
        val sg = sigTmp; java.util.Arrays.fill(sg, 0.0)
        var a: String? = null; var b: String? = null; var idx = 0
        when (c.type) {
            "text" -> {
                val tx = c.tx ?: return false
                idx = rsIdx((if (l.rsMag > 0) l.rsMag else linMag(l.drawLin())) * st.k)
                sg[0] = 1.0; sg[1] = l.ts; sg[2] = l.tw; sg[3] = tx.color.toDouble(); sg[4] = if (tx.bg) 1.0 else 0.0; a = tx.text; b = tx.font
            }
            "shape" -> {
                val sh = c.sh ?: return false
                idx = rsIdx((if (l.rsMag > 0) l.rsMag else linMag(l.drawLin())) * st.k)
                sg[0] = 2.0; sg[1] = l.ss; sg[2] = l.sw; sg[3] = sh.asp; sg[4] = sh.fill.toDouble(); sg[5] = sh.stroke?.toDouble() ?: -1e12; a = sh.shape
            }
            else -> {
                val m = c.m ?: return false
                sg[0] = 3.0; sg[1] = if (m.kind == "sample") c.inn + l.atl * c.speed else 0.0; sg[2] = m.hue.toDouble()
                sg[3] = if (env.isMissing(l)) 1.0 else 0.0; sg[4] = if (m.kind == "audio") 1.0 else 0.0; sg[5] = W.toDouble(); sg[6] = H.toDouble(); a = m.kind
            }
        }
        // selama cubit: bitmap yang ada dipertahankan sampai skalanya melenceng > 1 oktaf (idx = 1/4 oktaf per langkah); selebihnya cuma ditarik / ditekan GPU.
        // Membangun ulang (gambar CPU + unggah tekstur sampai 2048x2048) tiap langkah 19% inilah yang membuat shape tersendat saat zoom.
        if (viewBusy && ent.valid && (c.type == "shape" || c.type == "text")) {
            val prev = ent.sig[7].toInt()
            if (kotlin.math.abs(idx - prev) < 5) idx = prev
        }
        sg[8] = (l.sty?.sig ?: 0L).toDouble()   // gaya kaya (fill / stroke / shadow / animasi / titik): berubah -> raster ulang
        // Isi yang berubah tiap frame (ukuran / gaya / teks beranimasi) membangun ulang bitmap sampai 2048x2048 + unggah tiap frame. Selama PLAYBACK, setelah beberapa frame
        // berturut-turut berubah, resolusinya diturunkan separuh (seperempat piksel); berhenti playback -> kembali penuh (satu kali bangun ulang). Scrub / export tidak terpengaruh.
        if (c.type == "shape" || c.type == "text") {
            if (ent.planFrame != frameNo) {
                ent.planFrame = frameNo
                var ch = !ent.valid || ent.sigA != a || ent.sigB != b
                if (!ch) for (k in 0 until 7) if (sg[k] != ent.sig[k]) { ch = true; break }
                if (!ch && sg[8] != ent.sig[8]) ch = true
                if (ch) { ent.chg = if (frameNo - ent.chgFrame <= 2) ent.chg + 1 else 1; ent.chgFrame = frameNo }
                else if (frameNo - ent.chgFrame > 6) ent.chg = 0
                if (!Perf.playing || Perf.exporting) ent.lod = 0 else if (ent.lod == 0 && ent.chg >= 3) ent.lod = 1 else if (ent.lod == 1 && ent.chg == 0) ent.lod = 0
            }
            if (ent.lod == 1) idx = max(idx - 4, -9)
        }
        sg[7] = idx.toDouble()
        planIdx = idx; planA = a; planB = b
        return true
    }
    private fun planStale(ent: PvRaster) = !ent.valid || !java.util.Arrays.equals(sigTmp, ent.sig) || ent.sigA != planA || ent.sigB != planB
    private fun planCommit(ent: PvRaster) { System.arraycopy(sigTmp, 0, ent.sig, 0, 10); ent.sigA = planA; ent.sigB = planB }

    private fun rasterFor(l: Layer, W: Float, H: Float, st: GlStage): PvRaster? {
        val c = l.c
        var ent = rasters[c.id]
        if (ent == null) { ent = PvRaster(); rasters[c.id] = ent }
        ent.used = frameNo
        if (mbLock && ent.valid) return ent
        if (!rasterPlan(l, W, H, st, ent)) return null
        if (planStale(ent) && !((c.type == "text" || c.type == "shape") && deferRaster(ent, c.id))) {
            val n0 = System.nanoTime(); buildRaster(ent, l, W, H, planIdx); val dn = System.nanoTime() - n0
            stageSub(if (c.type == "text") ST_TEXT else ST_SHAPE, n0)
            rebuildNs += dn; BenchLog.raster(l.c.type, dn); planCommit(ent); cSkia++
        }
        return if (ent.valid) ent else null
    }

    /** Shape yang terbukti cocok dengan jalur GPU: preset polos, fill + garis solid, tanpa gaya kaya, rasio 1 (garis anisotropik hanya benar di Skia). */
    private fun shapeGpuEligible(l: Layer): Boolean {
        val sh = l.c.sh ?: return false
        return l.c.type == "shape" && l.sty?.shape == null && sh.asp == 1.0 && sh.shape != "path" && SHAPES[sh.shape] != null
    }

    /**
     * Raster shape polos di GPU SEBELUM adegan digambar (seperti prepareMasks: pergantian framebuffer di tengah adegan memecah render pass GPU tile-based).
     * Yang berhasil ditandai valid dengan kunci yang sama seperti jalur Skia, jadi rasterFor tidak membangun ulang; yang gagal / tak berlaku dibiarkan ke Skia.
     */
    private fun prepareShapes(gv: GlVec?, gr: GlVecRich?, layers: List<Layer>, W: Float, H: Float, st: GlStage) {
        var did = false
        atlasBound = false
        // dua putaran: semua yang masuk atlas dulu (satu FBO, tanpa jeda), baru yang memakai tekstur sendiri
        for (pass in 0..1) for (l in layers) {
            if (l.o < 1e-4) continue
            val plain = gv != null && shapeGpuEligible(l)
            val rich = !plain && gr != null && shapeRichEligible(l, gr)
            if (!plain && !rich) continue
            var ent = rasters[l.c.id]
            if (ent == null) { ent = PvRaster(); rasters[l.c.id] = ent }
            ent.used = frameNo
            if (!rasterPlan(l, W, H, st, ent) || !planStale(ent) || deferRaster(ent, l.c.id)) continue
            val a = atlas
            var inAtlas = false
            if (a != null && ent.noAtlasFrame != frameNo) {
                rasterGeom(ent, l, W, H, planIdx)
                inAtlas = a.fits(ent.tw, ent.th)
            }
            if (inAtlas != (pass == 0)) continue
            if (inAtlas && !a!!.place(ent, ent.tw, ent.th)) {
                // penuh: frame ini pakai tekstur sendiri (putaran 1), atlas ditata ulang di awal frame berikutnya
                atlasFull = true; ent.noAtlasFrame = frameNo; leaveAtlas(ent)
                continue
            }
            if (!inAtlas) leaveAtlas(ent)
            val n0 = System.nanoTime()
            val ok = if (plain) buildShapeGpu(gv!!, ent, l, W, H, planIdx, inAtlas) else buildShapeRichGpu(gr!!, ent, l, W, H, planIdx, inAtlas)
            val dn = System.nanoTime() - n0
            if (!ok && inAtlas) leaveAtlas(ent)     // gagal sebelum sempat menggambar: kotaknya tidak boleh tertinggal dipakai
            rebuildNs += dn; BenchLog.raster("shape", dn)
            did = true            // gagal pun bisa sudah mengganti framebuffer / state: selalu dipulihkan
            if (ok) { planCommit(ent); if (inAtlas) BenchLog.atlasHit(); if (plain) cShapeGpu++ else cRichGpu++ } else if (rich) cRichFail++
        }
        if (did) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, curFbo)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glEnable(GLES20.GL_BLEND); curProg = null
        }
    }

    /** Ikat FBO atlas (sekali per frame) dan kosongkan kotak [e]. */
    private fun beginSlot(a: ShapeAtlas, e: PvRaster) {
        if (!atlasBound) { GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, a.fbo); atlasBound = true }
        a.clear(e)
    }

    private fun endSlot(e: PvRaster, ok: Boolean, tw: Int, th: Int): Boolean {
        if (!ok) { leaveAtlas(e); return false }
        dropOwnStore(e)
        e.aw = tw; e.ah = th
        e.valid = true
        return true
    }

    /** Shape bergaya kaya (ShapeExt: banyak fill / stroke, gradien, cap / join / dash, titik vektor) yang fiturnya lolos self-test dan masih dalam batas jumlah cat. */
    private fun shapeRichEligible(l: Layer, gr: GlVecRich): Boolean {
        val sh = l.c.sh ?: return false
        val ss = l.sty?.shape ?: return false
        if (l.c.type != "shape" || sh.asp != 1.0) return false     // garis anisotropik hanya benar di Skia
        if (ss.nodes == null && (sh.shape == "path" || SHAPES[sh.shape] == null)) return false
        val need = richNeedBits(ss)
        val ok = need >= 0 && (gr.feat and need) == need
        if (!ok) cRichOut++
        return ok
    }

    private fun buildShapeRichGpu(gr: GlVecRich, e: PvRaster, l: Layer, W: Float, H: Float, idx: Int, inAtlas: Boolean): Boolean {
        val sh = l.c.sh ?: return false
        val ss = l.sty?.shape ?: return false
        val nodes = ss.nodes
        val path: android.graphics.Path
        if (nodes != null) { if (nodes.size < 2) return false; penPath(nodes, ss.closed, 100.0, rPath); path = rPath }
        else path = painter.shapePath(sh.shape)
        rasterGeom(e, l, W, H, idx)
        val tw = e.tw; val th = e.th; val rs = geoRs
        val sx = l.ss / 100.0
        if (tw < 2 || th < 2 || sx <= 0.0) return false
        val k = (sx * rs).toFloat()                        // piksel per satuan path
        path.computeBounds(rBlk, true)
        var ct: GlVecRich.Contour? = null; var err = 0.1f / k
        for (attempt in 0 until 3) { ct = GlVecRich.approxContour(path, err); if (ct != null) break; err *= 4f }
        val c = ct ?: return false
        if (!c.closed && (gr.feat and RF_OPEN) == 0) return false
        val m = c.pts.size / 2
        val nF = ss.fills.size; val nS = ss.strokes.size
        val d = rDraw
        if (d.pts.size < c.pts.size) d.pts = FloatArray(c.pts.size)
        val ox = geoLeft; val oy = geoTop
        for (i in 0 until m) { d.pts[i * 2] = ((c.pts[i * 2] * sx - ox) * rs).toFloat(); d.pts[i * 2 + 1] = ((c.pts[i * 2 + 1] * sx - oy) * rs).toFloat() }
        d.m = m; d.closed = c.closed
        d.nf = nF; d.ns = nS
        for (i in 0 until nF) if (!fillToGPaint(ss.fills[i], rBlk.left, rBlk.top, rBlk.right, rBlk.bottom, sx, ox, oy, rs, d.fills[i])) return false
        for (i in 0 until nS) {
            val s = ss.strokes[i]; val g = d.strokes[i]
            if (!fillToGPaint(s.fill, rBlk.left, rBlk.top, rBlk.right, rBlk.bottom, sx, ox, oy, rs, g.paint)) return false
            d.above[i] = ss.fillsAbove(i); g.half = s.w * k / 2f; g.cap = s.cap; g.join = s.join; g.miter = s.miter
            g.dash = s.dash * k; g.gap = s.gap * k; g.doff = s.doff * k; g.op = s.op
        }
        if (inAtlas) {
            val a = atlas ?: return false
            beginSlot(a, e)
            return endSlot(e, gr.render(0, tw, th, false, d, 40_000_000L, true, a.originX(e), a.originY(e)), tw, th)
        }
        if (e.tex == 0) e.tex = newTex2d()
        val respec = e.aw != tw || e.ah != th
        // gerbang biaya persis dari pita baris (piksel x segmen per pita); terlalu mahal -> Skia, sebelum menyentuh state GL
        if (!gr.render(e.tex, tw, th, respec, d, 40_000_000L)) { e.aw = 0; e.ah = 0; return false }
        e.aw = tw; e.ah = th
        e.bmp?.recycle(); e.bmp = null
        e.valid = true
        return true
    }

    private fun premulOf(c: Int, out: FloatArray) {
        val a = ((c ushr 24) and 0xFF) / 255f
        out[0] = ((c shr 16) and 0xFF) / 255f * a; out[1] = ((c shr 8) and 0xFF) / 255f * a; out[2] = (c and 0xFF) / 255f * a; out[3] = a
    }
    private val vFill = FloatArray(4); private val vStroke = FloatArray(4)

    private fun buildShapeGpu(gv: GlVec, e: PvRaster, l: Layer, W: Float, H: Float, idx: Int, inAtlas: Boolean): Boolean {
        val sh = l.c.sh ?: return false
        val def = SHAPES[sh.shape] ?: return false
        rasterGeom(e, l, W, H, idx)
        val tw = e.tw; val th = e.th; val rs = geoRs
        val sx = l.ss / 100.0
        if (tw < 2 || th < 2 || sx <= 0.0) return false
        val k = (sx * rs).toFloat()                        // piksel per satuan path
        var raw: FloatArray? = null; var err = 0.08f / k   // galat pendekatan kurva <= 0,08 piksel
        for (attempt in 0 until 3) { raw = GlVec.approx(painter.shapePath(sh.shape), err); if (raw != null) break; err *= 4f }
        val src = raw ?: return false
        val m = src.size / 2
        if (tw.toLong() * th * m > 40_000_000L) return false   // terlalu mahal per frame di GPU: biarkan Skia
        val px = FloatArray(src.size)
        val ox = geoLeft; val oy = geoTop
        for (i in 0 until m) { px[i * 2] = ((src[i * 2] * sx - ox) * rs).toFloat(); px[i * 2 + 1] = ((src[i * 2 + 1] * sx - oy) * rs).toFloat() }
        premulOf(sh.fill, vFill)
        val sc = sh.stroke
        if (sc != null) premulOf(sc, vStroke) else java.util.Arrays.fill(vStroke, 0f)
        val w = if (def.starStroke) 6f else l.sw.toFloat()
        val half = if (sc != null && w > 0f) (w * sx * rs / 2).toFloat() else 0f
        if (inAtlas) {
            val a = atlas ?: return false
            beginSlot(a, e)
            return endSlot(e, gv.render(0, tw, th, false, px, vFill, vStroke, half, true, a.originX(e), a.originY(e)), tw, th)
        }
        if (e.tex == 0) e.tex = newTex2d()
        val respec = e.aw != tw || e.ah != th
        if (!gv.render(e.tex, tw, th, respec, px, vFill, vStroke, half)) { e.aw = 0; e.ah = 0; return false }
        e.aw = tw; e.ah = th
        e.bmp?.recycle(); e.bmp = null
        e.valid = true
        return true
    }

    private var geoRs = 1.0; private var geoLeft = 0f; private var geoTop = 0f

    /** Kotak & ukuran raster layer (sama untuk jalur Skia dan GPU): mengisi e.l/t/r/b/tw/th/bw/bh dan geoRs / geoLeft / geoTop. */
    private fun rasterGeom(e: PvRaster, l: Layer, W: Float, H: Float, idx: Int) {
        val c = l.c
        var rs = 2.0.pow(idx / 4.0)
        var left = 0f; var top = 0f; var right = 0f; var bottom = 0f
        when (c.type) {
            "text", "shape" -> {
                // batas gambar (outline, shadow, ruang animasi, titik vektor) dihitung Painter: satu tempat untuk jalur lama dan kaya
                val bx = painter.boxOf(l, W, H); e.bw = bx.first; e.bh = bx.second
                painter.contentBounds(l, W, H, rs, tmpR)
                left = tmpR.left; right = tmpR.right; top = tmpR.top; bottom = tmpR.bottom
            }
            else -> {
                val mm = c.m; val (mw, mh) = if (mm != null) mediaBox(mm, W, H) else (W to H)
                e.bw = mw; e.bh = mh; left = -mw / 2; right = mw / 2; top = -mh / 2; bottom = mh / 2
                rs = 512.0 / max(mw, mh)
            }
        }
        val ew = max(1e-3f, right - left); val eh = max(1e-3f, bottom - top)
        val maxD = max(ew, eh)
        if (maxD * rs > 2048.0) rs = 2048.0 / maxD
        var tw = ceil(ew * rs).toInt().coerceIn(1, 2048); var th = ceil(eh * rs).toInt().coerceIn(1, 2048)
        // teks / shape: bulatkan ke kelipatan 32 agar animasi ukuran tidak mengalokasi ulang tekstur & bitmap tiap frame (sisanya transparan)
        if (c.type == "text" || c.type == "shape") { tw = (tw + 31 and 31.inv()).coerceAtMost(2048); th = (th + 31 and 31.inv()).coerceAtMost(2048) }
        e.l = left; e.t = top; e.r = left + (tw / rs).toFloat(); e.b = top + (th / rs).toFloat(); e.tw = tw; e.th = th
        geoRs = rs; geoLeft = left; geoTop = top
    }

    private fun buildRaster(e: PvRaster, l: Layer, W: Float, H: Float, idx: Int) {
        leaveAtlas(e)
        rasterGeom(e, l, W, H, idx)
        val tw = e.tw; val th = e.th; val rs = geoRs; val left = geoLeft; val top = geoTop
        val old = e.bmp
        val bmp: Bitmap
        if (old == null || old.isRecycled || old.width != tw || old.height != th) { old?.recycle(); bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888); e.bmp = bmp }
        else { old.eraseColor(0); bmp = old }
        val cv = android.graphics.Canvas(bmp)
        cv.scale(rs.toFloat(), rs.toFloat()); cv.translate(-left, -top)
        painter.drawContent(cv, l, e.bw, e.bh, fp, false)
        if (e.tex == 0) e.tex = newTex2d()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, e.tex)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        e.aw = tw; e.ah = th
        e.valid = true
    }

    private class TextJob(val e: PvRaster, val l: Layer, val bmp: Bitmap, val rs: Float, val left: Float, val top: Float,
                          val sig: DoubleArray, val a: String?, val b: String?) { var ok = false }

    /** Satu Painter per thread: Paint / Path / cache font di Painter tidak thread-safe. */
    private fun drawJob(j: TextJob, p: Painter) {
        j.ok = runCatching {
            val cv = android.graphics.Canvas(j.bmp)
            cv.scale(j.rs, j.rs); cv.translate(-j.left, -j.top)
            p.drawContent(cv, j.l, j.e.bw, j.e.bh, fp, false)
        }.onFailure { Diag.warn("raster teks paralel gagal", it) }.isSuccess
    }

    /** Dua teks atau lebih yang perlu raster ulang digambar paralel di beberapa core; unggah tekstur tetap di thread GL. */
    private fun startTexts(layers: List<Layer>, W: Float, H: Float, st: GlStage) {
        val n0 = System.nanoTime()
        val jobs = ArrayList<TextJob>()
        val seen = HashSet<String>()
        for (l in layers) {
            if (l.c.type != "text" || l.o < 1e-4 || !seen.add(l.c.id)) continue
            val e = rasters.getOrPut(l.c.id) { PvRaster() }
            e.used = frameNo
            if (!rasterPlan(l, W, H, st, e) || !planStale(e) || deferRaster(e, l.c.id)) continue
            rasterGeom(e, l, W, H, planIdx)
            val old = e.bmp
            val bmp = if (old == null || old.isRecycled || old.width != e.tw || old.height != e.th) {
                old?.recycle(); Bitmap.createBitmap(e.tw, e.th, Bitmap.Config.ARGB_8888).also { e.bmp = it }
            } else old.apply { eraseColor(0) }
            jobs.add(TextJob(e, l, bmp, geoRs.toFloat(), geoLeft, geoTop, sigTmp.copyOf(), planA, planB))
        }
        textJobs = jobs
        // FutureTask: run() kedua jadi no-op, jadi GL thread boleh mengambil job yang belum dimulai pool (lihat finishTexts)
        textRuns = jobs.map { j -> java.util.concurrent.FutureTask<Unit>({ drawJob(j, POOL_PAINTER.get()!!) }, Unit).also { RASTER_POOL.execute(it) } }
        textStartNs = System.nanoTime() - n0
    }

    /** Tunggu raster teks yang berjalan di belakang, lalu unggah. Yang tercatat hanya waktu GL thread tertahan. */
    private fun finishTexts() {
        val jobs = textJobs
        if (jobs.isEmpty()) return
        val n0 = System.nanoTime()
        // pool mengambil antrean dari depan, GL thread dari belakang; POOL_PAINTER memberi GL thread Painter-nya sendiri
        for (i in textRuns.indices.reversed()) textRuns[i].run()
        for (f in textRuns) runCatching { f.get() }
        textJobs = emptyList(); textRuns = emptyList()
        for (j in jobs) {
            if (!j.ok) continue        // tetap basi: rasterFor mengulang lewat jalur biasa
            val e = j.e
            if (e.tex == 0) e.tex = newTex2d()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, e.tex)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, j.bmp, 0)
            e.aw = e.tw; e.ah = e.th; e.valid = true
            System.arraycopy(j.sig, 0, e.sig, 0, 10); e.sigA = j.a; e.sigB = j.b
            cSkia++
        }
        val dn = textStartNs + System.nanoTime() - n0
        rebuildNs += dn; BenchLog.raster("text", dn); BenchLog.stage(ST_TEXT, dn)
    }

    private var textJobs: List<TextJob> = emptyList()
    private var textRuns: List<java.util.concurrent.FutureTask<Unit>> = emptyList()
    private var textStartNs = 0L

    private fun freeRaster(r: PvRaster) {
        atlas?.free(r)
        r.bmp?.recycle(); r.bmp = null; r.valid = false
        if (r.tex != 0) { if (freeTex.size < 16) freeTex.add(r.tex) else GLES20.glDeleteTextures(1, intArrayOf(r.tex), 0); r.tex = 0 }
    }

    private fun pruneRasters(p: Project) {
        val ids = HashSet<String>()
        for (c in p.leafClips()) ids.add(c.id)
        val it = rasters.entries.iterator()
        while (it.hasNext()) { val en = it.next(); if (en.key !in ids) { freeRaster(en.value); it.remove() } }
        val pit = pens.entries.iterator()
        while (pit.hasNext()) { val en = pit.next(); if (en.key !in ids) { if (en.value.tex != 0) GLES20.glDeleteTextures(1, intArrayOf(en.value.tex), 0); if (en.value.ptsTex != 0) GLES20.glDeleteTextures(1, intArrayOf(en.value.ptsTex), 0); SdfPool.forget(en.key); pit.remove() } }
        while (rasters.size > 24) {
            var oldest: String? = null; var ou = Long.MAX_VALUE
            for ((k, v) in rasters) if (v.used < ou) { ou = v.used; oldest = k }
            val ok = oldest ?: break
            rasters.remove(ok)?.let { freeRaster(it) }
        }
        trimRasterBytes()
    }

    /**
     * Anggaran MEMORI raster (teks / shape): 24 raster sampai 2048x2048 bisa 400 MB tekstur, terlalu besar untuk HP RAM kecil. Anggaran mengikuti batas heap
     * (<= 256 MB: 96 MB, <= 512 MB: 160 MB, selain itu 256 MB); yang paling lama tak dipakai dibuang lebih dulu, yang dipakai frame ini tidak pernah.
     */
    private val rasterBudget: Long = Runtime.getRuntime().maxMemory().let { if (it <= (256L shl 20)) 96L shl 20 else if (it <= (512L shl 20)) 160L shl 20 else 256L shl 20 }

    private fun trimRasterBytes() {
        var bytes = 0L
        for (v in rasters.values) if (v.tex != 0) bytes += v.aw.toLong() * v.ah * 4
        while (bytes > rasterBudget) {
            var oldest: String? = null; var ou = Long.MAX_VALUE
            for ((k, v) in rasters) if (v.tex != 0 && v.used != frameNo && v.used < ou) { ou = v.used; oldest = k }
            val ok = oldest ?: break
            val r = rasters.remove(ok) ?: break
            bytes -= r.aw.toLong() * r.ah * 4
            freeRaster(r)
        }
    }}
