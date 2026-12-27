package id.dinduy.splice

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException

/* =====================================================================================
 * TemplateParser.kt — project.json dari luar -> Project yang aman dirender. MURNI (tanpa Android).
 *
 * Tiga tahap: (1) [JsonRepair] merapikan JSON menurut skema model, (2) [sanitizeTemplate] memeriksa isinya,
 * (3) [resolveAssets] menunjuk path relatif ke file hasil ekstrak, dengan fallback bila hilang.
 * ===================================================================================== */

class TemplateException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Perbaikan JSON berbasis SerialDescriptor, jadi otomatis mencakup SEMUA model (termasuk field yang ditambahkan nanti):
 *  - nilai bertipe salah / null pada field opsional -> dibuang, default model dipakai;
 *  - field wajib hilang -> diisi kosong (lalu dibereskan [sanitizeTemplate]);
 *  - key / titik tanpa angka wajib (Kf, titik pen, titik vektor, titik ramp, tautan parent) -> entrinya dibuang;
 *  - angka dalam string diterima; warna boleh "#RRGGBB" / "#AARRGGBB" atau angka tak bertanda.
 */
@OptIn(ExperimentalSerializationApi::class)
internal object JsonRepair {
    private const val MAX_JSON_DEPTH = 96
    private val strict: Set<String> = setOf(
        Kf.serializer().descriptor.serialName, PenNode.serializer().descriptor.serialName,
        VNode.serializer().descriptor.serialName, RampPt.serializer().descriptor.serialName,
        ParentLink.serializer().descriptor.serialName,
    )
    private val mediaRef = MediaRef.serializer().descriptor.serialName

    fun repair(e: JsonElement?, d: SerialDescriptor, depth: Int, notes: MutableList<String>): JsonElement? {
        if (depth > MAX_JSON_DEPTH) return null
        if (e == null || e is JsonNull) return if (d.isNullable) JsonNull else null
        return when (d.kind) {
            StructureKind.CLASS, StructureKind.OBJECT -> (e as? JsonObject)?.let { obj(it, d, depth, notes) }
            StructureKind.LIST -> (e as? JsonArray)?.let { arr ->
                val item = d.getElementDescriptor(0)
                val out = arr.mapNotNull { repair(it, item, depth + 1, notes) }
                if (out.size < arr.size) notes.add("Dropped invalid " + item.serialName.substringAfterLast('.').removeSuffix("?") + " entries")
                JsonArray(out)
            }
            StructureKind.MAP -> (e as? JsonObject)?.let { map ->
                val value = d.getElementDescriptor(1)
                JsonObject(map.entries.mapNotNull { (k, v) -> repair(v, value, depth + 1, notes)?.let { k to it } }.toMap())
            }
            else -> (e as? JsonPrimitive)?.let { primitive(it, d) }
        }
    }

    private fun obj(o: JsonObject, d: SerialDescriptor, depth: Int, notes: MutableList<String>): JsonObject? {
        val name = d.serialName.removeSuffix("?")
        val out = LinkedHashMap<String, JsonElement>()
        for (i in 0 until d.elementsCount) {
            val key = d.getElementName(i); val ed = d.getElementDescriptor(i)
            val raw = o[key]
            val fixed = raw?.let { repair(it, ed, depth + 1, notes) }
            if (fixed != null) out[key] = fixed
            else {
                if (raw != null && raw !is JsonNull) notes.add("Ignored invalid value for \"$key\"")
                if (!d.isElementOptional(i)) {
                    if (ed.isNullable) out[key] = JsonNull
                    else if (name in strict) return null
                    else out[key] = blank(ed, depth + 1, notes) ?: return null
                }
            }
        }
        // template baru memakai kotak media berasio asli; "cover" hanya bila ditulis eksplisit (format lama)
        if (name == mediaRef && "fit" !in out) out["fit"] = JsonPrimitive("native")
        return JsonObject(out)
    }

