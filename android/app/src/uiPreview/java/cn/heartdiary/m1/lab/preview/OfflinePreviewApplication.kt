package cn.heartdiary.m1.lab.preview

import android.app.Application
import android.content.Context

class OfflinePreviewApplication : Application() {
    internal var startupFailure: Boolean = false
        private set

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        try {
            check(packageName.endsWith(".uipreview"))
            OfflinePreviewTransport.install(OfflinePreviewBackend(this))
        } catch (_: Exception) {
            startupFailure = true
        } catch (_: LinkageError) {
            startupFailure = true
        } catch (_: java.lang.Error) {
            // URL allows only one handler factory. Never fall back to a real
            // network client when that boundary cannot be established.
            startupFailure = true
        }
    }
}
