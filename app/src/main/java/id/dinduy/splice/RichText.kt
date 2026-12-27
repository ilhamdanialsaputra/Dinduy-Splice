package id.dinduy.splice

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.*

/* =====================================================================================
 * RichText.kt — gambar teks kaya + shape berlapis di atas android.graphics.Canvas.
 * Dipakai Painter (satu-satunya kode gambar layer): preview GL (raster), export, thumbnail, dan jalur Canvas cadangan.
 *   Teks  : align (kiri / tengah / kanan / justify), letter spacing, line spacing, gradient fill, outline, shadow,
 *           animasi per karakter / kata / baris, teks mengikuti jalur lengkung.
 *   Shape : beberapa fill (solid / linear / radial) + beberapa stroke (cap, join, dash), jalur dari titik vektor.
 * Klip tanpa data baru TIDAK lewat sini (Painter memakai jalur lama persis).
 * ===================================================================================== */

internal class RGlyph(val s: String, var rx: Float, var adv: Float, val line: Int, val word: Int, val vis: Boolean)

internal class RLayout(
    val lines: List<String>, val g: Array<RGlyph>, val lineW: FloatArray, val lineOff: FloatArray, val baseY: FloatArray,
    val w: Float, val h: Float, val words: Int, val vis: Int, val lhPx: Float,
)

/** Jalur Bézier dari titik pen, dikali [scale] (shape: 100 = ruang 100x100; teks: TEXT_PATH_REF px). */
internal fun penPath(nodes: List<PenNode>, closed: Boolean, scale: Double, out: Path) {
    out.reset(); val n = nodes.size; if (n == 0) return
    out.moveTo((nodes[0].x * scale).toFloat(), (nodes[0].y * scale).toFloat())
    val segs = if (closed && n >= 3) n else n - 1
    for (i in 0 until segs) {
        val a = nodes[i]; val b = nodes[(i + 1) % n]
        out.cubicTo(((a.x + a.ox) * scale).toFloat(), ((a.y + a.oy) * scale).toFloat(), ((b.x + b.ix) * scale).toFloat(), ((b.y + b.iy) * scale).toFloat(), (b.x * scale).toFloat(), (b.y * scale).toFloat())
    }
    if (closed && n >= 3) out.close()
}

/** Shader gradient untuk fill di dalam kotak r; null untuk fill solid. */
internal fun fillShader(f: FillNow, r: RectF): Shader? {
    if (f.kind == 0 || f.colors.size < 2) return null
    if (f.kind == 1) {
        val a = Math.toRadians(f.ang.toDouble()); val dx = cos(a).toFloat(); val dy = sin(a).toFloat()
        val half = (abs(dx) * r.width() + abs(dy) * r.height()) / 2f
        val cx = r.centerX(); val cy = r.centerY()
        return LinearGradient(cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half, f.colors, f.pos, Shader.TileMode.CLAMP)
    }
    val rad = max(1e-3f, f.rad * max(r.width(), r.height()))
    return RadialGradient(r.left + f.cx * r.width(), r.top + f.cy * r.height(), rad, f.colors, f.pos, Shader.TileMode.CLAMP)
}

private fun withAlpha(col: Int, a: Float): Int = (col and 0xFFFFFF) or ((a * 255f).roundToInt().coerceIn(0, 255) shl 24)

private fun paintFill(p: Paint, f: FillNow, sh: Shader?, a: Float) {
    if (sh != null) { p.shader = sh; p.color = Color.BLACK; p.alpha = (255f * a * f.op).roundToInt().coerceIn(0, 255) }
    else { p.shader = null; val col = f.colors[0]; p.color = col; p.alpha = (Color.alpha(col) * a * f.op).roundToInt().coerceIn(0, 255) }
}

private fun capOf(i: Int) = when (i) { 0 -> Paint.Cap.BUTT; 2 -> Paint.Cap.SQUARE; else -> Paint.Cap.ROUND }
private fun joinOf(i: Int) = when (i) { 0 -> Paint.Join.MITER; 2 -> Paint.Join.BEVEL; else -> Paint.Join.ROUND }

private fun configStroke(p: Paint, s: StrokeNow, width: Float) {
    p.style = Paint.Style.STROKE; p.strokeWidth = width; p.strokeCap = capOf(s.cap); p.strokeJoin = joinOf(s.join); p.strokeMiter = s.miter
    p.pathEffect = if (s.dash > 0f) DashPathEffect(floatArrayOf(s.dash, max(s.gap, .01f)), s.doff) else null
}