    private fun blank(d: SerialDescriptor, depth: Int, notes: MutableList<String>): JsonElement? = when (d.kind) {
        StructureKind.CLASS, StructureKind.OBJECT -> if (depth > MAX_JSON_DEPTH) null else obj(JsonObject(emptyMap()), d, depth, notes)
        StructureKind.LIST -> JsonArray(emptyList())
        StructureKind.MAP -> JsonObject(emptyMap())
        PrimitiveKind.STRING -> JsonPrimitive("")
        PrimitiveKind.BOOLEAN -> JsonPrimitive(false)
        else -> JsonPrimitive(0)
    }

    private fun primitive(p: JsonPrimitive, d: SerialDescriptor): JsonPrimitive? {
        val s = p.content.trim()
        return when (d.kind) {
            PrimitiveKind.STRING -> if (p.isString) p else JsonPrimitive(p.content)
            PrimitiveKind.BOOLEAN -> when (s.lowercase()) { "true", "1" -> JsonPrimitive(true); "false", "0" -> JsonPrimitive(false); else -> null }
            PrimitiveKind.INT -> integer(s)?.let { JsonPrimitive(it.toInt()) }
            PrimitiveKind.LONG -> integer(s)?.let { JsonPrimitive(it) }
            PrimitiveKind.DOUBLE, PrimitiveKind.FLOAT -> s.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { JsonPrimitive(it) }
            else -> p
        }
    }

    private fun integer(s: String): Long? {
        if (s.startsWith("#")) {
            val hex = s.drop(1); val v = hex.toLongOrNull(16) ?: return null
            return when (hex.length) { 6 -> 0xFF000000L or v; 8 -> v; else -> null }
        }
        return s.toLongOrNull() ?: s.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
    }
}

object TemplateParser {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /** Akar boleh objek Project langsung, atau {"project": {...}}. Path aset masih relatif. */
    fun parse(text: String, warnings: MutableList<String>): Project {
        val root = try { json.parseToJsonElement(text.removePrefix("\uFEFF")) }
        catch (e: Throwable) { throw TemplateException("project.json is not valid JSON", e) }
        val top = root as? JsonObject ?: throw TemplateException("project.json must hold a JSON object")
        val body = top["project"] as? JsonObject ?: top
        if (body["tracks"] !is JsonArray) throw TemplateException("project.json has no tracks")
        val project = try {
            val fixed = JsonRepair.repair(body, Project.serializer().descriptor, 0, warnings)
                ?: throw TemplateException("project.json does not match the project format")
            json.decodeFromJsonElement(Project.serializer(), fixed)
        } catch (e: TemplateException) { throw e }
        catch (e: Exception) { throw TemplateException("project.json does not match the project format", e) }
        return sanitizeTemplate(project, warnings)
    }
}

private val CLIP_TYPES = setOf("media", "text", "shape", GROUP)
private val MEDIA_KINDS = setOf("image", "video", "audio", "sample")

private fun safeEase(e: Ease): Ease = when {
    e.t != "bezier" -> e
    e.p.size != 4 -> Ease()   // evalEase membaca p[0..3]
    else -> e.copy(p = listOf(e.p[0].coerceIn(0.0, 1.0), e.p[1], e.p[2].coerceIn(0.0, 1.0), e.p[3]))
}

/** Key harus urut dan waktunya unik (evalProp memakai pencarian biner dan membagi dengan selisih waktu). */
private fun safeKeys(kf: Map<String, List<Kf>>): Map<String, List<Kf>> = kf.mapValues { (_, list) ->
    val out = ArrayList<Kf>(list.size)
    for (k in list.sortedBy { it.t }) {
        val q = k.copy(ease = safeEase(k.ease))
        if (out.isNotEmpty() && q.t - out[out.size - 1].t < 1e-6) out[out.size - 1] = q else out.add(q)
    }
    out.toList()
}.filterValues { it.isNotEmpty() }

private fun safeFx(f: FxSpec): FxSpec {
    fun mask(m: MaskSpec) = m.copy(kf = safeKeys(m.kf))
    val c = f.wp.c.coerceIn(WARP_MIN, WARP_MAX)
    val warp = WarpSpec(c, if (f.wp.p.size == c * c * 2) f.wp.p else emptyList())
    return f.copy(mk = mask(f.mk), more = f.more.map { mask(it) }, wp = warp, at = f.at.coerceIn(0, f.more.size))
}

