package id.dinduy.splice

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min

/* =====================================================================================
 * SheetMorph.kt — morph "elemen bersama" (shared element) antar-keadaan.
 *
 * Dua kanal memakai mesin yang sama:
 *  - kanal SHEET : kontrol idle (timeline + dock + baris play) <-> inspektur / panel objek
 *  - kanal SUB   : halaman inspektur <-> halaman Motion curve
 *
 * Tiap komponen punya PASANGAN (kunci yang sama) di sisi asal (A) dan sisi tujuan (B):
 *   undo <-> undo, tombol play <-> ikon klip, jam <-> nama klip, centang dock <-> centang header,
 *   timeline <-> key strip (wadah ikut tumbuh), capsule dock <-> rel properti (tiap tile tumbuh bergiliran).
 * Pasangan bergerak dari posisi asal ke posisi tujuannya (translasi + skala SERAGAM, tidak ada
 * peregangan), sisi asal memudar, sisi tujuan muncul. Wadah (kartu) digambar terpisah di belakang dan
 * benar-benar berubah bentuk (rect, radius, warna) dari wadah asal ke wadah tujuan.
 * Semua rect dibaca di koordinat wilayah (region) tiap frame, jadi tetap benar saat tinggi sheet berubah.
 * ===================================================================================== */

val LocalSheetMorph = staticCompositionLocalOf<MorphChannel?> { null }
val LocalSubMorph = staticCompositionLocalOf<MorphChannel?> { null }

class MorphPart {
    var lc: LayoutCoordinates? = null
    var bg: (() -> Color)? = null
    var radius: Dp = 0.dp
    var hasBg = false
    var bleed: Dp = 0.dp   // tambahan tinggi di bawah wadah (menyembunyikan sudut bawah sheet di luar layar)
}

private class MCfg(val delay: Float, val inA: Float, val inB: Float, val outA: Float, val outB: Float)

/**
 * Jendela crossfade pasangan: sisi asal dan tujuan memakai jendela YANG SAMA (alpha A = 1 - alpha B), jadi di tengah perjalanan jumlah
 * keterlihatannya selalu utuh (tidak ada lubang transparan / elemen \"berkedip\"). Jendela rapat supaya terasa snappy.
 */
private fun cfgOf(key: String): MCfg = when (key) {
    "tl" -> MCfg(0f, .02f, .36f, .02f, .36f)
    "dock" -> MCfg(.01f, .02f, .38f, .02f, .38f)
    "rail" -> MCfg(.05f, .06f, .42f, .06f, .42f)
    "title" -> MCfg(.02f, .02f, .40f, .02f, .40f)
    "ico" -> MCfg(.03f, .02f, .40f, .02f, .40f)
    "tile" -> MCfg(0f, .02f, .34f, .02f, .34f)
    "seek" -> MCfg(.02f, .02f, .36f, .02f, .36f)
    "done" -> MCfg(.03f, .02f, .38f, .02f, .38f)
    "crow" -> MCfg(0f, .02f, .30f, .02f, .30f)
    else -> if (key.startsWith("w")) MCfg(0f, 0f, .30f, 0f, .30f) else MCfg(0f, .04f, .44f, .04f, .44f)   // "wi*" / "wt*" = ikon & judul kartu wizard yang terbang ke sheet anak
}

/** Pasangan yang wujudnya SAMA di kedua sisi (kartu yang sama pindah tempat): tidak ada crossfade, satu salinan dibawa utuh dari asal ke tujuan. */
private fun carries(key: String) = key == "crow"

private fun mlerp(a: Float, b: Float, t: Float) = a + (b - a) * t

class MorphChannel {
    private val a = HashMap<String, MorphPart>()
    private val b = HashMap<String, MorphPart>()
    var region: LayoutCoordinates? = null
    /** progres kanal: 0 = keadaan A, 1 = keadaan B (boleh sedikit melewati 1 karena pegas) */
    var p: () -> Float = { 0f }

    /** ada pasangan hidup di kanal ini? (halaman asal memudar lebih lambat supaya elemen yang terbang tetap terlihat) */
    fun anyPaired(): Boolean { for (k in a.keys) if (b.containsKey(k)) return true; return false }