internal class RichPaint {
    private val fp = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sp = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mp = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tmpP = Path(); private val shapeP = Path()
    private val rect = RectF(); private val blk = RectF()
    private val mtx = Matrix(); private val inv = Matrix()
    private val pos = FloatArray(2); private val tan = FloatArray(2)
    private var cacheKey: String? = null; private var cache: RLayout? = null

    /* ---------------- layout teks ---------------- */

    private fun setupText(p: Paint, size: Float, face: Typeface, ls: Float) {
        p.textSize = size.coerceAtLeast(1f); p.typeface = face; p.letterSpacing = ls; p.textAlign = Paint.Align.LEFT
    }

    fun layoutFor(tx: TextSpec, st: TextStyleNow, size: Float, face: Typeface): RLayout {
        val key = tx.text + "\u0001" + size + "|" + System.identityHashCode(face) + "|" + st.ls + "|" + st.lh + "|" + st.align
        val c = cache; if (c != null && key == cacheKey) return c
        setupText(mp, size, face, st.ls)
        val lo = layoutText(tx.text, mp, size.coerceAtLeast(1f), st.lh, st.align, st.ls)
        cacheKey = key; cache = lo
        return lo
    }

    private fun layoutText(text: String, p: Paint, size: Float, lh: Float, align: Int, ls: Float): RLayout {
        val lines = text.split('\n')
        val fm = p.fontMetrics
        val lhPx = size * lh
        val glyphs = ArrayList<RGlyph>()
        val firstOf = IntArray(lines.size); val lineW = FloatArray(lines.size)
        var word = -1; var vis = 0
        lines.forEachIndexed { li, s ->
            firstOf[li] = glyphs.size
            var start = 0; var x0 = 0f; var prevSpace = true
            while (start < s.length) {
                val e = start + Character.charCount(s.codePointAt(start))
                val x1 = p.measureText(s, 0, e)
                val blank = s.substring(start, e).isBlank()
                if (!blank && prevSpace) word++
                prevSpace = blank
                glyphs.add(RGlyph(s.substring(start, e), x0, x1 - x0, li, max(word, 0), !blank))
                if (!blank) vis++
                x0 = x1; start = e
            }
            lineW[li] = if (glyphs.size > firstOf[li]) max(0f, x0 - ls * size) else 0f
        }
        val w = max(1f, lineW.maxOrNull() ?: 1f)
        // justify: tiap baris kecuali yang terakhir, selisih lebar dibagi rata ke spasi
        if (align == 3) for (li in 0 until lines.size - 1) {
            val a = firstOf[li]; val z = if (li + 1 < lines.size) firstOf[li + 1] else glyphs.size
            var spaces = 0; for (i in a until z) if (!glyphs[i].vis) spaces++
            val extra = w - lineW[li]
            if (spaces > 0 && extra > 0f) {
                val per = extra / spaces; var run = 0f
                for (i in a until z) { val g = glyphs[i]; g.rx += run; if (!g.vis) { g.adv += per; run += per } }
                lineW[li] = w
            }
        }
        val lineOff = FloatArray(lines.size) { li -> when (align) { 0, 3 -> -w / 2; 2 -> w / 2 - lineW[li]; else -> -lineW[li] / 2 } }
        val totalH = lines.size * lhPx
        val baseY = FloatArray(lines.size) { li -> -totalH / 2 + li * lhPx + lhPx / 2 - (fm.ascent + fm.descent) / 2 }
        return RLayout(lines, glyphs.toTypedArray(), lineW, lineOff, baseY, w, totalH, max(word + 1, 1), vis, lhPx)
    }

    /** Kursor di akhir baris terakhir (mengikuti rata teks dan jalur lengkung). */
    fun caret(tx: TextSpec, st: TextStyleNow, size: Float, face: Typeface): FloatArray? {
        val lo = layoutFor(tx, st, size, face); val li = lo.lines.lastIndex
        if (li < 0) return null
        val nodes = st.path
        if (nodes != null && nodes.size >= 2) {
            penPath(nodes, false, TEXT_PATH_REF, tmpP)
            val pm = PathMeasure(tmpP, false); val len = pm.length
            if (len < 1f) return null
            val lw = lo.lineW[li]
            val end = when (st.align) { 0 -> lw; 2, 3 -> len; else -> (len + lw) / 2f }
            val sc = end.coerceIn(0f, len)
            pm.getPosTan(sc, pos, tan)
            val px = pos[0] + tan[0] * (end - sc); val py = pos[1] + tan[1] * (end - sc)
            val down = li * lo.lhPx - size * .3f
            return floatArrayOf(px - tan[1] * down, py + tan[0] * down, size * .48f, Math.toDegrees(atan2(tan[1].toDouble(), tan[0].toDouble())).toFloat())
        }
        return floatArrayOf(lo.lineOff[li] + lo.lineW[li], -lo.h / 2 + li * lo.lhPx + lo.lhPx / 2, size * .48f, 0f)
    }

