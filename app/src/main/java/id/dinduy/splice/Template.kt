package id.dinduy.splice

import kotlin.math.*

/* =====================================================================================
 * Template.kt — perilaku Template System. Semua fungsi MURNI (tanpa Android).
 *
 * Transform media kini dua lapis:
 *   1. animatedTransform = [Clip.base] + [Clip.kf] (x, y, s, r, ar, skx, sky). Ini format yang sudah ada; editor,
 *      kurva, auto-keyframe, dan export tetap memakainya, jadi tidak diduplikasi ke field baru.
 *   2. baseOffset        = [Clip.baseOffset], pan / zoom user DI DALAM bingkai. Digabung saat render, tidak disimpan ke kf.
 * Macro slider ([Project.controls]) juga digabung saat render: nilai tersimpan tidak pernah dikalikan permanen
 * (kecuali diminta lewat [bakeControls]), jadi slider bisa dinaik-turunkan tanpa galat menumpuk.
 * ===================================================================================== */

const val OFFSET_MAX_ZOOM = 10.0

/** Lapisan animasi klip di waktu lokal tl (tanpa baseOffset). */
fun animatedTransformAt(c: Clip, tl: Double): Props = propsAt(c, tl)

private val CROP_SIDES = listOf("cl", "ct", "cr", "cb")   // urutan = [l, t, r, b] seperti cropAt
private val TRANSFORM_KEYS = listOf("x", "y", "s", "r", "ar", "skx", "sky")

/** Semua nilai yang pernah dipakai sebuah properti: nilai key, atau nilai dasar bila tidak di-keyframe. */
private fun allValues(c: Clip, k: String): List<Double> {
    val a = c.kf[k]
    return if (a.isNullOrEmpty()) listOf(baseOf(c, k)) else a.map { it.v }
}

private fun mapKeyValues(kf: Map<String, List<Kf>>, f: (String) -> ((Double) -> Double)?): Map<String, List<Kf>> =
    kf.mapValues { (k, list) -> val g = f(k); if (g == null) list else list.map { it.copy(v = g(it.v)) } }

/** Terapkan pemetaan affine ke semua mask (aktif, parkiran, dan keyframe-nya). Affine menjaga interpolasi antar-key. */
private fun remapMasks(c: Clip, f: Map<String, (Double) -> Double>): Clip {
    val fx = c.fx ?: return c
    fun at(k: String, v: Double) = f[k]?.invoke(v) ?: v
    fun spec(m: MaskSpec) = m.copy(x = at("mx", m.x), y = at("my", m.y), w = at("mw", m.w), h = at("mh", m.h), f = at("mf", m.f), kf = mapKeyValues(m.kf) { f[it] })
    return c.copy(fx = fx.copy(mk = spec(fx.mk), more = fx.more.map { spec(it) }), kf = mapKeyValues(c.kf) { f[it] })
}

/* ---------------- lapisan baseOffset ---------------- */

/**
 * baseOffset yang benar-benar dipakai: zoom 1..[OFFSET_MAX_ZOOM] dan geseran dijepit supaya bingkai selalu terisi isi media.
 * Batas dihitung dari bingkai TERBESAR sepanjang animasi crop, jadi posisi isi tidak meluncur saat crop dianimasikan.
 * null = tidak berpengaruh (klip identik dengan tanpa offset).
 */
fun clampedOffset(c: Clip): MediaOffset? {
    val o = c.baseOffset ?: return null
    if (c.type != "media" || c.m == null || c.isAudioOnly) return null
    val z = if (o.s.isFinite()) o.s.coerceIn(1.0, OFFSET_MAX_ZOOM) else 1.0
    val room = (z - 1) / 2
    val ins = DoubleArray(4) { i -> allValues(c, CROP_SIDES[i]).minOf { it }.coerceIn(0.0, 1.0) }
    val x = (if (o.x.isFinite()) o.x else 0.0).coerceIn(-(ins[2] + room), ins[0] + room)
    val y = (if (o.y.isFinite()) o.y else 0.0).coerceIn(-(ins[3] + room), ins[1] + room)
    if (z - 1 < 1e-9 && abs(x) < 1e-9 && abs(y) < 1e-9) return null
    return MediaOffset(x, y, z)
}

