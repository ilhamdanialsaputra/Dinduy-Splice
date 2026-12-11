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
        ExportWorker.ensureChannel(this)
    }
}