    /** kunci ini punya pasangan di kedua sisi (A dan B)? */
    fun paired(key: String): Boolean = a[key] != null && b[key] != null

    fun part(key: String, isB: Boolean): MorphPart {
        val pt = MorphPart(); (if (isB) b else a)[key] = pt; return pt
    }

    fun drop(key: String, isB: Boolean, pt: MorphPart) {
        val m = if (isB) b else a
        if (m[key] === pt) m.remove(key)
    }

    private fun rectOf(pt: MorphPart?): Rect? {
        val r = region ?: return null; val l = pt?.lc ?: return null
        if (!r.isAttached || !l.isAttached) return null
        val rc = r.localBoundingBoxOf(l, false)
        return if (rc.width > 1f && rc.height > 1f) rc else null
    }

    /** progres per-kunci (tiap komponen punya jeda sendiri supaya bergiliran, bukan serentak) */
    fun pk(key: String): Float {
        val d = cfgOf(key).delay
        return ((p() - d) / (1f - d)).coerceAtLeast(0f)
    }

    /** 0..1: seberapa "tumbuh" sebuah komponen tujuan (dipakai untuk menumbuhkan anak-anaknya bergiliran) */
    fun grow(key: String): Float { val q = pk(key); return if (q >= 1f) 1f else q }

    fun apply(s: GraphicsLayerScope, key: String, isB: Boolean) {
        val q = pk(key); val cfg = cfgOf(key)
        val ra = rectOf(a[key]); val rb = rectOf(b[key])
        val ps = p()
        if (ps >= .9995f && ps <= 1.0005f) { s.alpha = if (isB) 1f else 0f; return }
        if (ra == null || rb == null) {
            // tanpa pasangan: TUMBUH keluar dari wadah bersama (sisi tujuan) / DISERAP ke dalamnya (sisi asal), bukan sekadar memudar
            val qc = q.coerceIn(0f, 1.12f); val qe = qc.coerceAtMost(1f)
            val own = if (isB) rb else ra
            val an = if (own != null) anchor() else null
            val px = if (an != null && own != null) (an.x - own.center.x) * .30f else 0f
            val py = if (an != null && own != null) (an.y - own.center.y) * .30f else 14f * s.density
            if (isB) {
                val k = .80f + .20f * qc
                s.alpha = sstep(.06f, .46f, qe); s.scaleX = k; s.scaleY = k
                s.translationX = px * (1f - qe); s.translationY = py * (1f - qe)
            } else {
                val k = 1f - .16f * qe
                s.alpha = 1f - sstep(0f, .36f, qe); s.scaleX = k; s.scaleY = k
                s.translationX = px * qe; s.translationY = py * qe
            }
            return
        }
        val cx = mlerp(ra.center.x, rb.center.x, q); val cy = mlerp(ra.center.y, rb.center.y, q)
        // regang & susut alami: di tengah perjalanan elemen memanjang searah geraknya (volume dijaga: sumbu lain menyempit), lalu kembali ke bentuk akhir
        val dx = rb.center.x - ra.center.x; val dy = rb.center.y - ra.center.y
        val travel = kotlin.math.sqrt(dx * dx + dy * dy)
        val amt = (travel / (260f * s.density)).coerceIn(0f, 1f) * .085f * kotlin.math.sin(Math.PI.toFloat() * q.coerceIn(0f, 1f))
        val vertical = kotlin.math.abs(dy) >= kotlin.math.abs(dx)
        val sx = if (vertical) 1f - amt * .55f else 1f + amt
        val sy = if (vertical) 1f + amt else 1f - amt * .55f
        val carry = carries(key)
        if (isB) {
            val k0 = min(ra.width / rb.width, ra.height / rb.height).coerceIn(.3f, 1.8f)
            val sc = mlerp(k0, 1f, q)
            s.translationX = cx - rb.center.x; s.translationY = cy - rb.center.y
            s.scaleX = sc * sx; s.scaleY = sc * sy
            s.alpha = if (carry) (if (q > .0005f) 1f else 0f) else sstep(cfg.inA, cfg.inB, q)
        } else {
            val k1 = min(rb.width / ra.width, rb.height / ra.height).coerceIn(.3f, 1.8f)
            val sc = mlerp(1f, k1, q)
            s.translationX = cx - ra.center.x; s.translationY = cy - ra.center.y
            s.scaleX = sc * sx; s.scaleY = sc * sy
            s.alpha = if (carry) (if (q > .0005f) 0f else 1f) else 1f - sstep(cfg.outA, cfg.outB, q)
        }
    }

