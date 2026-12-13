package id.dinduy.splice

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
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

private fun cfgOf(key: String): MCfg = when (key) {
    "tl" -> MCfg(0f, .30f, .72f, 0f, .26f)
    "dock" -> MCfg(.02f, .30f, .74f, 0f, .30f)
    "rail" -> MCfg(.07f, .08f, .45f, 0f, .26f)
    "title" -> MCfg(.03f, .20f, .72f, 0f, .30f)
    "ico" -> MCfg(.05f, .20f, .72f, 0f, .30f)
    "tile" -> MCfg(0f, .18f, .66f, 0f, .34f)
    "seek" -> MCfg(.04f, .30f, .78f, 0f, .30f)
    "done" -> MCfg(.05f, .22f, .70f, 0f, .34f)
    "crow" -> MCfg(0f, .22f, .70f, 0f, .30f)
    // elemen bersama baris kurva -> header halaman template: dua salinan menempuh jalur yang sama, jadi tumpang tindih tak terlihat
    "cico", "clab", "ccur" -> MCfg(0f, 0f, .22f, .62f, .96f)
    else -> MCfg(0f, .35f, .80f, .05f, .45f)
}

private fun mlerp(a: Float, b: Float, t: Float) = a + (b - a) * t

class MorphChannel {
    private val a = HashMap<String, MorphPart>()
    private val b = HashMap<String, MorphPart>()
    var region: LayoutCoordinates? = null
    /** progres kanal: 0 = keadaan A, 1 = keadaan B (boleh sedikit melewati 1 karena pegas) */
    var p: () -> Float = { 0f }

    /** titik asal pertumbuhan (koordinat wilayah): tempat jari mengetuk yang membuka halaman baru. Halaman tujuan tumbuh dari sini, halaman asal tersedot / terdorong menjauhinya. */
    var origin: Offset? = null
    /** sentuhan terakhir di wilayah ini (belum tentu jadi origin) */
    var tap: Offset? = null

    /** ada komponen yang punya pasangan di kedua sisi? (halaman itu sudah punya morph elemen sendiri, jadi morph blok umum tidak ikut campur) */
    fun hasPairs(): Boolean = a.keys.any { b.containsKey(it) }

    /** rect sebuah layout dalam koordinat wilayah (null bila belum / tidak terpasang) */
    fun rectOfLc(l: LayoutCoordinates?): Rect? {
        val r = region ?: return null; if (l == null || !r.isAttached || !l.isAttached) return null
        val rc = r.localBoundingBoxOf(l, false)
        return if (rc.width > 1f && rc.height > 1f) rc else null
    }