/** Hasil penggabungan baseOffset ke pose animasi. [dx]/[dy] = koreksi untuk transisi yang memutar / menskala. */
class OffsetPose(val q: Props, val cp: DoubleArray, val fxClip: Clip, val dx: Double, val dy: Double)

/**
 * Isi media dibesarkan / digeser, bingkai yang terlihat (crop + mask) tetap di tempatnya pada semua waktu animasi:
 * kotak media dibesarkan z kali dan dipindah, lalu crop dan mask dihitung ulang terhadap kotak baru.
 * Offset berada di ruang lokal layer, jadi ikut berputar / berskala / skew bersama keyframe.
 * Catatan: mesh warp menempel pada isi (ikut bergeser).
 */
fun offsetPose(c: Clip, q: Props, cp: DoubleArray?, W: Float, H: Float, dr: Double, sm: Double): OffsetPose? {
    val o = clampedOffset(c) ?: return null
    val m = c.m ?: return null
    val (bw, bh) = mediaBox(m, W, H)
    val (wx, wy) = linApply(linOf(q), o.x * bw.toDouble(), o.y * bh.toDouble())
    var ex = 0.0; var ey = 0.0
    if (dr != 0.0 || sm != 1.0) {
        val k = sm.coerceAtLeast(1e-4)
        val (tx, ty) = linApply(linOf(k, k, 0.0, 0.0, dr), wx, wy)
        ex = tx - wx; ey = ty - wy
    }
    val l = cp?.get(0) ?: 0.0; val t = cp?.get(1) ?: 0.0; val r = cp?.get(2) ?: 0.0; val b = cp?.get(3) ?: 0.0
    val crop = doubleArrayOf(
        ((l - .5 - o.x) / o.s + .5).coerceAtLeast(0.0), ((t - .5 - o.y) / o.s + .5).coerceAtLeast(0.0),
        ((r - .5 + o.x) / o.s + .5).coerceAtLeast(0.0), ((b - .5 + o.y) / o.s + .5).coerceAtLeast(0.0),
        cp?.get(4) ?: 0.0,
    )
    val fxClip = remapMasks(c, mapOf<String, (Double) -> Double>(
        "mx" to { v: Double -> (v - o.x) / o.s }, "my" to { v: Double -> (v - o.y) / o.s },
        "mw" to { v: Double -> v / o.s }, "mh" to { v: Double -> v / o.s }, "mf" to { v: Double -> v / o.s },
    ))
    return OffsetPose(q.copy(x = q.x + wx, y = q.y + wy, s = q.s * o.s), crop, fxClip, ex, ey)
}

/* ---------------- macro slider ---------------- */

/** Pengali efektif (nilai dijepit ke min..max). */
fun MacroControl.multiplier(): Double {
    val v = if (value.isFinite()) value else 1.0
    return v.coerceIn(minOf(this.min, this.max), maxOf(this.min, this.max))
}

private fun MacroTarget.matches(c: Clip): Boolean {
    if (clipIds.isEmpty() && slotIds.isEmpty()) return true
    return c.id in clipIds || (c.slotId != null && c.slotId in slotIds) || (c.textSlotId != null && c.textSlotId in slotIds)
}

/** Posisi x titik kurva ("mx0", "rx3", ...) tidak ikut dikalikan: mengubahnya bisa membuat urutan titik bersilangan. */
private fun isCurvePosition(type: String, param: String) = type == EFX_CURVE && param.length >= 3 && param[1] == 'x'

