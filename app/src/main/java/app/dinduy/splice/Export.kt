package app.dinduy.splice

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.common.*
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.*
import androidx.media3.transformer.*
import java.io.File
import java.io.FileOutputStream

/**
 * Ekspor = Media3 Transformer. Tiap lane jadi satu sequence; sequence 0 adalah latar hitam
 * supaya compositor (yang menerapkan keyframe via OverlaySettings) selalu aktif.
 */
@OptIn(UnstableApi::class)
object Exporter {
    fun run(ctx: Context, p: Project, onProgress: (Float) -> Unit, onDone: (Result<Uri>) -> Unit) {
        val cache = File(ctx.cacheDir, "export").apply { deleteRecursively(); mkdirs() }
        fun png(name: String, bmp: Bitmap): Uri {
            val f = File(cache, "$name.png")
            FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return Uri.fromFile(f)
        }
        val blank = png("blank", Bitmap.createBitmap(CW, CH, Bitmap.Config.ARGB_8888))
        val black = png("black", Bitmap.createBitmap(CW, CH, Bitmap.Config.ARGB_8888)
            .also { it.eraseColor(android.graphics.Color.BLACK) })
        val fit = Presentation.createForWidthAndHeight(CW, CH, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)

        fun still(uri: Uri, ms: Long) = EditedMediaItem.Builder(MediaItem.fromUri(uri))
            .setDurationUs(ms * 1000).setFrameRate(30).build()

        val order = p.clips.map { it.track }.distinct().sorted()
        val byTrack = order.map { t -> p.clips.filter { it.track == t }.sortedBy { it.start } }
        var n = 0
        val seqs = ArrayList<EditedMediaItemSequence>()
        seqs += EditedMediaItemSequence(listOf(still(black, p.dur)))
        byTrack.forEach { list ->
            val items = ArrayList<EditedMediaItem>(); var cur = 0L
            list.forEach { c ->
                if (c.start > cur) items += still(blank, c.start - cur)
                items += when (c.kind) {
                    Kind.VIDEO -> EditedMediaItem.Builder(
                        MediaItem.Builder().setUri(Uri.fromFile(File(c.src)))
                            .setClippingConfiguration(
                                MediaItem.ClippingConfiguration.Builder()
                                    .setStartPositionMs(c.inMs).setEndPositionMs(c.inMs + c.dur).build()
                            ).build()
                    ).setEffects(Effects(emptyList(), listOf(fit))).build()
                    Kind.IMAGE -> EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(File(c.src))))
                        .setDurationUs(c.dur * 1000).setFrameRate(30)
                        .setEffects(Effects(emptyList(), listOf(fit))).build()
                    else -> still(png("c${n++}", renderBitmap(c)), c.dur)
                }
                cur = c.end
            }
            seqs += EditedMediaItemSequence(items)
        }

        val settings = object : VideoCompositorSettings {
            override fun getOutputSize(inputSizes: List<Size>): Size = Size(CW, CH)
            override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
                val t = presentationTimeUs / 1000
                val clip = if (inputId == 0) null else byTrack.getOrNull(inputId - 1)?.firstOrNull { t >= it.start && t < it.end }
                val xf = clip?.at(t) ?: Xf()
                return OverlaySettings.Builder()
                    .setScale(xf.s, xf.s)
                    .setRotationDegrees(-xf.r)
                    .setAlphaScale(xf.a.coerceIn(0f, 1f))
                    .setBackgroundFrameAnchor(xf.x, -xf.y)
                    .build()
            }
        }

        val composition = Composition.Builder(seqs).setVideoCompositorSettings(settings).build()
        val out = File(cache, "out.mp4")
        val handler = Handler(Looper.getMainLooper())
        var finished = false
        val transformer = Transformer.Builder(ctx)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    finished = true
                    Thread {
                        val r = runCatching { publish(ctx, out) }
                        handler.post { onDone(r) }
                    }.start()
                }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    finished = true
                    onDone(Result.failure(exportException))
                }
            }).build()
        transformer.start(composition, out.absolutePath)
        val holder = ProgressHolder()
        val poll = object : Runnable {
            override fun run() {
                if (finished) return
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                handler.postDelayed(this, 200)
            }
        }
        handler.post(poll)
    }

    private fun publish(ctx: Context, f: File): Uri {
        val v = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "DinduySplice_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/DinduySplice")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v)!!
        ctx.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
        return uri
    }
}
