package tw.carguide

import android.app.Application

class CarGuideApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReportVault.install(this)
    }
}
