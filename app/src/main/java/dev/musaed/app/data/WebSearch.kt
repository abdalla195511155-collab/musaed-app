package dev.musaed.app.data

import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** One result the search returned, with the URL it came from. */
data class SearchHit(val title: String, val url: String, val snippet: String)

/** What a search answered, and which provider answered it. */
data class SearchAnswer(val provider: String, val hits: List<SearchHit>)

/**
 * Searching the web from inside a turn.
 *
 * No account and no key are needed: the default provider is DuckDuckGo's own HTML endpoint, which
 * answers a plain form post. A keyed provider is a drop-in behind the same call - the model sees one
 * tool and one result shape, so changing provider never changes the prompt or the chat.
 *
 * Every answer carries the URLs it read, because an answer that cannot be checked is not worth
 * more than the model's memory, and the whole point of searching is to be better than that. When
 * every provider refuses, the tool says so; it never falls back to answering from what the model
 * already knew.
 */
object WebSearch {

    const val SERVER = "musaed"
    const val TOOL = "web_search"

    /** How many results are returned to the model. */
    const val MAX_RESULTS = 5

    /** How much of a fetched page is handed over: enough to quote, not the whole document. */
    const val PAGE_CHARS = 2_500

    /** How many of the results are actually fetched and read. */
    const val PAGES_READ = 2

    const val READ_TOOL = "read_page"

    /** How much of one opened page the model gets: a research step reads for depth, not a snippet. */
    const val READ_CHARS = 6_000

    /**
     * Opening one page, not just the first two a search happened to read.
     *
     * A question that needs more than one source used to be one search deep: the tool fetched the
     * top two results and the model could not choose a different page. Reading a page by its URL
     * is what makes research a loop - search, read what matters, search again with what was
     * learned - instead of a single guess.
     */
    val readDeclaration = McpTool(
        name = READ_TOOL,
        description = "Open one page by its URL and read its text. Use it on the results that " +
            "matter after a web_search, then search again with what you learned when the first " +
            "results were not enough. Cite the URL of every page you rely on.",
        inputSchema = """{"type":"object","properties":{"url":{"type":"string","""" +
            """"description":"the full http or https address of the page"}},"required":["url"]}""",
        readOnly = true
    )

    fun qualifiedRead(): String = ToolBridge.qualified(SERVER, READ_TOOL)

