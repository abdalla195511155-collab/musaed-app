package dev.musaed.app.data.python

import android.content.Context
import android.util.Log
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File

/**
 * The last hand on a workbook before it becomes the user's file.
 *
 * A model writing a workbook in Python gets three things wrong that a person sees immediately:
 * a currency cell arrives as `3063.37000000011`, a numeric column arrives in General format, and
 * a formula cell arrives with no cached result, so a preview that does not recalculate shows a
 * blank. Measured on the reconciliation workbook from run 49958521510, all three were there.
 *
 * The work is done by `musaed_workbook.polish`, which is Python because the file is written by
 * Python and openpyxl is already in the runtime. This object only carries the call and keeps the
 * failure harmless: if the pass cannot read the file, the file is left exactly as it was and the
 * user still gets their workbook.
 */
object WorkbookPolish {

    private const val MODULE = "musaed_workbook"
    private const val TAG = "MusaedWorkbook"

    /**
     * The application context, so the pass can run from a tool that has none.
     *
     * The reconciliation workbook is written by [dev.musaed.app.data.ArtifactWriter], which is an
     * object with no context and no Python: it is the one workbook with formulas and Arabic labels,
     * so the interpreter has to be startable from there.
     */
    @Volatile
    private var application: Context? = null

    fun install(context: Context) {
        application = context.applicationContext
    }

    /**
     * The same pass for a workbook that exists only as bytes: it is written to a temporary file,
     * polished, and read back. Null means "keep the bytes you have", which is what every failure
     * here resolves to.
     */
    fun polish(bytes: ByteArray, name: String): ByteArray? {
        if (!name.lowercase().endsWith(".xlsx") || bytes.size < 4) return null
        return try {
            val file = File.createTempFile("workbook-", ".xlsx", null)
            try {
                file.writeBytes(bytes)
                if (polish(file) == null) return null
                file.readBytes()
            } finally {
                file.delete()
            }
        } catch (failure: Throwable) {
            Log.i(TAG, "left $name as written: ${failure.message ?: failure.javaClass.simpleName}")
            null
        }
    }

    /**
     * Polishes an xlsx in place. Returns the module's own report, or null when it did not run.
     *
     * [context] is what lets the pass run outside a Python turn: the reconciliation tool writes
     * its workbook in Kotlin, and that workbook is the one with formulas and Arabic labels, so it
     * needs the pass even though no script has started the interpreter yet.
     */
    fun polish(file: File, context: Context? = null): String? {
        if (!file.isFile || !file.name.lowercase().endsWith(".xlsx")) return null
        return try {
            if (!Python.isStarted()) {
                val host = context ?: application ?: return null
                Python.start(AndroidPlatform(host.applicationContext))
            }
            val report = Python.getInstance().getModule(MODULE).callAttr("polish", file.absolutePath).toString()
            Log.i(TAG, "polished ${file.name}: $report")
            report
        } catch (failure: Throwable) {
            // A workbook that could not be polished is still a workbook. Saying so in the log is
            // enough: the user is not asked to care about a pass they never requested.
            Log.i(TAG, "left ${file.name} as written: ${failure.message ?: failure.javaClass.simpleName}")
            null
        }
    }
}
