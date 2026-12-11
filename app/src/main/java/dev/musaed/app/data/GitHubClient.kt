package dev.musaed.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

data class RepoRef(val owner: String, val name: String) {
    val fullName: String get() = "$owner/$name"
}

data class RepoInfo(
    val fullName: String,
    val description: String?,
    val defaultBranch: String,
    val stars: Int,
    val language: String?,
    val isPrivate: Boolean
)

data class RepoEntry(val name: String, val path: String, val isDir: Boolean, val size: Int)

data class FileBlob(val path: String, val text: String, val size: Int, val isBinary: Boolean)

/** One entry of the repository tree at a pinned commit, as the trees API returns it. */
data class TreeEntry(
    val path: String,
    val size: Long,
    val sha: String,
    val isDir: Boolean
)

class GitHubException(message: String) : Exception(message)

/**
 * Read-only GitHub REST client for public repositories (a token in Settings raises the
 * rate limit and unlocks private repos the token can read).
 *
 * Only GET requests are issued: browsing never writes to GitHub.
 */
class GitHubClient(
    private val tokenProvider: () -> String = { "" },
    private val apiBase: String = "https://api.github.com"
) {

    private val json = Json { ignoreUnknownKeys = true }

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** Accepts "owner/repo", a github.com URL, or an "owner/repo/tree/branch/path" URL. */
    fun parseRepoInput(input: String): RepoRef? {
        val cleaned = input.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
            .removePrefix("github.com/")
            .trim('/')
        if (cleaned.isBlank()) return null
        val parts = cleaned.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        val owner = parts[0]
        val name = parts[1].removeSuffix(".git")
        if (owner.isBlank() || name.isBlank()) return null
        return RepoRef(owner, name)
    }

    suspend fun repo(ref: RepoRef): RepoInfo = withContext(Dispatchers.IO) {
        val obj = getObject("$apiBase/repos/${ref.owner}/${ref.name}")
        RepoInfo(
            fullName = obj["full_name"]?.jsonPrimitive?.content ?: ref.fullName,
            description = obj["description"]?.jsonPrimitive?.contentOrNullSafe(),
            defaultBranch = obj["default_branch"]?.jsonPrimitive?.contentOrNullSafe() ?: "main",
            stars = obj["stargazers_count"]?.jsonPrimitive?.intOrNull ?: 0,
            language = obj["language"]?.jsonPrimitive?.contentOrNullSafe(),
            isPrivate = obj["private"]?.jsonPrimitive?.booleanOrNull ?: false
        )
    }

    /** The commit the default branch points at right now, so an install can be pinned to it. */
    suspend fun headCommit(ref: RepoRef, branch: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = java.net.URLEncoder.encode(branch, "UTF-8")
            getObject("$apiBase/repos/${ref.owner}/${ref.name}/commits/$encoded")["sha"]
                ?.jsonPrimitive?.content
        }.getOrNull()
    }

    /**
     * The commit a branch, tag or short SHA points at, so an import can be pinned to it.
     * Returns null when the ref does not exist, which is a different failure from a network one.
     */
    suspend fun resolveCommit(ref: RepoRef, refspec: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = java.net.URLEncoder.encode(refspec, "UTF-8")
            getObject("$apiBase/repos/${ref.owner}/${ref.name}/commits/$encoded")["sha"]
                ?.jsonPrimitive?.content
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    /**
     * The whole tree at one commit in a single call. A truncated tree is refused rather than
     * imported half-read: what the review screen shows has to be everything that would be written.
     */
    suspend fun tree(ref: RepoRef, commit: String): List<TreeEntry> = withContext(Dispatchers.IO) {
        val encoded = java.net.URLEncoder.encode(commit, "UTF-8")
        val obj = getObject("$apiBase/repos/${ref.owner}/${ref.name}/git/trees/$encoded?recursive=1")
        if (obj["truncated"]?.jsonPrimitive?.booleanOrNull == true) {
            throw GitHubException("The repository tree is too large to read")
        }
        val array = obj["tree"] as? JsonArray
            ?: throw GitHubException("GitHub returned no tree for this repository")
        array.mapNotNull { it as? JsonObject }.mapNotNull { entry ->
            val path = entry["path"]?.jsonPrimitive?.content ?: return@mapNotNull null
            TreeEntry(
                path = path,
                size = entry["size"]?.jsonPrimitive?.intOrNull?.toLong() ?: 0L,
                sha = entry["sha"]?.jsonPrimitive?.content.orEmpty(),
                isDir = entry["type"]?.jsonPrimitive?.content == "tree"
            )
        }
    }

    suspend fun entries(ref: RepoRef, path: String, branch: String): List<RepoEntry> =
        withContext(Dispatchers.IO) {
            val encodedPath = path.split('/').filter { it.isNotBlank() }
                .joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8") }
            val url = "$apiBase/repos/${ref.owner}/${ref.name}/contents/$encodedPath" +
                "?ref=" + java.net.URLEncoder.encode(branch, "UTF-8")
            val element = get(url)
            val array = element as? JsonArray
                ?: throw GitHubException("This path is a file, not a folder")
            array.mapNotNull { it as? JsonObject }
                .map { entry ->
                    RepoEntry(
                        name = entry["name"]?.jsonPrimitive?.content ?: "",
                        path = entry["path"]?.jsonPrimitive?.content ?: "",
                        isDir = entry["type"]?.jsonPrimitive?.content == "dir",
                        size = entry["size"]?.jsonPrimitive?.intOrNull ?: 0
                    )
                }
                .sortedWith(compareByDescending<RepoEntry> { it.isDir }.thenBy { it.name.lowercase() })
        }

    suspend fun file(ref: RepoRef, path: String, branch: String): FileBlob =
        withContext(Dispatchers.IO) {
            val encodedPath = path.split('/').filter { it.isNotBlank() }
                .joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8") }
            val url = "$apiBase/repos/${ref.owner}/${ref.name}/contents/$encodedPath" +
                "?ref=" + java.net.URLEncoder.encode(branch, "UTF-8")
            val obj = getObject(url)
            val size = obj["size"]?.jsonPrimitive?.intOrNull ?: 0
            if (size > MAX_PREVIEW_BYTES) {
                return@withContext FileBlob(
                    path = path,
                    text = "This file is ${size / 1024} KB. The app previews files up to " +
                        "${MAX_PREVIEW_BYTES / 1024} KB.\n\nOpen it on github.com to read the rest.",
                    size = size,
                    isBinary = false
                )
            }
            val encoding = obj["encoding"]?.jsonPrimitive?.contentOrNullSafe()
            val content = obj["content"]?.jsonPrimitive?.contentOrNullSafe()
            if (encoding != "base64" || content == null) {
                throw GitHubException("GitHub returned no content for this file")
            }
            val bytes = java.util.Base64.getMimeDecoder().decode(content)
            val binary = bytes.take(4096).any { it == 0.toByte() }
            val text = if (binary) "Binary file (${bytes.size} bytes) - no preview."
            else String(bytes, Charsets.UTF_8)
            FileBlob(path = path, text = text, size = size, isBinary = binary)
        }

    private fun getObject(url: String): JsonObject = get(url) as? JsonObject
        ?: throw GitHubException("Unexpected GitHub response")

    private fun get(url: String): kotlinx.serialization.json.JsonElement {
        val builder = Request.Builder()
            .url(url)
            .addHeader("Accept", "application/vnd.github+json")
            .addHeader("X-GitHub-Api-Version", "2022-11-28")
            .addHeader("User-Agent", "Musaed-Android")
        val token = tokenProvider().trim()
        if (token.isNotEmpty()) builder.addHeader("Authorization", "Bearer $token")

        val response = try {
            http.newCall(builder.get().build()).execute()
        } catch (e: IOException) {
            throw GitHubException("Network error: ${e.message ?: "unreachable"}")
        }

        response.use { resp ->
            val body = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
            if (!resp.isSuccessful) {
                val apiMessage = runCatching {
                    json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.content
                }.getOrNull()
                val hint = when (resp.code) {
                    404 -> "Repository or path not found (is it public?)"
                    403 -> "GitHub rate limit hit - add a token in Settings"
                    401 -> "GitHub token rejected"
                    else -> "GitHub error ${resp.code}"
                }
                throw GitHubException(if (apiMessage.isNullOrBlank()) hint else "$hint: $apiMessage")
            }
            return runCatching { json.parseToJsonElement(body) }
                .getOrElse { throw GitHubException("Could not read GitHub response") }
        }
    }

    private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? =
        if (this is kotlinx.serialization.json.JsonNull) null else content

    private companion object {
        const val MAX_PREVIEW_BYTES = 512 * 1024
    }
}