    /**
     * The page's own text, or null when it could not be read.
     *
     * Only http and https are opened: a file path or another scheme is not a page, and the tool is
     * offered to a model that may have been handed a hostile URL in a search result.
     */
    fun readPage(url: String, client: OkHttpClient = http): String? = runCatching {
        val clean = url.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return null
        val request = Request.Builder().url(clean).header("User-Agent", AGENT).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val type = response.header("Content-Type").orEmpty()
            if (!type.contains("text/html") && !type.contains("text/plain")) return null
            val body = response.body?.string().orEmpty()
            pageText(body).take(READ_CHARS).takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    val declaration = McpTool(
        name = TOOL,
        description = "Search the web and read the top results. Returns each result's title, URL " +
            "and a snippet, plus the text of the first few pages, so an answer can be checked " +
            "against the source. Use it whenever the answer depends on something current, or on " +
            "a fact you are not sure of. Always cite the URLs it returns.",
        inputSchema = """{"type":"object","properties":{"query":{"type":"string",""" +
            """"description":"what to search for"}},"required":["query"]}""",
        readOnly = true
    )

    fun qualifiedName(): String = ToolBridge.qualified(SERVER, TOOL)

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /**
     * Runs the search the way the settings say, and falls back to the keyless provider when a key
     * is missing or refused. The provider that answered is part of the answer, so the turn can say
     * which one it was.
     */
    suspend fun search(
        query: String,
        provider: String,
        key: String,
        client: OkHttpClient = http
    ): SearchAnswer? = withContext(Dispatchers.IO) {
        val chosen = provider.lowercase()
        val attempts = buildList<Pair<String, suspend () -> List<SearchHit>>> {
            if (key.isNotBlank()) {
                when (chosen) {
                    "brave" -> add("brave" to { brave(query, key, client) })
                    "tavily" -> add("tavily" to { tavily(query, key, client) })
                    "google_cse", "google" -> add("google cse" to { googleCse(query, key, client) })
                }
            }
            add("duckduckgo" to { duckDuckGo(query, client) })
            add("duckduckgo lite" to { duckDuckGoLite(query, client) })
        }
        for ((name, call) in attempts) {
            // A provider that throws is a provider that refused: the next one gets the question.
            val hits = try {
                call()
            } catch (e: Exception) {
                emptyList()
            }
            if (hits.isNotEmpty()) return@withContext SearchAnswer(name, hits.take(MAX_RESULTS))
        }
        null
    }

    /** The tool's answer: the results, the pages that were read, and the provider that answered. */
    fun report(answer: SearchAnswer, pages: List<Pair<String, String>>): String = buildString {
        appendLine("search results from ${answer.provider}:")
        answer.hits.forEachIndexed { index, hit ->
            appendLine("${index + 1}. ${hit.title}")
            appendLine("   ${hit.url}")
            if (hit.snippet.isNotBlank()) appendLine("   ${hit.snippet}")
        }
        pages.forEach { (url, text) ->
            appendLine()
            appendLine("read from $url:")
            appendLine(text)
        }
    }

    /** What the user is told when every provider refused. */
    const val NOTHING_ANSWERED =
        "مفيش مزوّد بحث ردّ على السؤال ده دلوقتي، فمفيش مصادر أقدر أستند عليها. " +
            "مش هجاوب من ذاكرتي وأقول إنه بحث."

    // ---- providers -------------------------------------------------------------------------

    private fun duckDuckGo(query: String, client: OkHttpClient): List<SearchHit> {
        val body = FormBody.Builder().add("q", query).add("kl", "wt-wt").build()
        val request = Request.Builder()
            .url("https://html.duckduckgo.com/html/")
            .header("User-Agent", AGENT)
            .post(body)
            .build()
        val html = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            response.body?.string().orEmpty()
        }
        return parseDuckDuckGo(html)
    }

