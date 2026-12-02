package app.dinduy.splice

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import org.json.JSONObject
import java.io.File
import java.util.UUID

class Store(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "projects").apply { mkdirs() }
    private val media = File(ctx.filesDir, "media").apply { mkdirs() }

    fun loadAll(): List<Project> = dir.listFiles()
        ?.mapNotNull { f -> runCatching { Project.fromJson(JSONObject(f.readText())) }.getOrNull() }
        ?.sortedByDescending { it.modified } ?: emptyList()

    fun save(p: Project) { File(dir, "${p.id}.json").writeText(p.toJson().toString()) }
    fun delete(id: String) { File(dir, "$id.json").delete() }

    /** Salin media pilihan ke penyimpanan app supaya proyek tetap bisa dibuka. */
    fun importMedia(uri: Uri, video: Boolean): File {
        val mime = ctx.contentResolver.getType(uri)
        val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: if (video) "mp4" else "jpg"
        val f = File(media, "${UUID.randomUUID()}.$ext")
        ctx.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        return f
    }
}
