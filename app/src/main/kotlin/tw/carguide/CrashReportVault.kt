package tw.carguide

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import tw.carguide.core.parser.NavigationRuntime
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Discreet crash & handled-error recorder persisted across app restarts (`filesDir/last_error_report.txt`).
 * Accessible via tapping the app title "CarGuide TW" 5 times in [MainActivity] so the main UI stays 100% Zero-Noise.
 */
object CrashReportVault {

    private const val REPORT_FILE_NAME = "last_error_report.txt"
    private var appContext: Context? = null
    private var installed = false

    fun install(context: Context) {
        appContext = context.applicationContext
        if (installed) return
        installed = true

        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                saveReport(
                    kind = "UNCAUGHT_CRASH",
                    tag = "Thread:${thread.name}",
                    throwable = throwable
                )
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    fun recordHandledError(tag: String, throwable: Throwable) {
        runCatching {
            saveReport(
                kind = "HANDLED_ERROR",
                tag = tag,
                throwable = throwable
            )
        }
    }

    fun hasReport(context: Context): Boolean {
        val file = reportFile(context)
        return file.exists() && file.length() > 0L
    }

    fun readReport(context: Context): String? {
        val file = reportFile(context)
        if (!file.exists()) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun clearReport(context: Context) {
        runCatching { reportFile(context).delete() }
    }

    fun copyReportToClipboard(context: Context): Boolean {
        val report = readReport(context) ?: buildHealthySnapshot(context)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        cm.setPrimaryClip(ClipData.newPlainText("CarGuide TW Error Report", report))
        return true
    }

    fun buildHealthySnapshot(context: Context): String {
        val state = NavigationRuntime.stateHolder.uiState.value
        val diag = SpatialGuidanceController.lastDiagnostics.value
        return buildString {
            appendLine("# CarGuide TW 診斷快照（無閃退紀錄）")
            appendLine("- 台灣時間: ${formatTaipeiTime()}")
            appendLine("- 版本: ${appVersionName(context)}")
            appendLine("- 裝置: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT})")
            appendLine("- ListenerConnected: ${state.isListenerConnected}, OverlayRunning: ${state.isOverlayRunning}")
            appendLine("- DisplayMode: ${state.displayMode}, Navigating: ${state.isNavigating}, Stale: ${state.isStaleFallback}")
            appendLine("- ActiveEvent: ${state.activeEvent}")
            appendLine("- SpatialDiag: $diag")
        }
    }

    private fun saveReport(kind: String, tag: String, throwable: Throwable) {
        val ctx = appContext ?: return
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val state = NavigationRuntime.stateHolder.uiState.value
        val diag = SpatialGuidanceController.lastDiagnostics.value

        val content = buildString {
            appendLine("# CarGuide TW 錯誤報告 ($kind)")
            appendLine("- 台灣時間: ${formatTaipeiTime()}")
            appendLine("- 版本: ${appVersionName(ctx)}")
            appendLine("- 裝置: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT})")
            appendLine("- 來源: $tag")
            appendLine("- 狀態: mode=${state.displayMode}, nav=${state.isNavigating}, overlay=${state.isOverlayRunning}, listener=${state.isListenerConnected}")
            appendLine("- 空間診斷: $diag")
            appendLine()
            appendLine("```")
            appendLine(sw.toString().trim())
            appendLine("```")
        }
        reportFile(ctx).writeText(content, Charsets.UTF_8)
    }

    private fun reportFile(context: Context): File = File(context.filesDir, REPORT_FILE_NAME)

    private fun formatTaipeiTime(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC+8'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("Asia/Taipei")
        return sdf.format(Date())
    }

    private fun appVersionName(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
    }.getOrDefault("unknown")
}