    /* ---------------- kotak & batas ---------------- */

    private fun pathBounds(nodes: List<PenNode>, out: RectF) { penPath(nodes, false, TEXT_PATH_REF, tmpP); tmpP.computeBounds(out, true) }

    /** Kotak teks (lebar, tinggi) di ruang lokal layer; dipakai hit-test, kotak seleksi, dan latar pill. */
    fun textBox(tx: TextSpec, st: TextStyleNow, size: Float, face: Typeface): Pair<Float, Float> {
        val lo = layoutFor(tx, st, size, face)
        val pw = if (tx.bg) size * .9f else 0f; val ph = if (tx.bg) size * .3f else 0f
        val pn = st.path
        if (pn != null && pn.size >= 2) {
            pathBounds(pn, rect)
            val w = 2f * max(abs(rect.left), abs(rect.right)) + size
            val h = 2f * max(abs(rect.top), abs(rect.bottom)) + size * (1f + lo.lines.size * st.lh)
            return (w + pw) to (h + ph)
        }
        return (lo.w + pw) to (lo.h + ph)
    }

    /** Batas gambar (termasuk outline, shadow, ruang animasi) di ruang lokal layer, untuk ukuran raster GL. */
    fun textBounds(tx: TextSpec, st: TextStyleNow, size: Float, face: Typeface, rs: Double, out: RectF) {
        val (bw, bh) = textBox(tx, st, size, face)
        var pad = max(size * .25f, (2.0 / rs).toFloat())
        st.stroke?.let { pad += it.w * (if (it.join == 0) it.miter else 1f) }
        st.shadow?.let { pad += it.blur * 2f + max(abs(it.dx), abs(it.dy)) }
        st.anim?.let { pad += size * max(1.2f, it.dist.toFloat() * 2f + .6f) }
        if (st.path != null) pad += size
        out.set(-bw / 2 - pad, -bh / 2 - pad, bw / 2 + pad, bh / 2 + pad)
    }

    /* ---------------- gambar teks ---------------- */

    private class Ctx(val st: TextStyleNow, val fill: FillNow, val fillSh: Shader?, val strokeSh: Shader?)

    private fun shadowOn(p: Paint, d: ShadowNow?, a: Float) {
        if (d == null) { p.clearShadowLayer(); return }
        p.setShadowLayer(max(d.blur, .01f), d.dx, d.dy, withAlpha(d.color, Color.alpha(d.color) / 255f * d.op * a))
    }

    private fun drawRun(cv: Canvas, s: String, x: Float, y: Float, alpha: Float, c: Ctx) {
        val sk = c.st.stroke; val sd = c.st.shadow; var shadowUsed = false
        // shadow selalu menempel pada lapis yang digambar pertama (paling bawah)
        fun outline() {
            if (sk == null) return
            // lebar garis 2w: di bawah fill, yang terlihat di luar huruf = w
            configStroke(sp, sk, sk.w * 2f)
            paintFill(sp, sk.fill, c.strokeSh, alpha * sk.op)
            if (shadowUsed) sp.clearShadowLayer() else shadowOn(sp, sd, alpha)
            shadowUsed = true
            cv.drawText(s, x, y, sp)
        }
        fun body() {
            fp.style = Paint.Style.FILL; fp.pathEffect = null
            paintFill(fp, c.fill, c.fillSh, alpha)
            if (shadowUsed) fp.clearShadowLayer() else shadowOn(fp, sd, alpha)
            shadowUsed = true
            cv.drawText(s, x, y, fp)
        }
        if (c.st.over) { body(); outline() } else { outline(); body() }
    }

    /** Gambar dengan matriks per-unit (animasi / jalur). Gradient dikompensasi supaya tetap menempel pada blok teks, bukan pada huruf. */
    private fun drawWith(cv: Canvas, m: Matrix?, s: String, x: Float, y: Float, alpha: Float, c: Ctx) {
        if (m == null) { drawRun(cv, s, x, y, alpha, c); return }
        cv.save(); cv.concat(m)
        if ((c.fillSh != null || c.strokeSh != null) && m.invert(inv)) { c.fillSh?.setLocalMatrix(inv); c.strokeSh?.setLocalMatrix(inv) }
        drawRun(cv, s, x, y, alpha, c)
        c.fillSh?.setLocalMatrix(null); c.strokeSh?.setLocalMatrix(null)
        cv.restore()
    }