private fun expandProps(c: Clip, names: List<String>): Set<String> {
    val out = LinkedHashSet<String>()
    for (n in names) when {
        n == "move" -> { out.add("x"); out.add("y") }
        n == "transform" -> out.addAll(TRANSFORM_KEYS)
        n == "warp" -> { val count = min(c.fx?.wp?.p?.size ?: 0, WKEYS.size); for (i in 0 until count) out.add(WKEYS[i]) }
        n == "efx" || n.startsWith("efx:") -> {
            val type = n.substringAfter(':', "")
            for (e in c.efx) if (type.isEmpty() || e.type == type)
                // efek katalog (fmt terisi): hanya kekuatannya yang diskalakan, bukan kecepatan / pilihan / benih
                for (p in efxDef(e.type)?.params.orEmpty()) if (!isCurvePosition(e.type, p.k) && (p.fmt.isEmpty() || p.k == "amt" || p.k == "shutter")) out.add(efxKey(e.id, p.k))
        }
        else -> out.add(n)
    }
    return out
}

private fun neutralOf(c: Clip, k: String): Double = when {
    isEfxKey(k) -> efxParam(c, k)?.def ?: 0.0
    k == "s" || k == "ar" || k == "o" -> 1.0
    else -> 0.0
}

private fun limitProp(c: Clip, k: String, v: Double): Double {
    if (isEfxKey(k)) { val p = efxParam(c, k) ?: return v; return v.coerceIn(p.min, p.max) }
    return when (k) {
        "o", "cl", "ct", "cr", "cb", "cq" -> v.coerceIn(0.0, 1.0)
        "s", "ar", "mw", "mh", "mf" -> v.coerceAtLeast(0.0)
        else -> v
    }
}

/**
 * Kalikan satu properti. Berkeyframe: amplitudo tiap key terhadap pivot. Tanpa keyframe: hanya efek dan warp
 * (intensitas); transform statis adalah tata letak template dan tidak diubah.
 */
private fun scaleProp(c: Clip, k: String, tg: MacroTarget, m: Double): Clip {
    val keys = c.kf[k]?.takeIf { it.isNotEmpty() }
    val intensity = isEfxKey(k) || isWarpKey(k)
    if (keys == null) {
        if (!intensity) return c
        if (isEfxKey(k) && efxOf(c, k) == null) return c
        if (isWarpKey(k) && c.fx?.wp?.p.isNullOrEmpty()) return c
    }
    val neutral = neutralOf(c, k)
    val pivot = when (tg.pivot) {
        "neutral" -> neutral
        "value" -> tg.at
        "first" -> keys?.first()?.v ?: neutral
        "rest" -> keys?.last()?.v ?: neutral
        else -> if (intensity || keys == null) neutral else keys.last().v
    }
    fun f(v: Double) = limitProp(c, k, pivot + (v - pivot) * m)
    return if (keys != null) c.copy(kf = c.kf + (k to keys.map { it.copy(v = f(it.v)) })) else setBase(c, k, f(baseOf(c, k)))
}

/** Proyek dengan semua macro slider diterapkan (salinan; [p] tidak berubah). Slider di 1 = objek [p] itu sendiri. */
fun applyControls(p: Project): Project {
    val active = p.controls.orEmpty().filter { abs(it.multiplier() - 1.0) > 1e-9 && it.targets.isNotEmpty() }
    if (active.isEmpty()) return p
    return p.mapAllClips { c ->
        var out = c
        for (ctl in active) {
            val m = ctl.multiplier()
            for (tg in ctl.targets) if (tg.matches(c)) {
                for (k in expandProps(out, tg.props)) if (k != "motion") out = scaleProp(out, k, tg, m)
                // "motion" = kekuatan preset gerak masuk / keluar / ulang (lihat MotionFx.kt)
                if ("motion" in tg.props) out = out.copy(mo = out.mo?.let { it.copy(amt = (it.amt * m).coerceIn(0.0, 3.0)) })
            }
        }
        out
    }
}