/** Perbaiki isi yang bisa membuat render crash atau berperilaku aneh. Semua perbaikan penting dicatat di [warn]. */
internal fun sanitizeTemplate(p: Project, warn: MutableList<String>): Project {
    val seen = HashSet<String>()
    var count = 0

    fun clip(c: Clip, depth: Int): Clip {
        count++
        var id = c.id
        if (id.isBlank() || !seen.add(id)) {
            if (id.isNotBlank()) warn.add("Renamed duplicate clip id \"$id\"")
            id = uid("c"); seen.add(id)
        }
        val kids = if (depth >= MAX_DEPTH) emptyList()
        else c.children.map { t -> Track(t.id.ifBlank { uid("t") }, t.clips.map { clip(it, depth + 1) }) }
        val type = if (c.type in CLIP_TYPES) c.type else when {
            kids.isNotEmpty() -> GROUP
            c.tx != null -> "text"
            c.sh != null -> "shape"
            else -> "media"
        }
        val tx = (if (type == "text") c.tx ?: TextSpec("Text") else c.tx)?.let { t ->
            val ext = t.ext
            t.copy(font = t.font.ifBlank { "sans" }, ext = ext?.copy(anim = ext.anim?.let { it.copy(ease = safeEase(it.ease)) }))
        }
        var sh = if (type == "shape") c.sh ?: ShapeSpec("square", PAL[5]) else c.sh
        if (sh != null && sh.shape !in SHAPES) { warn.add("Unknown shape \"${sh.shape}\", using square"); sh = sh.copy(shape = "square") }
        var m = c.m
        if (type == "media") {
            if (m == null) { warn.add("A media clip has no source"); m = MediaRef("sample") }
            if (m.kind !in MEDIA_KINDS) m = m.copy(kind = kindOfFile(m.path ?: ""))
            if (m.srcDur < .1) m = m.copy(srcDur = 3600.0)
        }
        val efx = c.efx.filter { efxDef(it.type) != null }
        if (efx.size < c.efx.size) warn.add("Skipped unknown effects")
        val trans = c.trans?.takeIf { t -> t.dur > 0 && isKnownTrans(t.type) }
        if (trans == null && c.trans != null && c.trans.type != "none") warn.add("Skipped unknown transition \"${c.trans.type}\"")
        if (c.dur <= 0) warn.add("A clip has no duration, using 3 s")
        return c.copy(
            id = id, type = type,
            name = c.name.ifBlank { type.replaceFirstChar { it.uppercase() } },
            start = c.start.coerceIn(0.0, 36000.0), dur = if (c.dur > 0) c.dur.coerceAtMost(36000.0) else 3.0,
            inn = c.inn.coerceAtLeast(0.0), speed = if (c.speed > 0) c.speed.coerceIn(.05, 100.0) else 1.0,
            kf = safeKeys(c.kf), trans = trans, m = m, tx = tx, sh = sh, children = kids,
            fx = c.fx?.let { safeFx(it) },
            efx = efx.take(EFX_MAX).map { if (it.id.isBlank()) it.copy(id = uid("e")) else it },
            tm = c.tm?.let { it.copy(ramp = cleanRamp(it.ramp)) }.norm(),
            slotId = c.slotId?.takeIf { it.isNotBlank() }, textSlotId = c.textSlotId?.takeIf { it.isNotBlank() },
            baseOffset = c.baseOffset?.let { it.copy(s = it.s.coerceIn(1.0, OFFSET_MAX_ZOOM)) },
            mo = c.mo?.sane(),
        )
    }

    val tracks = p.tracks.map { t -> Track(t.id.ifBlank { uid("t") }, t.clips.map { clip(it, 0) }) }
    if (count == 0) throw TemplateException("Template has no clips")

    val cv = p.canvas
    var rw = cv.rw; var rh = cv.rh
    if (rw <= 0 || rh <= 0) {
        if (cv.w > 0 && cv.h > 0) {
            var a = cv.w; var b = cv.h
            while (b != 0) { val r = a % b; a = b; b = r }
            rw = cv.w / a; rh = cv.h / a
        } else { rw = 9; rh = 16 }
    }
    var w = cv.w; var h = cv.h
    if (w !in 16..8192 || h !in 16..8192) { val size = canvasSize(rw, rh); w = size.first; h = size.second }

    var out = p.copy(
        name = p.name.ifBlank { "Template" },
        canvas = CanvasSpec(w, h, cv.rid.ifBlank { "$rw:$rh" }, rw, rh, cv.bg),
        fps = if (p.fps in 1..240) p.fps else 30,
        tracks = tracks,
        markers = p.markers.filter { it >= 0 }.distinct().sorted(),
        controls = p.controls?.map { k ->
            val lo = minOf(k.min, k.max); val hi = maxOf(k.min, k.max)
            k.copy(id = k.id.ifBlank { uid("k") }, name = k.name.ifBlank { "Control" }, min = lo, max = hi,
                def = k.def.coerceIn(lo, hi), value = k.value.coerceIn(lo, hi))
        },
    ).mapAllClips { c -> val link = c.par; if (link != null && (link.id !in seen || link.id == c.id)) c.copy(par = null) else c }
    if (needsMigration(out)) out = migrateLegacyGroups(out)
    return sortNorm(out)
}

