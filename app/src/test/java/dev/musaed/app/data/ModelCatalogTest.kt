package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The list a key's model is chosen from.
 *
 * The ids here are the ones NVIDIA's endpoint actually served to the owner's key on 15 Dec 2026;
 * the bundled list is what the sheet shows when the live call cannot be made, so a mistake in it
 * is a model the user can pick and then cannot call.
 */
class ModelCatalogTest {

    @Test
    fun `a model id reads as a name`() {
        assertEquals(
            "nemotron 3.5 super vl 120b a12b",
            ModelCatalog.readable("nvidia/nemotron-3.5-super-vl-120b-a12b")
        )
        assertEquals("claude sonnet 4 5", ModelCatalog.readable("claude-sonnet-4-5"))
    }

    @Test
    fun `a catalogue entry that cannot hold a conversation is left out`() {
        assertTrue(ModelCatalog.isChatModel("nvidia/nemotron-3-ultra-550b-a55b"))
        assertFalse(ModelCatalog.isChatModel("nvidia/nemotron-3.5-embed-1b"))
        assertFalse(ModelCatalog.isChatModel("nvidia/nemotron-3.5-content-safety"))
        assertFalse(ModelCatalog.isChatModel("nvidia/llama-3.1-nemotron-safety-guard-8b-v3"))
        assertFalse(ModelCatalog.isChatModel("nvidia/llama-3.2-nv-embedqa-1b-v1"))
    }

    @Test
    fun `the bundled list follows the endpoint, not the label the user gave it`() {
        val nvidia = ModelCatalog.bundled(Provider.OPENAI, "https://integrate.api.nvidia.com/v1")
        assertTrue("the endpoint's own models are offered", nvidia.any { it.id == "nvidia/nemotron-3-ultra-550b-a55b" })
        assertTrue("and nothing that cannot answer", nvidia.none { !ModelCatalog.isChatModel(it.id) })

        val anthropic = ModelCatalog.bundled(Provider.ANTHROPIC, "https://api.anthropic.com")
        assertTrue(anthropic.isNotEmpty())

        assertTrue(
            "an endpoint nobody bundled a list for offers nothing rather than a wrong guess",
            ModelCatalog.bundled(Provider.OPENAI, "https://example.invalid/v1").isEmpty()
        )
    }
}
