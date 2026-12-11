package dev.musaed.app.data.extensions

import kotlinx.serialization.Serializable

/**
 * A capability a component asks for, with the reason its author gave.
 *
 * The reason is the author's words; the meaning is the app's, so the review screen can say what
 * the capability actually reaches instead of repeating a claim.
 */
@Serializable
data class ExtensionPermission(
    val cap: String,
    val reason: String = "",
    val scope: String = ""
)

/**
 * The closed list of capabilities the app understands. A manifest asking for anything else is
 * refused rather than installed with a permission nobody can explain.
 */
object Capabilities {

    const val FS_READ_PROJECT = "fs.read.project"
    const val FS_WRITE_PROJECT = "fs.write.project"
    const val FS_READ_ATTACHMENTS = "fs.read.attachments"
    const val AI_CALL = "ai.call"

    const val NET_PREFIX = "net.host:"
    const val SECRET_PREFIX = "secret.use:"
    const val TOOL_PREFIX = "tool.call:"

    private val EXACT = setOf(FS_READ_PROJECT, FS_WRITE_PROJECT, FS_READ_ATTACHMENTS, AI_CALL)

    fun isKnown(cap: String): Boolean {
        val trimmed = cap.trim()
        if (trimmed in EXACT) return true
        for (prefix in listOf(NET_PREFIX, SECRET_PREFIX, TOOL_PREFIX)) {
            if (trimmed.startsWith(prefix) && trimmed.length > prefix.length) return true
        }
        return false
    }

    /** What the capability reaches, in Arabic, in the app's own words. */
    fun meaning(cap: String): String {
        val trimmed = cap.trim()
        return when {
            trimmed == FS_READ_PROJECT -> "يقرا الملفات اللي في مشاريعك"
            trimmed == FS_WRITE_PROJECT -> "يكتب أو يعدّل ملفات في مشاريعك"
            trimmed == FS_READ_ATTACHMENTS -> "يقرا المرفقات اللي تبعتها في المحادثة"
            trimmed == AI_CALL -> "يبعت طلب للموديل، وده بيستهلك من رصيد مفتاحك"
            trimmed.startsWith(NET_PREFIX) ->
                "يتصل بسيرفر ${trimmed.removePrefix(NET_PREFIX)} على النت"

            trimmed.startsWith(SECRET_PREFIX) ->
                "يستخدم السر المحفوظ باسم ${trimmed.removePrefix(SECRET_PREFIX)} من غير ما يظهرله"

            trimmed.startsWith(TOOL_PREFIX) ->
                "ينادي أداة تانية اسمها ${trimmed.removePrefix(TOOL_PREFIX)}"

            else -> "قدرة مش معروفة للتطبيق"
        }
    }

    /** Writing, network, secrets and other tools are the ones asked about one by one. */
    fun isSensitive(cap: String): Boolean {
        val trimmed = cap.trim()
        return trimmed == FS_WRITE_PROJECT ||
            trimmed.startsWith(NET_PREFIX) ||
            trimmed.startsWith(SECRET_PREFIX) ||
            trimmed.startsWith(TOOL_PREFIX)
    }

    fun hostCap(host: String): String = NET_PREFIX + host.trim().lowercase()

    /**
     * Kept, not called: this is the only place that builds a secret capability string, and a
     * secret capability is a permission a plugin declares and the app records. Nothing calls it
     * today - grants are read and checked through [SECRET_PREFIX] directly - but it is the
     * builder a future grant path would use, and removing a permission-shaped helper on a caller
     * count alone is exactly what the owner ruled out.
     */
    fun secretCap(name: String): String = SECRET_PREFIX + name.trim()
}