    /** panjang diagonal wilayah (px), pengali jarak ternormalisasi */
    fun regionDiag(): Float {
        val r = region ?: return 0f; if (!r.isAttached) return 0f
        val w = r.size.width.toFloat(); val h = r.size.height.toFloat()
        return kotlin.math.sqrt(w * w + h * h)
    }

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
            // tanpa pasangan: sisi asal menyusut halus & memudar, sisi tujuan tumbuh dari sedikit lebih kecil sambil naik
            val qc = q.coerceIn(0f, 1.1f)
            if (isB) {
                val k = .93f + .07f * qc
                s.alpha = sstep(.35f, .85f, qc); s.scaleX = k; s.scaleY = k
                s.translationY = (1f - qc.coerceAtMost(1f)) * 14f * s.density
            } else {
                val k = 1f - .05f * qc.coerceAtMost(1f)
                s.alpha = 1f - sstep(0f, .5f, qc); s.scaleX = k; s.scaleY = k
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
        if (isB) {
            val k0 = min(ra.width / rb.width, ra.height / rb.height).coerceIn(.3f, 1.8f)
            val sc = mlerp(k0, 1f, q)
            s.translationX = cx - rb.center.x; s.translationY = cy - rb.center.y
            s.scaleX = sc * sx; s.scaleY = sc * sy
            s.alpha = sstep(cfg.inA, cfg.inB, q)
        } else {
            val k1 = min(rb.width / ra.width, rb.height / ra.height).coerceIn(.3f, 1.8f)
            val sc = mlerp(1f, k1, q)
            s.translationX = cx - ra.center.x; s.translationY = cy - ra.center.y
            s.scaleX = sc * sx; s.scaleY = sc * sy
            s.alpha = 1f - sstep(cfg.outA, cfg.outB, q)
        }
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

/** Isi sisi asal yang tidak punya pasangan: memudar CEPAT di tempat (lebih dulu dari isi baru, tidak pernah tumpang tindih). */
fun Modifier.morphOut(ch: MorphChannel?, from: Float = 0f, to: Float = .3f): Modifier =
    if (ch == null) this else graphicsLayer { alpha = 1f - sstep(from, to, ch.p()) }

/**
 * Komponen idle tanpa pasangan yang MENYINGKIR memberi ruang: bergeser ke arah ([dx], [dy]) (kelipatan 22dp) sambil mengecil sedikit dan memudar,
 * jadi sheet yang tumbuh terasa mendorongnya pergi, bukan sekadar menutupinya.
 */
fun Modifier.morphAside(ch: MorphChannel?, dx: Float, dy: Float): Modifier = if (ch == null) this else graphicsLayer {
    val q = sstep(0f, .5f, ch.p().coerceAtLeast(0f))
    alpha = 1f - q; translationX = dx * q * 22f * density; translationY = dy * q * 22f * density
    val k = 1f - .08f * q; scaleX = k; scaleY = k
}

/** Isi sisi tujuan tanpa pasangan: masuk setelah isi lama hilang; [i] menggeser jeda supaya bergiliran. */
fun Modifier.morphInAt(ch: MorphChannel?, i: Int = 0): Modifier = if (ch == null) this else graphicsLayer {
    val d = .30f + i.coerceAtMost(6) * .05f; val q = sstep(d, d + .38f, ch.p())
    alpha = q; translationY = (1f - q) * 14f * density; val k = .94f + .06f * q; scaleX = k; scaleY = k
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

/** Elemen yang sama persis di induk dan anak: salinan sisi asal tak terlihat, salinan tujuan diam di tempat. */
@Composable
fun Modifier.pageShared(): Modifier { val r = LocalPage.current; return if (r == null || r.isB) this else graphicsLayer { alpha = 0f } }

/** Isi yang berbeda antar halaman: sisi asal memudar cepat, sisi tujuan muncul setelah wadahnya mulai tumbuh. */
@Composable
fun Modifier.pageContent(): Modifier { val r = LocalPage.current ?: return this; return graphicsLayer { val p = r.ch.p(); alpha = if (r.isB) sstep(.36f, .84f, p) else 1f - sstep(0f, .26f, p) } }

/** Judul bertukar di tempat: lama naik tipis & memudar, baru turun tipis dari atas & muncul. */
@Composable
fun Modifier.pageTitle(): Modifier {
    val r = LocalPage.current ?: return this
    return graphicsLayer {
        val p = r.ch.p()
        if (r.isB) { val q = sstep(.2f, .8f, p); alpha = q; translationY = (1f - q) * 7f * density }
        else { val q = sstep(0f, .5f, p); alpha = 1f - q; translationY = -q * 7f * density }
    }
}

/** Elemen yang tidak punya pasangan (kartu yang tidak diketuk): menyingkir (mengecil) saat halaman pergi, tumbuh bergiliran saat halaman datang. */
@Composable
fun Modifier.pageUnpaired(key: String, i: Int = 0): Modifier {
    val r = LocalPage.current ?: return this
    return graphicsLayer {
        if (r.ch.paired(key)) return@graphicsLayer
        val p = r.ch.p()
        if (r.isB) { val q = sstep(.30f + .04f * i.coerceAtMost(6), .82f + .04f * i.coerceAtMost(6), p); alpha = q; val k = .9f + .1f * q; scaleX = k; scaleY = k }
        else { val q = sstep(0f, .45f, p); val k = 1f - .1f * q; scaleX = k; scaleY = k }
    }
}

/** Wadah bersama antar halaman: dipakai kartu tema (induk) dan rel alatnya (anak) dengan kunci yang sama, jadi yang satu berubah bentuk jadi yang lain. */
@Composable
fun PageFrame(key: String, modifier: Modifier, bg: () -> Color, radius: Dp, content: @Composable () -> Unit) {
    val r = LocalPage.current
    MorphFrame(r?.ch, key, r?.isB ?: true, modifier, bg = bg, radius = radius) { content() }
}

/** Rel alat di sheet anak: wadah tak terlihat saat diam, tapi saat morph ia adalah tujuan (atau asal) kartu tema berkunci [key]. */
@Composable
fun PageRailFrame(key: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0f)
    PageFrame(key, modifier, { c }, 22.dp) { Box(Modifier.pageContent()) { content() } }
}


/* =====================================================================================
 * Morph berbasis TITIK KETUK. Halaman baru tidak "muncul": ia TUMBUH dari tempat jari mengetuk, halaman lama
 * tersedot / terdorong menjauhi titik itu. Saat kembali, perannya dibalik (asal disimpan di PanelSpec.openOrigin),
 * jadi halaman anak menyusut lagi ke tempat ia dulu dibuka. Pegas kanal yang membuat gerak ini berbobot (membal tipis, lalu mengendap).
 * ===================================================================================== */

/** Catat titik sentuh (pass Initial, tidak mengonsumsi apa pun) supaya morph tahu dari mana halaman harus tumbuh. */
fun Modifier.tapCapture(key: Any?, onTap: (Offset) -> Unit): Modifier = pointerInput(key) {
    awaitEachGesture {
        val d = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        onTap(d.position)
    }
}

/** Satu blok halaman: tumbuh dari titik ketuk (masuk) atau menyusut ke titik itu (keluar). Tanpa titik asal: tumbuh dari tengah. */
private fun GraphicsLayerScope.blockMorph(ch: MorphChannel, lc: LayoutCoordinates?, p: Float, incoming: Boolean) {
    val rc = ch.rectOfLc(lc); val o = ch.origin
    if (rc != null && o != null) transformOrigin = TransformOrigin(
        ((o.x - rc.left) / rc.width).coerceIn(-.4f, 1.4f), ((o.y - rc.top) / rc.height).coerceIn(-.4f, 1.4f))
    if (incoming) {
        val k = .8f + .2f * p.coerceIn(0f, 1.15f)   // melewati 1 sedikit saat pegas membal
        scaleX = k; scaleY = k
        alpha = sstep(.08f, .56f, p)
    } else {
        val q = sstep(0f, .72f, p.coerceIn(0f, 1f)); val k = 1f - .16f * q
        scaleX = k; scaleY = k
        alpha = 1f - sstep(.05f, .52f, p)
    }
}

/** Isi halaman sheet (induk <-> anak <-> cucu). Halaman yang sudah punya pasangan elemen sendiri (kartu tema) dibiarkan. */
@Composable
fun Modifier.pageBlock(): Modifier {
    val r = LocalPage.current ?: return this
    val hold = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return this.onGloballyPositioned { hold[0] = it }.graphicsLayer {
        if (!r.ch.hasPairs()) blockMorph(r.ch, hold[0], r.ch.p(), r.isB)
    }
}

/** Halaman utama saat sub-halaman (kanal sub) membuka: menyusut ke titik ketuk, bukan sekadar memudar. */
@Composable
fun Modifier.subMainOut(ch: MorphChannel?): Modifier {
    if (ch == null) return this
    val hold = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return this.onGloballyPositioned { hold[0] = it }.graphicsLayer {
        val p = ch.p()
        if (ch.hasPairs()) alpha = 1f - sstep(0f, .3f, p) else blockMorph(ch, hold[0], p, false)
    }
}

/** Sub-halaman: tumbuh dari titik ketuk. Bila ia punya pasangan elemen sendiri, pasangan itulah yang bergerak. */
@Composable
fun Modifier.subPageIn(ch: MorphChannel?): Modifier {
    if (ch == null) return this
    val hold = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return this.onGloballyPositioned { hold[0] = it }.graphicsLayer {
        if (!ch.hasPairs()) blockMorph(ch, hold[0], ch.p(), true)
    }
}

/**
 * Elemen halaman asal (kanal sub) yang tidak punya pasangan: didorong menjauhi titik asal seperti riak (yang dekat berangkat lebih dulu)
 * sambil mengecil dan memudar. [suck] true = elemen milik wadah yang sedang berubah (mis. isi kartu terpilih): tersedot MASUK ke titik asal.
 */
@Composable
fun Modifier.subRadiate(ch: MorphChannel?, i: Int = 0, suck: Boolean = false): Modifier {
    if (ch == null) return this
    val hold = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return this.onGloballyPositioned { hold[0] = it }.graphicsLayer {
        val p = ch.p().coerceIn(0f, 1.2f)
        val rc = ch.rectOfLc(hold[0]); val o = ch.origin
        if (rc == null || o == null) { alpha = 1f - sstep(0f, .5f, p); return@graphicsLayer }
        val vx = rc.center.x - o.x; val vy = rc.center.y - o.y
        val norm = (kotlin.math.sqrt(vx * vx + vy * vy) / ch.regionDiag().coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (suck) {
            val q = sstep(0f, .55f, p)
            translationX = -vx * .55f * q; translationY = -vy * .55f * q
            val k = 1f - .45f * q; scaleX = k; scaleY = k
            alpha = 1f - sstep(0f, .5f, p)
        } else {
            val d = (1f - norm) * .1f + i.coerceAtMost(8) * .012f
            val q = sstep(d, d + .62f, p)
            translationX = vx * .24f * q; translationY = vy * .24f * q
            val k = 1f - .16f * q; scaleX = k; scaleY = k
            alpha = 1f - sstep(d + .06f, d + .56f, p)
        }
    }
}

/** Kanal sub untuk halaman bertipe `page` (kurva dari timeline): template <-> editor kurva memakai kanal ini untuk morph elemen bersama. */
val LocalPageSub = staticCompositionLocalOf<MorphChannel?> { null }
