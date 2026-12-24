package id.dinduy.splice

import android.content.Context
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlin.math.max

/* =====================================================================================
 * TemplatePackageManager.kt — paket template (.zip / .dinduy) -> proyek di storage aplikasi.
 *
 *   paket:  project.json  +  assets/{audio, fonts, media, luts, ...}       (boleh dibungkus satu folder)
 *   hasil:  filesDir/templates/<idProyek>/...  dan satu Project siap simpan.
 *
 * Kelas utamanya tidak bergantung pada Android (probe dan penyimpanan LUT disuntikkan), jadi bisa diuji di JVM.
 * ===================================================================================== */

/** Batas ukuran supaya paket rusak / jahat (zip bomb) tidak memenuhi storage. */
class TemplateLimits(
    val maxEntries: Int = 2000,
    val maxEntryBytes: Long = 1L shl 30,
    val maxTotalBytes: Long = 2L shl 30,
    val maxJsonBytes: Long = 16L shl 20,
)

/** [warnings] = hal yang diganti / dilewati (font hilang, media hilang, ...), dalam bahasa Inggris untuk ditampilkan. */
class TemplateInstall(val project: Project, val dir: File, val warnings: List<String>)

class TemplatePackageManager(
    private val root: File,
    private val probe: AssetProbe,
    private val importLut: (String, String) -> String,
    private val limits: TemplateLimits = TemplateLimits(),
) {
    /**
     * Ekstrak dan baca satu paket. BLOCKING: panggil dari thread IO. Tiap pemanggilan membuat proyek baru.
     * Gagal = [TemplateException] dan tidak ada file yang tertinggal.
     */
    fun install(input: InputStream, now: Long = System.currentTimeMillis()): TemplateInstall {
        val id = uid("p")
        val staging = File(root, ".tmp-$id")
        val dir = File(root, id)
        var done = false
        try {
            if (!staging.mkdirs() && !staging.isDirectory) throw TemplateException("Cannot create template storage")
            extract(input, staging)
            // ditandai belum disimpan SEBELUM dipindah: proses mati kapan pun, sisanya bisa dikenali dan dibersihkan
            File(packageRoot(staging), PENDING).createNewFile()
            // dipindah dulu baru dibaca, supaya path absolut yang disimpan di proyek adalah lokasi akhirnya
            if (!packageRoot(staging).renameTo(dir)) throw TemplateException("Cannot save template files")
            val jsonFile = File(dir, PROJECT_JSON)
            if (jsonFile.length() > limits.maxJsonBytes) throw TemplateException("project.json is too large")
            val warnings = ArrayList<String>()
            var project = TemplateParser.parse(jsonFile.readText(), warnings)
            project = resolveAssets(project, AssetLookup(dir), probe, importLut, File(dir, "thumbs"), warnings)
            project = migrateMediaNative(project).copy(id = id, ts = now)
            done = true
            return TemplateInstall(project, dir, warnings.distinct())
        } catch (e: TemplateException) {
            throw e
        } catch (e: Exception) {
            throw TemplateException("Could not read this template", e)
        } finally {
            staging.deleteRecursively()
            if (!done) dir.deleteRecursively()
        }
    }

    private fun extract(input: InputStream, to: File) {
        val inside = to.canonicalPath + File.separator
        var entries = 0
        var total = 0L
        val buf = ByteArray(64 * 1024)
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++entries > limits.maxEntries) throw TemplateException("Package has too many files")
                val name = entry.name.replace('\\', '/')
                if (name.startsWith("/") || name.split('/').any { it == ".." }) throw TemplateException("Unsafe file path in package")
                if (name.endsWith("/") || name.startsWith("__MACOSX/") || name.substringAfterLast('/').startsWith("._") || !WANTED.matches(name)) continue
                val out = File(to, name)
                if (!out.canonicalPath.startsWith(inside)) throw TemplateException("Unsafe file path in package")
                out.parentFile?.mkdirs()
                var size = 0L
                out.outputStream().use { o ->
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        size += n; total += n
                        if (size > limits.maxEntryBytes || total > limits.maxTotalBytes) throw TemplateException("Package is too large")
                        o.write(buf, 0, n)
                    }
                }
            }
        }
        if (entries == 0) throw TemplateException("Not a template package (empty or not a ZIP file)")
    }

    private fun packageRoot(staging: File): File {
        if (File(staging, PROJECT_JSON).isFile) return staging
        val hits = staging.listFiles().orEmpty().filter { it.isDirectory && File(it, PROJECT_JSON).isFile }
        return hits.singleOrNull()
            ?: throw TemplateException(if (hits.isEmpty()) "project.json not found in package" else "Package holds more than one project")
    }

    companion object {
        const val PROJECT_JSON = "project.json"
        private const val PENDING = ".pending"
        private val WANTED = Regex("^([^/]+/)?(project\\.json|assets/.+)$")

        fun rootOf(ctx: Context): File = File(ctx.filesDir, "templates")

        fun create(ctx: Context): TemplatePackageManager =
            TemplatePackageManager(rootOf(ctx), AndroidAssetProbe, { name, text -> LutStore.import(name, text) })

        /** Ekstrak dan baca paket TANPA menyimpan ke database; lanjutkan dengan [commit] atau [discard]. */
        suspend fun prepare(ctx: Context, uri: Uri): TemplateInstall = withContext(Dispatchers.IO) {
            val app = ctx.applicationContext
            val stream = app.contentResolver.openInputStream(uri) ?: throw TemplateException("Cannot open file")
            stream.use { create(app).install(it) }
        }

        /** Simpan jadi proyek, lalu minta proxy untuk video / audio. */
        suspend fun commit(ctx: Context, t: TemplateInstall, repo: Repo): Project = withContext(Dispatchers.IO) {
            val app = ctx.applicationContext
            val marker = File(t.dir, PENDING)
            // penanda dilepas dulu: kalau proses mati di tengah, paling buruk tersisa folder yatim, bukan proyek tanpa file
            if (!marker.delete()) throw TemplateException("Template files are gone")
            val p = t.project.copy(ts = System.currentTimeMillis())
            try { repo.save(p) } catch (e: Throwable) { marker.createNewFile(); throw e }
            p.leafClips()
                .mapNotNull { c -> c.m?.takeIf { it.kind == "video" || it.kind == "audio" }?.path }
                .distinct()
                .forEach { ProxyStore.request(app, it) }
            p
        }

        fun discard(t: TemplateInstall) {
            if (File(t.dir, PENDING).exists()) t.dir.deleteRecursively()
        }

        /** Sisa impor yang tidak pernah disimpan / dibuang (proses dimatikan). Panggil hanya saat aplikasi baru mulai. */
        fun leftovers(root: File): List<File> =
            root.listFiles().orEmpty().filter { it.name.startsWith(".tmp-") || File(it, PENDING).exists() }

        /** Hapus folder paket milik proyek yang dihapus, kecuali masih dipakai proyek lain (mis. hasil duplikat). */
        fun removeUnused(root: File, removed: List<Project>, remaining: List<Project>) {
            val prefix = root.absolutePath + File.separator
            fun dirsOf(p: Project): List<String> = p.leafClips()
                .flatMap { c -> listOfNotNull(c.m?.path, c.m?.thumb, c.tx?.font) }
                .filter { it.startsWith(prefix) }
                .map { it.removePrefix(prefix).substringBefore(File.separatorChar) }
            val candidates = (removed.map { it.id } + removed.flatMap { dirsOf(it) }).toSet()
            val used = (remaining.map { it.id } + remaining.flatMap { dirsOf(it) }).toSet()
            for (name in candidates - used) {
                if (name.isBlank() || name == "." || name == "..") continue
                File(root, name).takeIf { it.isDirectory }?.deleteRecursively()
            }
        }
    }
}