    /** pusat wadah bersama terbesar yang sedang bermorph (kartu timeline / wadah sheet) di koordinat wilayah; titik asal tumbuh / serapnya elemen tanpa pasangan */
    private fun anchor(): Offset? {
        var best: Offset? = null; var area = 0f
        for ((k, pa) in a) {
            if (pa.bg == null) continue
            val rb = rectOf(b[k]) ?: continue
            if (rectOf(pa) == null) continue
            val ar = rb.width * rb.height
            if (ar > area) { area = ar; best = rb.center }
        }
        return best
    }

    /** wadah untuk kunci ini sedang digambar kanal (bukan komponen itu sendiri)? */
    fun containerLive(key: String): Boolean {
        val q = p(); if (q <= .0005f || q >= .9995f) return false
        val pa = a[key] ?: return false
        if (pa.bg == null) return false
        return rectOf(pa) != null && rectOf(b[key]) != null
    }

    /** alpha latar sisi tujuan: kecil selama wadah kanal dipakai, penuh begitu wadah menyerahkan tempatnya */
    fun bgInAlpha(key: String): Float = when {
        // progres masih nol (frame pertama saat buka / frame terakhir saat tutup): latar tujuan BELUM boleh tampil, kalau tidak berkedip
        p() <= .0005f -> 0f
        !containerLive(key) -> 1f
        else -> sstep(.78f, 1f, pk(key))
    }

    /** gambar semua wadah yang sedang bermorph; dipanggil dari drawBehind wilayah (di belakang kedua sisi) */
    fun drawContainers(scope: DrawScope) {
        if (p() <= .0005f) return
        for ((key, pa) in a) {
            if (!containerLive(key)) continue
            val ra = rectOf(pa) ?: continue; val pb = b[key]; val rb = rectOf(pb) ?: continue
            val q = pk(key); val t = q.coerceIn(0f, 1.12f)
            // tepi atas memimpin (lebih dulu sampai) dan tepi bawah menyusul: wadah terasa meregang lalu mengendap, bukan kotak yang diskalakan.
            // Saat menutup (progres turun) tepi atas turun lebih dulu dengan aturan yang sama.
            val lead = (.075f * kotlin.math.sin(Math.PI.toFloat() * t.coerceIn(0f, 1f)))
            val tl = t + lead; val tr = t - lead * .35f
            val l = mlerp(ra.left, rb.left, t); val tp = mlerp(ra.top, rb.top, tl)
            val r = mlerp(ra.right, rb.right, t)
            val bt = mlerp(ra.bottom, rb.bottom, tr) + with(scope) { mlerp(pa.bleed.toPx(), (pb?.bleed ?: pa.bleed).toPx(), t.coerceIn(0f, 1f)) }
            with(scope) {
                val rad = mlerp(pa.radius.toPx(), (pb?.radius ?: pa.radius).toPx(), t.coerceIn(0f, 1f))
                val ca = pa.bg!!.invoke()
                val cb = if (pb?.hasBg == true && pb.bg != null) pb.bg!!.invoke() else ca
                val col = lerp(ca, cb, sstep(0f, 1f, t))
                val al = if (pb?.hasBg == true) 1f else 1f - sstep(.45f, .92f, q)
                if (al > .004f && r - l > 1f && bt - tp > 1f)
                    drawRoundRect(col.copy(alpha = col.alpha * al), Offset(l, tp), Size(r - l, bt - tp), CornerRadius(rad.coerceAtLeast(0f)))
            }
        }
    }
}

/**
 * Bungkus satu komponen sebagai bagian morph. [isB] = sisi tujuan (sheet / halaman baru); false = sisi asal.
 * Bila [ch] null (di luar editor) isi digambar apa adanya.
 * [bg] / [radius] / [hasBg] dipakai bila komponen ini adalah WADAH (kartu) yang ikut berubah bentuk.
 */
