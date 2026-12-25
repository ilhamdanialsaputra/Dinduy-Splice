package id.dinduy.splice

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val AUTO = "auto:"

/** Proyek biasa: potongan dari file sumber yang sama dianggap satu slot (sementara, lihat [dropAutoSlots]). */
fun Project.withAutoSlots(): Project = mapAllClips { c ->
    val m = c.m
    if (c.type == "media" && c.slotId == null && m != null && !c.isAudioOnly) c.copy(slotId = AUTO + (m.path ?: c.id)) else c
}

fun Project.dropAutoSlots(): Project = mapAllClips { c -> if (c.slotId?.startsWith(AUTO) == true) c.copy(slotId = null) else c }

/** Beri slotId / textSlotId tetap pada klip yang belum punya, dipakai saat menjadi template. */
fun Project.templatize(): Project {
    val auto = withAutoSlots()
    val used = (auto.mediaSlots() + auto.textSlots()).mapTo(HashSet()) { it.id }
    fun fresh(pre: String): String { var i = 1; while (!used.add("${pre}_$i")) i++; return "${pre}_$i" }
    val names = auto.visualSlots().filter { it.id.startsWith(AUTO) }.associate { it.id to fresh("slot") }
    val texts = HashMap<String, String>()
    return auto.mapAllClips { c ->
        val out = if (c.slotId?.startsWith(AUTO) == true) c.copy(slotId = names[c.slotId]) else c
        val tx = out.tx
        if (tx != null && out.textSlotId == null) out.copy(textSlotId = texts.getOrPut(tx.text) { fresh("text") }) else out
    }
}

/** Tulis paket sesuai TEMPLATE.md: project.json + assets/. Menutup [out]. */
fun writeTemplate(p: Project, lutDir: File?, out: OutputStream) {
    ZipOutputStream(out.buffered()).use { zip ->
        zip.setLevel(Deflater.NO_COMPRESSION)   // foto / video sudah terkompresi
        val added = HashMap<String, String>()
        fun add(f: File, folder: String, name: String = f.name): String = added.getOrPut(f.path) {
            val entry = "assets/$folder/${added.size}/$name"
            zip.putNextEntry(ZipEntry(entry)); f.inputStream().use { it.copyTo(zip, 256 * 1024) }; zip.closeEntry()
            entry
        }
        val packed = p.templatize().mapAllClips { c ->
            c.copy(
                m = c.m?.let { m ->
                    val f = m.path?.let(::File)?.takeIf { it.isFile }
                    m.copy(path = f?.let { add(it, if (m.kind == "audio") "audio" else "media") }, thumb = null)
                },
                tx = c.tx?.let { t -> val f = File(t.font); if (t.font in BUILTIN_FONTS || !f.isFile) t else t.copy(font = add(f, "fonts")) },
                efx = c.efx.map { e ->
                    val f = if ((e.type == EFX_FILTER || e.type == EFX_LUT) && e.ref.isNotEmpty() && lutDir != null) File(lutDir, e.ref) else null
                    if (f != null && f.isFile) e.copy(ref = add(f, "luts", LutStore.label(e.ref) + ".cube")) else e
                },
            )
        }
        zip.putNextEntry(ZipEntry("project.json"))
        zip.write(kotlinx.serialization.json.Json { encodeDefaults = true }.encodeToString(Project.serializer(), packed).toByteArray())
        zip.closeEntry()
    }
}

private var packing = false

/** Simpan ke Download/DinduySplice lalu buka lembar bagikan. */
fun exportAsTemplate(app: AppState, p: Project) {
    if (packing) return
    if (p.dur() <= 0.0) { Toasts.show("Add something to the timeline first"); return }
    packing = true
    Toasts.show("Packing template…")
    val ctx = app.ctx.applicationContext
    app.scope.launch {
        try {
            val uri = withContext(Dispatchers.IO) { saveTemplate(ctx, p) }
            Toasts.show("Saved to Download/DinduySplice")
            shareTemplate(ctx, uri)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Toasts.show("Could not export this template") }
        finally { packing = false }
    }
}

private fun saveTemplate(ctx: Context, p: Project): Uri {
    val cr = ctx.contentResolver
    val name = p.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").ifBlank { "Template" } + ".dinduy"
    val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/DinduySplice")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }) ?: error("Cannot create file")
    try {
        writeTemplate(p, LutStore.dir, cr.openOutputStream(uri) ?: error("Cannot write file"))
        cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (e: Throwable) { cr.delete(uri, null, null); throw e }
    return uri
}

private fun shareTemplate(ctx: Context, uri: Uri) {
    val i = Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    i.clipData = android.content.ClipData.newRawUri(null, uri)
    runCatching { ctx.startActivity(Intent.createChooser(i, "Share template").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
