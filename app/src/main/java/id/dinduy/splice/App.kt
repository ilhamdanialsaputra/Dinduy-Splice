package id.dinduy.splice

import android.app.Application

class App : Application() {
    val repo by lazy { Repo(this) }
    override fun onCreate() { super.onCreate(); ExportWorker.ensureChannel(this) }
}