private class ResolvedProject(val src: Project, val out: Project)
@Volatile private var resolvedCache: ResolvedProject? = null

/** [applyControls] dengan cache per instance Project: renderFrame memanggilnya tiap frame. Aman lintas thread. */
fun resolveControls(p: Project): Project {
    if (p.controls.isNullOrEmpty()) return p
    resolvedCache?.let { if (it.src === p) return it.out }
    return applyControls(p).also { resolvedCache = ResolvedProject(p, it) }
}

fun Project.setControl(id: String, value: Double): Project =
    copy(controls = controls?.map { if (it.id == id) it.copy(value = value) else it })

/** Bakar macro slider ke keyframe (mis. sebelum mengedit manual di editor) lalu buang slidernya. */
fun Project.bakeControls(): Project = applyControls(this).copy(controls = null)

/* ---------------- menelusuri semua klip (termasuk isi group) ---------------- */

private fun mapRowsDeep(rows: List<Track>, depth: Int, f: (Clip) -> Clip): List<Track> = rows.map { t ->
    t.copy(clips = t.clips.map { c ->
        f(if (c.children.isEmpty() || depth >= MAX_DEPTH) c else c.copy(children = mapRowsDeep(c.children, depth + 1, f)))
    })
}

fun Project.mapAllClips(f: (Clip) -> Clip): Project = copy(tracks = mapRowsDeep(tracks, 0, f))

/** (klip, waktu mulai global) untuk semua klip di semua level. */
private fun walkClips(rows: List<Track>, offset: Double, depth: Int, out: MutableList<Pair<Clip, Double>>) {
    for (t in rows) for (c in t.clips) {
        out.add(c to offset + c.start)
        if (c.isGroup && depth < MAX_DEPTH) walkClips(c.children, offset + c.start - c.inn, depth + 1, out)
    }
}

/* ---------------- slot ---------------- */

/** Satu slot: semua klip yang berbagi id, urut waktu mulai. [start] = kemunculan pertama di timeline. */
class TemplateSlot(val id: String, val clips: List<Clip>, val start: Double)

private fun Project.slotsBy(key: (Clip) -> String?): List<TemplateSlot> {
    val all = ArrayList<Pair<Clip, Double>>().also { walkClips(tracks, 0.0, 0, it) }.sortedBy { it.second }
    val map = LinkedHashMap<String, MutableList<Pair<Clip, Double>>>()
    for (p in all) { val id = key(p.first) ?: continue; map.getOrPut(id) { ArrayList() }.add(p) }
    return map.map { (id, l) -> TemplateSlot(id, l.map { it.first }, l.first().second) }
}

fun Project.mediaSlots(): List<TemplateSlot> = slotsBy { if (it.type == "media") it.slotId else null }
fun Project.textSlots(): List<TemplateSlot> = slotsBy { it.textSlotId }

/** Ganti teks SEMUA layer di slot (gaya, animasi, dan keyframe tiap layer tetap). Shape di slot yang sama tidak diubah. */
fun Project.replaceTextSlot(textSlotId: String, text: String): Project = mapAllClips { c ->
    val tx = c.tx
    if (c.textSlotId == textSlotId && tx != null) c.copy(tx = tx.copy(text = text)) else c
}

/** Atur pan / zoom semua potongan sebuah slot. Untuk satu potongan saja: mapClip(id) { it.copy(baseOffset = ..) }. */
fun Project.setSlotOffset(slotId: String, offset: MediaOffset?): Project = mapAllClips { c ->
    if (c.slotId == slotId && c.type == "media" && !c.isAudioOnly) c.copy(baseOffset = offset) else c
}

/** [tooShort] = id klip yang sumber barunya lebih pendek dari yang dibutuhkan (frame terakhir akan tertahan). */
class SlotReplaceResult(val project: Project, val replaced: Int, val tooShort: List<String>)

private class ClipReplace(val clip: Clip, val scale: Double, val tooShort: Boolean)

