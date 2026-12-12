package dev.musaed.app.data.extensions

/**
 * A GitHub repository, plus the optional branch/tag/commit and the optional folder inside it.
 *
 * The same shape the design document asks for in step 1 of the import lifecycle: everything is
 * parsed locally from the text, and only then is one call made to check the repository exists.
 */
data class ExtensionSource(
    val owner: String,
    val repo: String,
    val ref: String = "",
    val path: String = ""
) {
    val fullName: String get() = "$owner/$repo"

    /** Stable identity of one component inside a repository: the repo plus the folder. */
    val componentId: String
        get() = if (path.isBlank()) fullName.lowercase() else "${fullName.lowercase()}/$path"

    fun display(): String = if (path.isBlank()) fullName else "$fullName/$path"
}

/** A plugin named with the repository that publishes it: `plugin@owner/repo`. */
data class PluginSpec(val plugin: String, val source: ExtensionSource)

/** A refused or failed import, already worded for the screen. */
class ExtensionException(message: String) : Exception(message)

/**
 * Parses what the user pastes. Deliberately strict: a link is untrusted text, and everything
 * that follows (which repo is read, which files are stored) is decided here.
 *
 * Accepted:
 *   owner/repo
 *   owner/repo/sub/folder
 *   https://github.com/owner/repo
 *   https://github.com/owner/repo/tree/main/skills/bank-reconcile
 *   https://github.com/owner/repo/blob/v1.2.0/SKILL.md
 *
 * Refused: any other host, a host that only looks like GitHub, user info (`@`), SSH form,
 * query strings, fragments, percent-encoded paths, control characters, `.`/`..` segments.
 */
object ExtensionUrl {

    private const val MAX_INPUT = 400
    private val OWNER = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})$")
    private val REPO = Regex("^[A-Za-z0-9._-]{1,100}$")
    private val REF = Regex("^[A-Za-z0-9._-]{1,200}$")

    /**
     * `plugin@owner/repo`: the install unit Claude uses, with the marketplace named as its
     * repository.
     *
     * Claude writes it as `plugin@marketplace` because it keeps a list of marketplaces it added.
     * This app has no such list - the only thing it can reach is a repository - so the marketplace
     * half is the repository, and the plugin half is resolved against that repository's catalog.
     * Anything else (a link, a bare repo, a name with no repository) is not this form.
     */
    fun parsePluginSpec(input: String): PluginSpec? {
        val raw = input.trim()
        if (raw.isEmpty() || raw.contains("://")) return null
        val at = raw.indexOf('@')
        if (at <= 0 || at != raw.lastIndexOf('@')) return null
        val plugin = raw.substring(0, at).trim()
        val repo = raw.substring(at + 1).trim()
        if (plugin.isEmpty() || repo.isEmpty()) return null
        if (!PLUGIN_NAME.matches(plugin)) return null
        val source = parse(repo) ?: return null
        // The repository half names where the plugin lives, not a folder inside it.
        if (source.path.isNotEmpty()) return null
        return PluginSpec(plugin = plugin, source = source)
    }

    private val PLUGIN_NAME = Regex("^[A-Za-z0-9._-]{1,100}$")

    fun parse(input: String): ExtensionSource? = runCatching { parseOrThrow(input) }.getOrNull()

    fun parseOrThrow(input: String): ExtensionSource {
        val raw = input.trim()
        if (raw.isEmpty()) throw ExtensionException("الصق لينك ريبو GitHub الأول.")
        if (raw.length > MAX_INPUT) throw ExtensionException("اللينك طويل أوي. اتأكد إنك لصقت اللينك الصح.")
        if (raw.any { it.code < 32 || it.code == 127 }) throw ExtensionException("اللينك فيه حروف مش مسموحة.")
        if (raw.contains(' ')) throw ExtensionException("اللينك فيه مسافة. شيلها وجرّب تاني.")

        val body = when {
            raw.startsWith("https://", ignoreCase = true) -> raw.substring(8)
            raw.startsWith("http://", ignoreCase = true) -> raw.substring(7)
            raw.contains("://") -> throw ExtensionException("اللينك لازم يبدأ بـ https:// أو يكون owner/repo.")
            else -> raw
        }

        // User info is how a link lies about its host: github.com@evil.example reads as GitHub.
        if (body.contains('@')) {
            throw ExtensionException("اللينك فيه @ (يوزر أو SSH). هات لينك https://github.com/owner/repo.")
        }
        if (body.contains('?')) throw ExtensionException("شيل الجزء اللي بعد ? من اللينك.")
        if (body.contains('#')) throw ExtensionException("شيل الجزء اللي بعد # من اللينك.")
        if (body.contains('%')) throw ExtensionException("اللينك فيه ترميز %. هات اللينك زي ما هو من المتصفح.")
        if (body.contains('\\')) throw ExtensionException("اللينك فيه \\ ومش مسموح.")

        val segments = body.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) throw ExtensionException("اللينك فاضي. الصق owner/repo أو لينك GitHub.")

        val looksLikeHost = segments[0].contains('.')
        val parts: List<String> = if (looksLikeHost) {
            val host = segments[0]
            if (!host.equals("github.com", true) && !host.equals("www.github.com", true)) {
                throw ExtensionException("الاستيراد من github.com بس. اللينك ده مش GitHub.")
            }
            segments.drop(1)
        } else {
            segments
        }

        if (parts.size < 2) throw ExtensionException("اللينك لازم يكون owner/repo أو لينك ريبو كامل.")
        val owner = parts[0]
        val repo = parts[1].removeSuffix(".git")
        if (!OWNER.matches(owner)) throw ExtensionException("اسم المالك \"$owner\" مش صالح.")
        if (!REPO.matches(repo) || repo == "." || repo == "..") {
            throw ExtensionException("اسم الريبو \"$repo\" مش صالح.")
        }

        var ref = ""
        var path = ""
        if (parts.size > 2) {
            val marker = parts[2]
            if (marker.equals("tree", true) || marker.equals("blob", true)) {
                if (parts.size < 4) throw ExtensionException("لينك الفرع ناقص: اكتب الفرع بعد tree.")
                ref = parts[3]
                path = parts.drop(4).joinToString("/")
                if (!REF.matches(ref) || ref.contains("..")) {
                    throw ExtensionException("اسم الفرع \"$ref\" مش صالح.")
                }
            } else {
                path = parts.drop(2).joinToString("/")
            }
        }

        if (path.isNotEmpty() && !validPath(path)) {
            throw ExtensionException("المسار جوه الريبو مش سليم. شيل أي .. أو \\ منه.")
        }

        return ExtensionSource(owner = owner, repo = repo, ref = ref, path = path)
    }

    /** A path inside the repo: relative, no empty or dot segments, printable characters only. */
    fun validPath(path: String): Boolean {
        if (path.isBlank() || path.length > 300) return false
        if (path.startsWith("/") || path.contains('\\')) return false
        if (path.any { it.code < 32 || it.code == 127 }) return false
        val parts = path.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return false
        return true
    }
}
