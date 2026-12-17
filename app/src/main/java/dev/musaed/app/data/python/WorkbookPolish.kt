package dev.musaed.app.data.python

import android.util.Log
import com.chaquo.python.Python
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

    /** Polishes an xlsx in place. Returns the module's own report, or null when it did not run. */
    fun polish(file: File): String? {
        if (!file.isFile || !file.name.lowercase().endsWith(".xlsx")) return null
        return try {
            if (!Python.isStarted()) return null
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