    private fun duckDuckGoLite(query: String, client: OkHttpClient): List<SearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder()
            .url("https://lite.duckduckgo.com/lite/?q=$encoded")
            .header("User-Agent", AGENT)
            .get()
            .build()
        val html = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            response.body?.string().orEmpty()
        }
        return parseDuckDuckGo(html)
    }

    private fun brave(query: String, key: String, client: OkHttpClient): List<SearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder()
            .url("https://api.search.brave.com/res/v1/web/search?q=$encoded&count=$MAX_RESULTS")
            .header("X-Subscription-Token", key)
            .header("Accept", "application/json")
            .get()
            .build()
        val body = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            response.body?.string().orEmpty()
        }
        val root = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(body)
                .let { it as kotlinx.serialization.json.JsonObject }
        }.getOrNull() ?: return emptyList()
        val results = root["web"]?.let { it as? kotlinx.serialization.json.JsonObject }
            ?.get("results") as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return results.mapNotNull { element ->
            val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val url = obj["url"]?.jsonText().orEmpty()
            if (url.isBlank()) return@mapNotNull null
            SearchHit(
                title = obj["title"]?.jsonText().orEmpty().ifBlank { url },
                url = url,
                snippet = obj["description"]?.jsonText().orEmpty()
            )
        }
    }

    private fun tavily(query: String, key: String, client: OkHttpClient): List<SearchHit> {
        val payload = """{"api_key":"$key","query":${quote(query)},"max_results":$MAX_RESULTS}"""
        val request = Request.Builder()
            .url("https://api.tavily.com/search")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        val body = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            response.body?.string().orEmpty()
        }
        val root = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(body)
                .let { it as kotlinx.serialization.json.JsonObject }
        }.getOrNull() ?: return emptyList()
        val results = root["results"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return results.mapNotNull { element ->
            val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val url = obj["url"]?.jsonText().orEmpty()
            if (url.isBlank()) return@mapNotNull null
            SearchHit(
                title = obj["title"]?.jsonText().orEmpty().ifBlank { url },
                url = url,
                snippet = obj["content"]?.jsonText().orEmpty()
            )
        }
    }

    private fun googleCse(query: String, key: String, client: OkHttpClient): List<SearchHit> {
        // A Google CSE key is written as "key:cx" in the settings field, so one field holds both.
        val (apiKey, cx) = if (key.contains(':')) key.substringBefore(':') to key.substringAfter(':')
        else key to ""
        if (cx.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder()
            .url("https://www.googleapis.com/customsearch/v1?key=$apiKey&cx=$cx&q=$encoded")
            .get()
            .build()
        val body = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            response.body?.string().orEmpty()
        }
        val root = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(body)
                .let { it as kotlinx.serialization.json.JsonObject }
        }.getOrNull() ?: return emptyList()
        val items = root["items"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return items.mapNotNull { element ->
            val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val url = obj["link"]?.jsonText().orEmpty()
            if (url.isBlank()) return@mapNotNull null
            SearchHit(
                title = obj["title"]?.jsonText().orEmpty().ifBlank { url },
                url = url,
                snippet = obj["snippet"]?.jsonText().orEmpty()
            )
        }
    }

    // ---- parsing ---------------------------------------------------------------------------

    /**
     * DuckDuckGo's HTML, both the full and the lite page, list each result as an anchor whose href
     * carries the target, either directly or inside a `uddg=` parameter. The snippet follows it.
     */
    fun parseDuckDuckGo(html: String): List<SearchHit> {
        if (html.isBlank()) return emptyList()
        val linkPattern = Regex(
            """<a[^>]+class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        val litePattern = Regex(
            """<a[^>]+class="result-link"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        val snippetPattern = Regex(
            """<a[^>]+class="[^"]*result__snippet[^"]*"[^>]*>(.*?)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        val snippets = snippetPattern.findAll(html).map { clean(it.groupValues[1]) }.toList()
        val matches = (linkPattern.findAll(html).toList() + litePattern.findAll(html).toList())
        return matches.mapIndexedNotNull { index, match ->
            val url = target(match.groupValues[1])
            if (url.isBlank()) return@mapIndexedNotNull null
            SearchHit(
                title = clean(match.groupValues[2]).ifBlank { url },
                url = url,
                snippet = snippets.getOrElse(index) { "" }
            )
        }.distinctBy { it.url }
    }

    /** The real target of a DuckDuckGo link, which wraps it in a redirect with `uddg=`. */
    private fun target(href: String): String {
        val decoded = href.replace("&amp;", "&")
        val match = Regex("""[?&]uddg=([^&]+)""").find(decoded)
        val raw = match?.groupValues?.get(1) ?: decoded
        return runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
    }

    /** Text of a page, trimmed to what a turn can afford to read. */
    fun pageText(html: String): String {
        val withoutScripts = html
            .replace(Regex("""(?is)<script.*?</script>"""), " ")
            .replace(Regex("""(?is)<style.*?</style>"""), " ")
            .replace(Regex("""(?is)<noscript.*?</noscript>"""), " ")
        val text = withoutScripts
            .replace(Regex("""(?i)<br\s*/?>"""), "\n")
            .replace(Regex("""(?i)</p>"""), "\n\n")
            .replace(Regex("""<[^>]+>"""), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
        return text.lineSequence()
            .map { it.replace(Regex("""[ \t]+"""), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .take(PAGE_CHARS)
    }

    /** Fetches one page's readable text, or null when it cannot be read. */
    fun fetchPage(url: String, client: OkHttpClient = http): String? = runCatching {
        val request = Request.Builder().url(url).header("User-Agent", AGENT).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val type = response.header("Content-Type").orEmpty()
            if (!type.contains("text/html") && !type.contains("text/plain")) return null
            val body = response.body?.string().orEmpty()
            pageText(body).takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    private fun clean(fragment: String): String = fragment
        .replace(Regex("""<[^>]+>"""), " ")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#x27;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("""\s+"""), " ")
        .trim()

    private fun quote(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun kotlinx.serialization.json.JsonElement.jsonText(): String =
        (this as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()

    private const val AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Mobile Safari/537.36"
}