@Composable
fun MorphPart(
    ch: MorphChannel?, key: String, isB: Boolean, modifier: Modifier = Modifier,
    bg: (() -> Color)? = null, hasBg: Boolean = false, radius: Dp = 0.dp, bleed: Dp = 0.dp, content: @Composable () -> Unit,
) {
    if (ch == null) { Box(modifier, propagateMinConstraints = true) { content() }; return }
    val part = remember(ch, key, isB) { ch.part(key, isB) }
    DisposableEffect(ch, key, isB) { onDispose { ch.drop(key, isB, part) } }
    part.bg = bg; part.hasBg = hasBg; part.radius = radius; part.bleed = bleed
    Box(modifier.onGloballyPositioned { part.lc = it }, propagateMinConstraints = true) {
        Box(Modifier.graphicsLayer { ch.apply(this, key, isB) }, propagateMinConstraints = true) { content() }
    }
}

class MorphRole(val ch: MorphChannel?, val key: String, val isB: Boolean)

/** Latar kartu yang tahu kapan ia harus mengalah pada wadah kanal (selama morph) dan kapan menggambar sendiri. */
fun Modifier.morphBg(color: () -> Color, radius: Dp, vararg roles: MorphRole): Modifier = drawBehind {
    var al = 1f
    for (r in roles) {
        val ch = r.ch ?: continue
        if (r.isB) al *= ch.bgInAlpha(r.key) else if (ch.containerLive(r.key)) al = 0f
    }
    if (al > .004f) { val c = color(); drawRoundRect(c.copy(alpha = c.alpha * al), Offset.Zero, size, CornerRadius(radius.toPx())) }
}

/** Komponen idle yang tidak punya pasangan: cukup memudar saat sheet naik. */
fun Modifier.morphFade(ch: MorphChannel?): Modifier = if (ch == null) this else graphicsLayer { alpha = 1f - sstep(0f, .42f, ch.p()) }

/** Komponen halaman tujuan tanpa pasangan: muncul (memudar masuk) seiring progres kanal. */
fun Modifier.morphIn(ch: MorphChannel?): Modifier = if (ch == null) this else graphicsLayer { alpha = sstep(.4f, .9f, ch.p()) }

/**
 * WADAH bersama (kartu) tanpa memindahkan isinya: hanya mendaftarkan rect + warna + radius ke kanal, yang menggambar wadah
 * yang benar-benar berubah bentuk (posisi, ukuran, sudut, warna) dari wadah asal ke wadah tujuan. Isi di dalamnya diatur
 * pemanggil (isi lama memudar di tempat, isi baru masuk bergiliran). Kartu menggambar dirinya sendiri hanya bila kanal tidak sedang memakai wadah.
 */
@Composable
fun MorphFrame(
    ch: MorphChannel?, key: String, isB: Boolean, modifier: Modifier = Modifier,
    bg: () -> Color, radius: Dp, bleed: Dp = 0.dp, content: @Composable () -> Unit,
) {
    if (ch == null) { Box(modifier.drawBehind { val c = bg(); drawRoundRect(c, Offset.Zero, Size(size.width, size.height + bleed.toPx()), CornerRadius(radius.toPx())) }) { content() }; return }
    val part = remember(ch, key, isB) { ch.part(key, isB) }
    DisposableEffect(ch, key, isB) { onDispose { ch.drop(key, isB, part) } }
    part.bg = bg; part.hasBg = true; part.radius = radius; part.bleed = bleed
    Box(modifier.onGloballyPositioned { part.lc = it }.drawBehind {
        val live = ch.containerLive(key); val al = if (isB) ch.bgInAlpha(key) else if (live) 0f else 1f
        if (al > .004f) { val c = bg(); drawRoundRect(c.copy(alpha = c.alpha * al), Offset.Zero, Size(size.width, size.height + bleed.toPx()), CornerRadius(radius.toPx())) }
    }) { content() }
}

