package dev.musaed.app

import android.app.Application
import kotlin.concurrent.thread

class MusaedApp : Application() {

    /**
     * A crash should reach the user as a sentence, not the system dialog. The report is written
     * to a file first (so it survives the process dying), then the app shows it with a copy
     * button.
     */
    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val detail = buildString {
                    appendLine("Musaed crash report")
                    appendLine("time: ${java.util.Date()}")
                    appendLine("thread: ${thread.name}")
                    appendLine("app: ${packageName} v${packageManager.getPackageInfo(packageName, 0).versionName}")
                    appendLine("android: ${android.os.Build.VERSION.SDK_INT} ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
                    appendLine()
                    appendLine(error.stackTraceToString())
                }
                CrashActivity.reportFile(this).writeText(detail)
                val intent = android.content.Intent(this, CrashActivity::class.java)
                    .putExtra(CrashActivity.EXTRA_DETAIL, detail)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
                startActivity(intent)
            }
            // No hand-off to the previous handler: that is what would put the system's
            // "app has stopped" dialog on top of the screen we just opened.
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }
    override fun onCreate() {
        super.onCreate()
        // The clock starts here, before anything is built, so the first mark is the real start.
        runCatching { dev.musaed.app.data.Timings.install(filesDir) }
        // The handler goes in first: a failure while the graph is being built would otherwise be
        // an app that closes on every launch, with nothing on screen and nothing to send us.
        installCrashHandler()
        Graph.init(this)
        // The last hand on a written workbook needs to be able to start Python from anywhere a
        // tool saves one, including the reconciliation workbook, which no script writes.
        dev.musaed.app.data.python.WorkbookPolish.install(this)
        // Reading the files starts here, before any screen is drawn: whatever was still waiting
        // when the app was last closed is picked up where it stopped, instead of waiting for the
        // user to open the Files screen. It is started on its own thread because building the two
        // stores it needs reads their indexes, and nothing a screen may never open belongs on the
        // launch path.
        thread(name = "musaed-file-reader") {
            runCatching { Graph.fileWorkspace.resume() }
        }
    }
}