    fun drawText(cv: Canvas, tx: TextSpec, st: TextStyleNow, size: Float, face: Typeface, bw: Float, bh: Float) {
        val lo = layoutFor(tx, st, size, face)
        setupText(fp, size, face, st.ls); setupText(sp, size, face, st.ls)
        val pn = st.path?.takeIf { it.size >= 2 }
        if (tx.bg) {
            fp.style = Paint.Style.FILL; fp.shader = null; fp.clearShadowLayer(); fp.pathEffect = null; fp.color = 0xFF111111.toInt()
            rect.set(-bw / 2, -bh / 2, bw / 2, bh / 2); cv.drawRoundRect(rect, size * .4f, size * .4f, fp)
        }
        // kotak acuan gradient: blok teks (atau kotak jalur untuk teks di jalur)
        if (pn != null) { pathBounds(pn, blk) } else blk.set(-lo.w / 2, -lo.h / 2, lo.w / 2, lo.h / 2)
        val fillN = st.fill ?: FillNow(0, intArrayOf(tx.color), floatArrayOf(0f), 0f, .5f, .5f, .7f, 1f)
        val c = Ctx(st, fillN, fillShader(fillN, blk), st.stroke?.let { fillShader(it.fill, blk) })
        val an = st.anim
        if (pn != null) { drawOnPath(cv, lo, st, size, c, pn, an); return }
        if (an == null && st.align != 3) {
            for (li in lo.lines.indices) { val s = lo.lines[li]; if (s.isNotEmpty() && s.isNotBlank()) drawRun(cv, s, lo.lineOff[li], lo.baseY[li], 1f, c) }
            return
        }
        // per glyph (justify, atau animasi)
        val states = unitStates(an, lo, st, size)
        val unitOf = unitIndex(an, lo)
        val cxs = FloatArray(states?.size ?: 0); val cys = FloatArray(states?.size ?: 0); val lo0 = FloatArray(states?.size ?: 0) { Float.MAX_VALUE }; val hi0 = FloatArray(states?.size ?: 0) { -Float.MAX_VALUE }
        if (states != null) {
            for ((i, g) in lo.g.withIndex()) {
                if (!g.vis) continue
                val u = unitOf[i]; val x = g.rx + lo.lineOff[g.line]
                lo0[u] = min(lo0[u], x); hi0[u] = max(hi0[u], x + g.adv); cys[u] = lo.baseY[g.line] - size * .3f
            }
            for (u in cxs.indices) cxs[u] = (lo0[u] + hi0[u]) / 2f
        }
        for ((i, g) in lo.g.withIndex()) {
            if (!g.vis) continue
            val x = g.rx + lo.lineOff[g.line]; val y = lo.baseY[g.line]
            if (states == null) { drawRun(cv, g.s, x, y, 1f, c); continue }
            val u = unitOf[i]; val ua = states[u]
            if (!ua.show) continue
            if (ua.identity) { drawRun(cv, g.s, x, y, 1f, c); continue }
            mtx.reset(); mtx.postTranslate(-cxs[u], -cys[u]); mtx.postScale(ua.scale * ua.sx, ua.scale * ua.sy)
            if (ua.rot != 0f) mtx.postRotate(ua.rot)
            mtx.postTranslate(cxs[u] + ua.dx, cys[u] + ua.dy)
            unitPaint(ua)
            drawWith(cv, mtx, g.s, x, y, ua.alpha, c)
            unitPaint(null)
        }
    }

    /** blur / warna pengganti milik satu unit animasi; null = bersihkan. */
    private fun unitPaint(u: UnitAnim?) {
        val mf = if (u != null && u.blur >= .3f) android.graphics.BlurMaskFilter(u.blur, android.graphics.BlurMaskFilter.Blur.NORMAL) else null
        val cf = if (u != null && u.tint != 0) android.graphics.PorterDuffColorFilter(u.tint, android.graphics.PorterDuff.Mode.SRC_IN) else null
        fp.maskFilter = mf; sp.maskFilter = mf; fp.colorFilter = cf; sp.colorFilter = cf
    }

    private fun unitIndex(an: TextAnim?, lo: RLayout): IntArray {
        val out = IntArray(lo.g.size); var k = 0
        for ((i, g) in lo.g.withIndex()) {
            out[i] = when (an?.unit) { "word" -> g.word; "line" -> g.line; else -> if (g.vis) k++ else max(k - 1, 0) }
        }
        return out
    }

    private fun unitCount(an: TextAnim, lo: RLayout): Int = when (an.unit) { "word" -> lo.words; "line" -> lo.lines.size; else -> max(lo.vis, 1) }