/**
 * Ganti sumber satu klip dengan aset lain TANPA mengubah bingkai di kanvas: media baru menutupi penuh ("cover") bingkai
 * lama. Skala (dasar + key) dikali k, crop / mask / anchor dihitung ulang. Potongan sumber (inn) dipertahankan bila muat.
 */
private fun replaceClipMedia(c: Clip, a: Asset, W: Float, H: Float, innWanted: Double = c.inn): ClipReplace {
    val old = c.m ?: return ClipReplace(c, 1.0, false)
    var media = mediaOf(a)
    val span = if (c.isFrozen) 0.0 else clipSrcSpan(c)
    val inn = innWanted.coerceIn(0.0, max(0.0, media.srcDur - span))
    val shift = inn - c.inn
    val tm = c.tm?.let { t -> if (shift == 0.0 || t.ramp.isEmpty()) t else t.copy(ramp = t.ramp.map { it.copy(s = it.s + shift) }) }
    val short = (a.kind == "video" || a.kind == "audio") && span > media.srcDur + .05
    val timed = c.copy(name = a.name, inn = inn, tm = tm, baseOffset = null)   // offset lama milik foto lama
    if (a.kind == "audio") return ClipReplace(timed.copy(m = media), 1.0, short)

    val (bw, bh) = mediaBox(old, W, H)
    val (nw, nh) = mediaBox(media, W, H)
    val kx = (bw / nw).toDouble(); val ky = (bh / nh).toDouble()
    var k = 0.0
    CROP_SIDES.forEachIndexed { i, side -> for (v in allValues(c, side)) k = max(k, abs(1 - 2 * v) * (if (i % 2 == 0) kx else ky)) }
    if (!k.isFinite() || k < 1e-6) k = 1.0
    val ax = kx / k; val ay = ky / k
    fun clean(v: Double) = if (abs(v) < 1e-6) 0.0 else v
    val cropX: (Double) -> Double = { v -> clean((v - .5) * ax + .5) }
    val cropY: (Double) -> Double = { v -> clean((v - .5) * ay + .5) }
    media = media.copy(cl = cropX(old.cl), ct = cropY(old.ct), cr = cropX(old.cr), cb = cropY(old.cb), cq = old.cq)

    val penRatio = ay / ax   // pen: mw menskala x dan y sekaligus, jadi beda rasio dikoreksi di titiknya
    val feather = min(bw, bh) / (k * min(nw, nh))
    val wp = timed.fx?.wp
    val scaleK: (Double) -> Double = { v -> v * k }
    val penY: (Double) -> Double = { v -> v * penRatio }
    val warpX: (Double) -> Double = { v -> v * ax }
    val warpY: (Double) -> Double = { v -> v * ay }
    var out = timed.copy(
        m = media,
        base = timed.base.copy(s = timed.base.s * k),
        ax = timed.ax / k, ay = timed.ay / k,
        kf = mapKeyValues(timed.kf) { key ->
            when {
                key == "s" -> scaleK
                key == "cl" || key == "cr" -> cropX
                key == "ct" || key == "cb" -> cropY
                isPenKey(key) && (key.substringAfterLast('_').toIntOrNull() ?: 0) % 2 == 1 -> penY
                isWarpKey(key) -> if (key.endsWith("x")) warpX else warpY
                else -> null
            }
        },
    )
    out = remapMasks(out, mapOf<String, (Double) -> Double>(
        "mx" to { v: Double -> v * ax }, "my" to { v: Double -> v * ay }, "mw" to { v: Double -> v * ax }, "mh" to { v: Double -> v * ay }, "mf" to { v: Double -> v * feather },
    ))
    val fx = out.fx
    if (fx != null) {
        fun pen(m: MaskSpec) = m.copy(pen = m.pen.map { it.copy(y = it.y * penRatio, iy = it.iy * penRatio, oy = it.oy * penRatio) })
        // warp: perkiraan (amplitudo diskalakan); persis bila rasio media baru sama dengan yang lama
        val warp = if (wp == null) fx.wp else wp.copy(p = wp.p.mapIndexed { i, v -> v * (if (i % 2 == 0) ax else ay) })
        out = out.copy(fx = fx.copy(mk = pen(fx.mk), more = fx.more.map { pen(it) }, wp = warp))
    }
    return ClipReplace(out, k, short)
}