/** Isi sisi asal yang tidak punya pasangan: diserap (mengecil sedikit) sambil memudar CEPAT di tempat, lebih dulu dari isi baru, tidak pernah tumpang tindih. */
fun Modifier.morphOut(ch: MorphChannel?, from: Float = 0f, to: Float = .3f): Modifier =
    if (ch == null) this else graphicsLayer {
        val q = sstep(from, to, ch.p())
        alpha = 1f - q; val k = 1f - .04f * q; scaleX = k; scaleY = k
    }

/**
 * Komponen idle tanpa pasangan yang MENYINGKIR memberi ruang: bergeser ke arah ([dx], [dy]) (kelipatan 22dp) sambil mengecil sedikit dan memudar,
 * jadi sheet yang tumbuh terasa mendorongnya pergi, bukan sekadar menutupinya.
 */
fun Modifier.morphAside(ch: MorphChannel?, dx: Float, dy: Float): Modifier = if (ch == null) this else graphicsLayer {
    val q = sstep(0f, .42f, ch.p().coerceAtLeast(0f))
    alpha = 1f - q; translationX = dx * q * 22f * density; translationY = dy * q * 22f * density
    val k = 1f - .08f * q; scaleX = k; scaleY = k
}

/** Isi sisi tujuan tanpa pasangan: TUMBUH setelah isi lama menyingkir ([i] menggeser jeda supaya bergiliran). Ikut pegas kanal, jadi sedikit melewati ukuran akhir lalu mengendap. */
fun Modifier.morphInAt(ch: MorphChannel?, i: Int = 0): Modifier = if (ch == null) this else graphicsLayer {
    val d = .16f + i.coerceAtMost(6) * .045f
    val e = ((ch.p() - d) / (1f - d)).coerceIn(0f, 1.12f)
    alpha = sstep(0f, .55f, e.coerceAtMost(1f)); translationY = (1f - e.coerceAtMost(1f)) * 16f * density
    val k = .86f + .14f * e; scaleX = k; scaleY = k
}

/* =====================================================================================
 * Perpindahan HALAMAN (sheet induk <-> sheet anak) = morph, tanpa geser.
 *  - Elemen yang SAMA di kedua halaman (seekbar, tombol play) tidak bergerak sama sekali: salinan sisi asal disembunyikan, salinan tujuan sudah di tempatnya.
 *  - Judul bertukar di tempat (memudar bergantian dengan drift tipis).
 *  - Elemen yang BEDA bermorph: kartu tema yang diketuk membesar dan berubah bentuk jadi rel alatnya (wadah ikut berubah, warna melebur),
 *    kartu lain menyingkir. Kebalikannya saat kembali: rel menyusut kembali jadi kartunya.
 * ===================================================================================== */

class PageRole(val ch: MorphChannel, val isB: Boolean)
val LocalPage = staticCompositionLocalOf<PageRole?> { null }
/** Container transform: true bila halaman ini lebih dalam (anak) daripada pasangan transisinya. */
val LocalPageDeeper = compositionLocalOf { false }
/** Kedalaman terbesar dari pasangan transisi (2 = induk <-> anak, 3 = anak <-> cucu). */
val LocalPagePeak = compositionLocalOf { 0 }
/** true bila pasangan transisinya induk -> cucu yang membelah dari kartu (bukan geser). Dipakai sheet Effects. */
val LocalPageSplit = compositionLocalOf { false }
/** true = judul header diam di tempat saat pindah halaman (judul kedua halaman sama). */
val LocalTitleStill = compositionLocalOf { false }

/** Elemen yang sama persis di induk dan anak: salinan sisi asal tak terlihat, salinan tujuan diam di tempat. */
@Composable
fun Modifier.pageShared(): Modifier { val r = LocalPage.current; return if (r == null || r.isB) this else graphicsLayer { alpha = 0f } }

/**
 * Isi yang berbeda antar halaman. Sisi tujuan TUMBUH bersama wadahnya (membesar dari .92, naik tipis, sedikit melewati 1 mengikuti pegas);
 * sisi asal diserap (mengecil) sambil memudar lebih dulu. Jendela alpha keduanya tidak menyisakan celah kosong di tengah.
 */
