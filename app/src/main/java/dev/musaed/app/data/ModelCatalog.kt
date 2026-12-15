package dev.musaed.app.data

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/** One model a key can be pointed at. [contextLength] is null when nobody published one. */
data class CatalogModel(
    val id: String,
    val name: String,
    val contextLength: Int? = null
)

/**
 * The models a key can actually call.
 *
 * Two sources, in this order: the provider's own `GET /models`, which is the only thing that knows
 * what this key reaches today, and a list bundled with the app for when that call cannot be made
 * (no network, a provider that does not serve the endpoint, a key that is not valid yet). The
 * bundled list is what the app shipped with, so a stale entry is possible; the live answer always
 * wins when it arrives.
 */
object ModelCatalog {

    private val json = Json { ignoreUnknownKeys = true }

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /**
     * NVIDIA's chat models, verbatim from `GET https://integrate.api.nvidia.com/v1/models` on
     * 15 Dec 2026 with the owner's key. Embedding, safety, guard and retrieval models are left out:
     * they are served by the same key but cannot answer a chat turn.
     */
    private val nvidia: List<CatalogModel> = listOf(
        "nvidia/nemotron-3-ultra-550b-a55b",
        "nvidia/nemotron-3.5-super-vl-120b-a12b",
        "nvidia/nemotron-3.5-lightning-30b-a3b",
        "nvidia/nemotron-3.5-bolt-e4b",
        "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning",
        "nvidia/cosmos-reason2-8b",
        "qwen/qwen4-35b-a3b"
    ).map { CatalogModel(id = it, name = readable(it)) }

    private val anthropic: List<CatalogModel> = listOf(
        "claude-sonnet-4-5",
        "claude-opus-4-1",
        "claude-haiku-4-5"
    ).map { CatalogModel(id = it, name = readable(it)) }

    /** `nvidia/nemotron-3.5-super-vl-120b-a12b` reads as `nemotron 3.5 super vl 120b a12b`. */
    fun readable(id: String): String =
        id.substringAfterLast('/').replace('-', ' ').replace('_', ' ').trim()

    /** True for a model that can hold a conversation; the rest of a catalogue cannot. */
    fun isChatModel(id: String): Boolean {
        val lower = id.lowercase()
        return listOf(
            "embed", "safety", "guard", "rerank", "retrieval", "topic-control", "clip",
            // Served by the same key, and none of them answers a chat turn: a calibration model,
            // a detector, and the speech ones.
            "calibration", "detector", "asr", "tts", "whisper"
        ).none { lower.contains(it) }
    }

    /**
     * What the app can show before or without a live answer.
     *
     * Keyed on the endpoint, not on the label: a key whose base URL is NVIDIA's gets NVIDIA's list,
     * whether the person called it "NVIDIA" or anything else.
     */
    fun bundled(provider: Provider, baseUrl: String): List<CatalogModel> = when {
        baseUrl.contains("nvidia.com", ignoreCase = true) -> nvidia
        provider == Provider.ANTHROPIC || baseUrl.contains("anthropic.com", ignoreCase = true) -> anthropic
        else -> emptyList()
    }

    /**
     * The company an endpoint belongs to, which is what the list is grouped by: a key is one
     * company's key, and the sheet shows that company's models and nobody else's.
     */
    fun vendorOf(baseUrl: String): String? = when {
        baseUrl.contains("nvidia.com", ignoreCase = true) -> "nvidia"
        baseUrl.contains("anthropic.com", ignoreCase = true) -> "anthropic"
        else -> null
    }

    /**
     * What this key reaches right now, from the provider itself. Empty when the call fails, which
     * is not an error the caller has to show: the bundled list is already on screen.
     *
     * One endpoint serves several companies' models, so the answer is narrowed to the endpoint's
     * own company: an NVIDIA key lists NVIDIA models, never the other vendors sharing the host.
     */
    suspend fun live(key: ApiKey): List<CatalogModel> = withContext(Dispatchers.IO) {
        if (key.apiKey.isBlank() || key.baseUrl.isBlank()) return@withContext emptyList()
        val url = key.baseUrl.trimEnd('/') + "/models"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${key.apiKey}")
            .header("Accept", "application/json")
            .get()
            .build()
        runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                val body = response.body?.string().orEmpty()
                val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray
                    ?: return@use emptyList()
                val vendor = vendorOf(key.baseUrl)
                data.mapNotNull { element ->
                    val id = runCatching { element.jsonObject["id"]?.jsonPrimitive?.content }
                        .getOrNull() ?: return@mapNotNull null
                    if (id.isBlank() || !isChatModel(id)) return@mapNotNull null
                    if (vendor != null && vendor != "anthropic" && !id.startsWith("$vendor/")) {
                        return@mapNotNull null
                    }
                    CatalogModel(id = id, name = readable(id))
                }
            }
        }.getOrDefault(emptyList())
    }
}