/** Metadata dan thumbnail memakai decoder Android, sama seperti impor media biasa ([importUri]). */
object AndroidAssetProbe : AssetProbe {
    override fun probe(file: File, kind: String): AssetInfo? = runCatching {
        if (kind == "image") {
            var w = 0; var h = 0
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                w = info.size.width; h = info.size.height
                d.setTargetSampleSize(max(1, max(w, h) / 64))
            }.recycle()
            val ds = max(1, max(w, h) / 240)
            AssetInfo(w / ds, h / ds, 0.0)
        } else {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(file.path)
                fun meta(key: Int) = r.extractMetadata(key)?.toLongOrNull() ?: 0L
                val dur = meta(MediaMetadataRetriever.METADATA_KEY_DURATION) / 1000.0
                if (kind == "audio") AssetInfo(0, 0, dur) else {
                    var w = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
                    var h = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
                    val rot = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toInt()
                    if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
                    if (w <= 0 || h <= 0) null else AssetInfo(w, h, dur)
                }
            } finally { r.release() }
        }
    }.getOrNull()

    override fun thumbnail(file: File, kind: String, dir: File, name: String): String? {
        if (kind != "image" && kind != "video") return null
        val info = probe(file, kind) ?: return null
        return runCatching {
            dir.mkdirs()
            val out = File(dir, name + if (kind == "image") ".png" else ".jpg")
            sharpThumb(MediaRef(kind, file.path, w = info.w, h = info.h), out)?.recycle()
            out.takeIf { it.isFile }?.absolutePath
        }.getOrNull()
    }
}
