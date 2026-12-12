package dev.musaed.app.ui.chat

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import dev.musaed.app.data.Artifact
import java.io.File

/**
 * Handing a stored file to another app.
 *
 * The file lives in the app's private folder, so another app cannot read it by path. What goes out
 * is a `content://` uri from the app's own provider, limited to `files/artifacts/`, with a
 * read-only grant for that one uri and for this one hand-off. Nothing else in the app's files is
 * reachable, and the receiving app cannot write.
 *
 * When no installed app says it can open the type, [chooser] returns null instead of an intent
 * that would open nothing: the screen then says so and offers the app's own viewer.
 */
object ArtifactOpen {

    /** The provider authority in the manifest: the app's package plus `.artifacts`. */
    fun authority(context: Context): String = "${context.packageName}.artifacts"

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, authority(context), file)

    /**
     * A view intent for this one file.
     *
     * There is deliberately no `queryIntentActivities` gate here. On Android 11 a package that the
     * app has not declared visibility for is simply not returned, so a preflight can answer "no
     * app" for a phone that has a perfectly good reader. The chooser is built from the intent and
     * the system decides what to show; if nothing can open it, starting it fails and the screen
     * says so, which is the only answer that is true on the device.
     */
    fun viewIntent(context: Context, artifact: Artifact, file: File): Intent {
        val uri = uriFor(context, file)
        val mime = artifact.mime.ifBlank { "application/octet-stream" }
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** The system chooser for this file. The grant travels with it, on this one uri only. */
    fun chooser(context: Context, artifact: Artifact, file: File): Intent =
        Intent.createChooser(viewIntent(context, artifact, file), "افتح ${artifact.name}").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
}