@Composable
fun Modifier.pageContent(): Modifier { val r = LocalPage.current ?: return this; return graphicsLayer {
    val p = r.ch.p()
    if (r.isB) {
        val u = ((p - .08f) / .92f).coerceIn(0f, 1.12f)
        alpha = sstep(0f, .5f, u.coerceAtMost(1f)); val k = .92f + .08f * u; scaleX = k; scaleY = k
        translationY = (1f - u.coerceAtMost(1f)) * 10f * density
    } else {
        val u = (p / .42f).coerceIn(0f, 1f)
        alpha = 1f - sstep(0f, .8f, u); val k = 1f - .06f * u; scaleX = k; scaleY = k
    }
} }

/**
 * Badan halaman (rel, daftar, pemilih) untuk sheet yang tidak punya kartu bersama: seluruh badan TUMBUH dari bawah wadah saat halaman datang
 * dan diserap saat pergi. Dipakai semua sheet supaya perpindahan induk -> anak tidak pernah berupa isi yang tiba-tiba muncul.
 */
@Composable
fun Modifier.pageBody(): Modifier { val r = LocalPage.current ?: return this; return graphicsLayer {
    val p = r.ch.p()
    if (r.isB) {
        val u = ((p - .06f) / .94f).coerceIn(0f, 1.12f)
        alpha = sstep(0f, .5f, u.coerceAtMost(1f)); val k = .95f + .05f * u; scaleX = k; scaleY = k
        translationY = (1f - u.coerceAtMost(1f)) * 22f * density
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 1f)
    } else {
        val u = (p / .40f).coerceIn(0f, 1f)
        alpha = 1f - sstep(0f, .75f, u); val k = 1f - .05f * u; scaleX = k; scaleY = k
        translationY = -u * 8f * density
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 1f)
    }
} }

/** Baris ke-[i] dari badan halaman: tumbuh BERGILIRAN dari bawah saat halaman datang (pegas, sedikit melewati 1), diserap ke atas saat pergi. */
@Composable
fun Modifier.pageStagger(i: Int = 0): Modifier {
    val r = LocalPage.current ?: return this
    return graphicsLayer {
        val p = r.ch.p()
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 1f)
        if (r.isB) {
            val d = .04f + .09f * i.coerceAtMost(5); val u = ((p - d) / (1f - d)).coerceIn(0f, 1.12f)
            alpha = sstep(0f, .45f, u.coerceAtMost(1f)); translationY = (1f - u.coerceAtMost(1f)) * 24f * density
            val k = .9f + .1f * u; scaleX = k; scaleY = k
        } else {
            val q = sstep(0f, .38f, p); alpha = 1f - q; translationY = -q * 8f * density
            val k = 1f - .06f * q; scaleX = k; scaleY = k
        }
    }
}

/** Judul bertukar di tempat: lama naik & mengecil sambil memudar, baru naik dari bawah dan tumbuh (pegas), tanpa jeda kosong di antaranya. */
@Composable
fun Modifier.pageTitle(): Modifier {
    val r = LocalPage.current ?: return this
    if (LocalTitleStill.current) return pageShared()
    return graphicsLayer {
        val p = r.ch.p()
        if (r.isB) { val u = ((p - .04f) / .96f).coerceIn(0f, 1.1f); alpha = sstep(0f, .6f, u.coerceAtMost(1f)); translationY = (1f - u.coerceAtMost(1f)) * 10f * density; val k = .94f + .06f * u; scaleX = k; scaleY = k }
        else { val q = sstep(0f, .36f, p); alpha = 1f - q; translationY = -q * 9f * density; val k = 1f - .06f * q; scaleX = k; scaleY = k }
    }
}

/** Elemen yang tidak punya pasangan (kartu yang tidak diketuk): diserap (mengecil) saat halaman pergi, tumbuh bergiliran dengan pegas saat halaman datang. */
@Composable
fun Modifier.pageUnpaired(key: String, i: Int = 0): Modifier {
    val r = LocalPage.current ?: return this
    return graphicsLayer {
        if (r.ch.paired(key)) return@graphicsLayer
        val p = r.ch.p()
        if (r.isB) { val d = .10f + .035f * i.coerceAtMost(6); val u = ((p - d) / (1f - d)).coerceIn(0f, 1.12f); alpha = sstep(0f, .5f, u.coerceAtMost(1f)); val k = .86f + .14f * u; scaleX = k; scaleY = k }
        else { val q = sstep(0f, .38f, p); alpha = 1f - q; val k = 1f - .14f * q; scaleX = k; scaleY = k }
    }
}