/* ---------------- aset ---------------- */

class AssetInfo(val w: Int, val h: Int, val dur: Double)

/** Pembaca metadata media; implementasi Android ada di TemplatePackageManager.kt. */
interface AssetProbe {
    /** null = file tidak bisa dibaca. */
    fun probe(file: File, kind: String): AssetInfo?
    /** Path thumbnail yang dibuat di [dir], atau null. */
    fun thumbnail(file: File, kind: String, dir: File, name: String): String? = null
}

internal val BUILTIN_FONTS = FONTS.map { it.key }.toSet()
private const val MAX_LUT_BYTES = 16L * 1024 * 1024

fun kindOfFile(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
    "jpg", "jpeg", "png", "webp", "gif", "heic", "heif" -> "image"
    "mp4", "mov", "webm", "mkv", "3gp" -> "video"
    "mp3", "m4a", "aac", "wav", "ogg", "flac", "opus" -> "audio"
    else -> "sample"
}

/** Cari aset HANYA di dalam [dir]/assets. Path absolut, "..", dan URI ditolak. Nama file tidak peka huruf besar. */
class AssetLookup(private val dir: File) {
    fun find(ref: String): File? {
        var r = ref.replace('\\', '/').trim()
        while (r.startsWith("./")) r = r.substring(2)
        if (r.isEmpty() || r.startsWith("/") || ':' in r || r.split('/').any { it == ".." }) return null
        if (!r.startsWith("assets/")) r = "assets/$r"
        var cur = dir
        for (seg in r.split('/')) {
            if (seg.isEmpty() || seg == ".") continue
            val exact = File(cur, seg)
            cur = if (exact.exists()) exact else cur.listFiles()?.firstOrNull { it.name.equals(seg, ignoreCase = true) } ?: return null
        }
        return cur.takeIf { it.isFile && it.length() > 0 }
    }
}

/** File TrueType / OpenType dikenali dari 4 byte pertamanya (file rusak / salah jenis ditolak). */
fun isFontFile(f: File): Boolean = runCatching {
    val head = f.inputStream().use { s -> ByteArray(4).also { b -> var n = 0; while (n < 4) { val k = s.read(b, n, 4 - n); if (k < 0) break; n += k } } }
    val tag = String(head, Charsets.ISO_8859_1)
    tag == "OTTO" || tag == "true" || tag == "ttcf" || (head[0].toInt() == 0 && head[1].toInt() == 1 && head[2].toInt() == 0 && head[3].toInt() == 0)
}.getOrDefault(false)