    private fun unitStates(an: TextAnim?, lo: RLayout, st: TextStyleNow, size: Float): Array<UnitAnim>? {
        if (an == null) return null
        val n = unitCount(an, lo); val ranks = orderRanks(an.order, n)
        return Array(n) { unitAnim(an, ranks[it], n, st.tl, st.dur, size) }
    }

    private fun drawOnPath(cv: Canvas, lo: RLayout, st: TextStyleNow, size: Float, c: Ctx, nodes: List<PenNode>, an: TextAnim?) {
        penPath(nodes, false, TEXT_PATH_REF, tmpP)
        val pm = PathMeasure(tmpP, false); val len = pm.length
        if (len < 1f) return
        val states = unitStates(an, lo, st, size); val unitOf = unitIndex(an, lo)
        val cy0 = -size * .3f
        for ((i, g) in lo.g.withIndex()) {
            if (!g.vis) continue
            val ua = states?.get(unitOf[i])
            if (ua != null && !ua.show) continue
            val lw = lo.lineW[g.line]
            val s0 = when (st.align) { 0, 3 -> 0f; 2 -> len - lw; else -> (len - lw) / 2f }
            val stretch = if (st.align == 3 && lw > 1f) len / lw else 1f
            val s = s0 + (g.rx + g.adv / 2f) * stretch
            val sc = s.coerceIn(0f, len)
            pm.getPosTan(sc, pos, tan)
            val px = pos[0] + tan[0] * (s - sc); val py = pos[1] + tan[1] * (s - sc)
            val ang = Math.toDegrees(atan2(tan[1].toDouble(), tan[0].toDouble())).toFloat()
            mtx.reset()
            if (ua != null) {
                mtx.postTranslate(0f, -cy0); mtx.postScale(ua.scale * ua.sx, ua.scale * ua.sy)
                if (ua.rot != 0f) mtx.postRotate(ua.rot)
                mtx.postTranslate(ua.dx, cy0 + ua.dy)
            }
            mtx.postRotate(ang); mtx.postTranslate(px, py)
            unitPaint(ua)
            drawWith(cv, mtx, g.s, -g.adv / 2f, g.line * lo.lhPx, ua?.alpha ?: 1f, c)
            unitPaint(null)
        }
    }

    /* ---------------- shape ---------------- */

    private fun cornerPath(preset: Path?, st: ShapeStyleNow): Path? {
        val n = st.nodes
        if (n != null) { penPath(n, st.closed, 100.0, shapeP); return shapeP }
        return preset
    }

    /** Batas gambar shape (px lokal layer) termasuk setengah lebar stroke terlebar. */
    fun shapeBounds(l: Layer, st: ShapeStyleNow, preset: Path?, rs: Double, out: RectF) {
        val sh = l.c.sh ?: return
        val sx = (l.ss / 100).toFloat(); val sy = (l.ss * sh.asp / 100).toFloat()
        val path = cornerPath(preset, st)
        if (path == null) { out.set(0f, 0f, 0f, 0f); return }
        path.computeBounds(rect, true)
        var hw = 0f; for (s in st.strokes) hw = max(hw, s.w / 2f * (if (s.join == 0) s.miter else 1f))
        val px = (2.0 / rs).toFloat()
        val x0 = (rect.left - hw) * sx; val x1 = (rect.right + hw) * sx; val y0 = (rect.top - hw) * sy; val y1 = (rect.bottom + hw) * sy
        out.set(min(x0, x1) - px, min(y0, y1) - px, max(x0, x1) + px, max(y0, y1) + px)
    }

    fun drawShape(cv: Canvas, l: Layer, st: ShapeStyleNow, preset: Path?) {
        val sh = l.c.sh ?: return
        val path = cornerPath(preset, st) ?: return
        path.computeBounds(blk, true)
        cv.save(); cv.scale((l.ss / 100).toFloat(), (l.ss * sh.asp / 100).toFloat())
        for (p in st.seq) {
            if (p is FillNow) {
                fp.style = Paint.Style.FILL; fp.pathEffect = null; fp.clearShadowLayer()
                paintFill(fp, p, fillShader(p, blk), 1f)
                cv.drawPath(path, fp)
            } else if (p is StrokeNow) {
                configStroke(sp, p, p.w); sp.clearShadowLayer()
                paintFill(sp, p.fill, fillShader(p.fill, blk), p.op)
                cv.drawPath(path, sp)
            }
        }
        fp.shader = null; sp.shader = null; sp.pathEffect = null
        cv.restore()
    }
}
