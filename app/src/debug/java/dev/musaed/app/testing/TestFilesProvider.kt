package dev.musaed.app.testing

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

/**
 * Debug-only stand-in for the system picker: the instrumented tests register bytes here and get
 * back a `content://` URI that reports a display name, a type the caller can lie about, and a
 * stream. Nothing about a file path is visible to the app, which is the point.
 *
 * Lives in the debug source set, so it is not in a release build.
 */
class TestFilesProvider : ContentProvider() {

    private data class FakeFile(val name: String, val mime: String, val bytes: ByteArray)

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val file = files[uri.lastPathSegment] ?: return null
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply { addRow(arrayOf<Any>(file.name, file.bytes.size.toLong())) }
    }

    override fun getType(uri: Uri): String? = files[uri.lastPathSegment]?.mime

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val file = files[uri.lastPathSegment] ?: return null
        val target = File(context!!.cacheDir, "test-file-" + uri.lastPathSegment)
        if (mode.contains("w")) {
            // Stands in for the destination the system picker returns when the user saves a file.
            return ParcelFileDescriptor.open(
                target,
                ParcelFileDescriptor.MODE_READ_WRITE or
                    ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_TRUNCATE
            )
        }
        target.writeBytes(file.bytes)
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        private const val AUTHORITY = "dev.musaed.app.testfiles"

        private val files = LinkedHashMap<String, FakeFile>()

        /** Registers bytes under [key] and returns the URI the app will be handed. */
        fun publish(key: String, name: String, mime: String, bytes: ByteArray): Uri {
            files[key] = FakeFile(name, mime, bytes)
            return Uri.parse("content://$AUTHORITY/$key")
        }

        fun reset() = files.clear()

        /** What was written to a URI opened for writing, read back for the assertions. */
        fun written(context: android.content.Context, key: String): ByteArray? {
            val file = File(context.cacheDir, "test-file-$key")
            return if (file.isFile) file.readBytes() else null
        }
    }
}
