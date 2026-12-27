package id.dinduy.splice

import android.app.Application
import java.io.File

class App : Application() {
    val repo by lazy { Repo(this) }
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { File(filesDir, "crash.txt").writeText(android.util.Log.getStackTraceString(e)) }
            prev?.uncaughtException(t, e)
        }
        LutStore.dir = File(filesDir, "luts")
        FxAssets.am = assets
        AppFonts.res = resources
        ExportWorker.ensureChannel(this)
        // didaftar sekarang (sebelum impor apa pun bisa mulai), dihapus di latar
        val stale = TemplatePackageManager.leftovers(TemplatePackageManager.rootOf(this))
        if (stale.isNotEmpty()) Thread { stale.forEach { it.deleteRecursively() } }.start()
    }
}