/** Indeks tema wizard milik halaman ini (null bila bukan sheet anak dari kartu wizard): judul header sheet anak berpasangan dengan judul kartunya. */
val LocalWizTitle = staticCompositionLocalOf<Int?> { null }
/** Indeks tema untuk rel sheet anak: ikon alat pertama berpasangan dengan ikon kartunya. */
val LocalWizKey = staticCompositionLocalOf<String?> { null }

/**
 * Bagian yang TERBANG antar halaman (ikon & judul kartu wizard <-> ikon rel & judul header sheet anak). Hanya bergerak bila pasangannya ada di halaman
 * seberang; tanpa pasangan isinya diam di tempat dan induknya yang mengatur (memudar / diserap).
 */
@Composable
fun PagePart(key: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val r = LocalPage.current
    if (r == null) { Box(modifier, propagateMinConstraints = true) { content() }; return }
    val ch = r.ch; val isB = r.isB
    val part = remember(ch, key, isB) { ch.part(key, isB) }
    DisposableEffect(ch, key, isB) { onDispose { ch.drop(key, isB, part) } }
    Box(modifier.onGloballyPositioned { part.lc = it }, propagateMinConstraints = true) {
        Box(Modifier.graphicsLayer { if (ch.paired(key)) ch.apply(this, key, isB) }, propagateMinConstraints = true) { content() }
    }
}

/**
 * Latar kartu wizard TANPA morph bentuk: kartu yang diketuk melepas isinya (ikon & judul terbang) lalu latarnya surut (memudar sambil isinya pergi),
 * saat kembali latarnya muncul belakangan setelah isinya tiba. Tidak ada wadah yang berubah warna menjadi transparan, jadi tidak terbaca sebagai fade.
 */
@Composable
fun Modifier.pageCardBg(key: String, color: Color, radius: Dp): Modifier {
    val r = LocalPage.current
    return drawBehind {
        var al = 1f
        if (r != null && r.ch.paired(key)) { val p = r.ch.p(); al = if (r.isB) sstep(.45f, .95f, p) else 1f - sstep(0f, .38f, p) }
        if (al > .004f) drawRoundRect(color.copy(alpha = color.alpha * al), Offset.Zero, size, CornerRadius(radius.toPx()))
    }
}

/** Isi rel sheet anak: tumbuh CEPAT (ikon alat pertama sudah terbang dari kartunya, sisanya menyusul tanpa menunggu wadah). */
@Composable
fun Modifier.pageRailIn(): Modifier { val r = LocalPage.current ?: return this; return graphicsLayer {
    val p = r.ch.p()
    if (r.isB) { val u = ((p - .04f) / .96f).coerceIn(0f, 1.1f); alpha = sstep(0f, .3f, u.coerceAtMost(1f)); val k = .96f + .04f * u; scaleX = k; scaleY = k }
    else { val q = sstep(0f, .3f, p); alpha = 1f - q; val k = 1f - .04f * q; scaleX = k; scaleY = k }
} }

/** Wadah bersama antar halaman: dipakai kartu tema (induk) dan rel alatnya (anak) dengan kunci yang sama, jadi yang satu berubah bentuk jadi yang lain. */
@Composable
fun PageFrame(key: String, modifier: Modifier, bg: () -> Color, radius: Dp, content: @Composable () -> Unit) {
    val r = LocalPage.current
    MorphFrame(r?.ch, key, r?.isB ?: true, modifier, bg = bg, radius = radius) { content() }
}

/** Rel alat di sheet anak: wadah tak terlihat saat diam, tapi saat morph ia adalah tujuan (atau asal) kartu tema berkunci [key]. */
@Composable
fun PageRailFrame(key: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    // tidak ada wadah yang di-morph dari kartu (warnanya tidak nyambung dengan latar sheet): kartu melepas ikon & judulnya, rel tumbuh sendiri
    CompositionLocalProvider(LocalWizKey provides key.removePrefix("card")) { Box(modifier.pageRailIn()) { content() } }
}