/** Anak parenting mengukur skala relatif terhadap parent saat ditautkan: ikut disesuaikan supaya tidak membesar. */
private fun Project.fixParentScale(factors: Map<String, Double>): Project = mapAllClips { c ->
    val link = c.par; val f = link?.let { factors[it.id] }
    if (link == null || f == null || f == 1.0) c else c.copy(par = link.copy(s = link.s * f))
}

/** Ganti media SATU klip, [inn] = awal potongan di sumber baru. Durasi, posisi, dan waktu keyframe tetap. */
fun Project.replaceClip(id: String, asset: Asset, inn: Double): Project {
    val factors = HashMap<String, Double>()
    val next = mapAllClips { c ->
        if (c.id != id || c.type != "media" || c.m == null || c.isAudioOnly) c
        else replaceClipMedia(c, asset, canvas.w.toFloat(), canvas.h.toFloat(), inn).also { factors[c.id] = it.scale }.clip
    }
    return next.fixParentScale(factors)
}

/** Ganti media SEMUA potongan di slot. Klip visual hanya menerima foto / video, klip audio hanya audio. */
fun Project.replaceMediaSlot(slotId: String, asset: Asset): SlotReplaceResult {
    val W = canvas.w.toFloat(); val H = canvas.h.toFloat()
    val factors = HashMap<String, Double>(); val short = ArrayList<String>(); var n = 0
    val next = mapAllClips { c ->
        if (c.slotId != slotId || c.type != "media" || c.m == null || c.isAudioOnly != (asset.kind == "audio")) c
        else {
            val r = replaceClipMedia(c, asset, W, H)
            n++; factors[c.id] = r.scale; if (r.tooShort) short.add(c.id)
            r.clip
        }
    }
    val fixed = next.fixParentScale(factors)
    return SlotReplaceResult(fixed, n, short)
}

/* ---------------- id klip baru (split / duplikat) ---------------- */

/** Pasangan id lama -> baru dari dua klip berstruktur sama (termasuk isi group). */
fun idPairs(a: Clip, b: Clip, out: MutableMap<String, String> = HashMap()): Map<String, String> {
    out[a.id] = b.id
    for ((ta, tb) in a.children.zip(b.children)) for ((x, y) in ta.clips.zip(tb.clips)) idPairs(x, y, out)
    return out
}

/** Macro slider yang menyasar klip lama juga menyasar salinannya. */
fun Project.aliasControlTargets(map: Map<String, String>): Project {
    val list = controls ?: return this
    return copy(controls = list.map { ctl ->
        ctl.copy(targets = ctl.targets.map { t ->
            val add = t.clipIds.mapNotNull { map[it] }.filter { it !in t.clipIds }
            if (add.isEmpty()) t else t.copy(clipIds = t.clipIds + add)
        })
    })
}

/** Salinan proyek dengan id klip / baris baru; tautan parenting dan sasaran slider ikut dipetakan. */
fun Project.withFreshIds(): Project {
    val map = HashMap<String, String>()
    val rows = tracks.map { t -> Track(uid("t"), t.clips.map { c -> deepCopy(c).also { idPairs(c, it, map) } }) }
    val relinked = copy(tracks = rows).mapAllClips { c ->
        val link = c.par
        if (link == null) c else c.copy(par = link.copy(id = map[link.id] ?: link.id))
    }
    return relinked.copy(controls = controls?.map { ctl -> ctl.copy(targets = ctl.targets.map { t -> t.copy(clipIds = t.clipIds.map { map[it] ?: it }) }) })
}