/** Font bawaan pengganti, ditebak dari nama file yang hilang. */
fun fallbackFont(ref: String): String {
    val n = ref.substringAfterLast('/').lowercase()
    return when {
        "mono" in n || "code" in n -> "mono"
        "serif" in n && "sans" !in n -> "serif"
        else -> "sans"
    }
}

/**
 * Ganti referensi relatif (media, thumbnail, font, LUT) dengan file hasil ekstrak. Yang hilang / rusak tidak
 * menggagalkan impor: media -> placeholder "sample" (audio -> senyap), font -> font bawaan, LUT -> efek dilewati.
 */
fun resolveAssets(p: Project, lookup: AssetLookup, probe: AssetProbe, importLut: (String, String) -> String, thumbs: File, warn: MutableList<String>): Project {
    val infos = HashMap<String, AssetInfo?>()
    val madeThumbs = HashMap<String, String?>()
    val fonts = HashMap<String, String>()
    val luts = HashMap<String, String>()

    fun placeholder(m: MediaRef) = if (m.kind == "audio") m.copy(path = null, thumb = null) else m.copy(kind = "sample", path = null, thumb = null)

    fun media(m: MediaRef): MediaRef {
        val ref = m.path
        if (m.kind == "sample") return m.copy(path = null, thumb = null)
        if (ref.isNullOrBlank()) return placeholder(m)   // slot kosong yang memang disengaja
        val file = lookup.find(ref)
        if (file == null) { warn.add("Missing media: $ref"); return placeholder(m) }
        if (file.path !in infos) infos[file.path] = probe.probe(file, m.kind)
        val info = infos[file.path]
        if (info == null) { warn.add("Unreadable media: $ref"); return placeholder(m) }
        var thumb = m.thumb?.let { lookup.find(it)?.absolutePath }
        if (thumb == null && m.kind != "audio") {
            if (file.path !in madeThumbs) madeThumbs[file.path] = probe.thumbnail(file, m.kind, thumbs, "t" + madeThumbs.size)
            thumb = madeThumbs[file.path]
        }
        return m.copy(
            path = file.absolutePath, thumb = thumb,
            // stiker sprite: w/h = ukuran SATU bingkai, bukan ukuran lembarnya
            w = if (info.w > 0 && spriteOf(file.name) == null) info.w else m.w, h = if (info.h > 0 && spriteOf(file.name) == null) info.h else m.h,
            srcDur = if (m.kind == "image") 3600.0 else if (info.dur > 0) info.dur else m.srcDur,
            label = m.label.ifBlank { file.nameWithoutExtension },
        )
    }

    fun font(ref: String): String = fonts.getOrPut(ref) {
        val file = listOf(ref, "fonts/$ref", "fonts/$ref.ttf", "fonts/$ref.otf", "fonts/" + ref.substringAfterLast('/'))
            .firstNotNullOfOrNull { lookup.find(it)?.takeIf { f -> isFontFile(f) } }
        file?.absolutePath ?: fallbackFont(ref).also { warn.add("Font not found: $ref (using $it)") }
    }

    fun lut(ref: String): String = luts.getOrPut(ref) {
        val preset = ref.removePrefix(presetRef(""))
        if (colorPreset(preset) != null) presetRef(preset)
        else {
            val file = lookup.find(ref) ?: lookup.find("luts/$ref") ?: lookup.find("luts/$ref.cube")
            if (file == null || file.length() > MAX_LUT_BYTES) { warn.add("Filter not found: $ref"); "" }
            else runCatching { importLut(file.name, file.readText()) }.getOrElse { warn.add("Invalid LUT: $ref"); "" }
        }
    }

    return p.mapAllClips { c ->
        c.copy(
            m = c.m?.let { media(it) },
            tx = c.tx?.let { t -> if (t.font in BUILTIN_FONTS) t else t.copy(font = font(t.font)) },
            efx = c.efx.map { e -> if ((e.type == EFX_FILTER || e.type == EFX_LUT) && e.ref.isNotEmpty()) e.copy(ref = lut(e.ref)) else e },
        )
    }
}
