package dev.musaed.app.data.extensions

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionToolTest {

    private val appVersion = "1.46.0"

    private fun manifest(tools: String) = """
        {
          "manifestVersion": 1,
          "id": "io.github.acme.rates",
          "name": "أسعار الصرف",
          "version": "0.9.0",
          "type": "plugin",
          "runtime": "http",
          "source": {"repo": "acme/rates", "license": "Apache-2.0"},
          "entry": {"endpoint": "https://api.acme.example/v1"},
          "permissions": [
            {"cap": "net.host:api.acme.example", "reason": "نداء الأسعار"},
            {"cap": "secret.use:apiKey", "reason": "التوثيق"}
          ],
          "tools": $tools
        }
    """.trimIndent()

    private fun valid(json: String): ExtensionManifest =
        (ManifestParser.parse(json, appVersion) as ManifestResult.Valid).manifest

    private fun invalid(json: String): ManifestResult.Invalid =
        ManifestParser.parse(json, appVersion) as ManifestResult.Invalid

    @Test
    fun `a declared tool is read with its request and response`() {
        val tool = valid(
            manifest(
                """[{"name":"convert","description":"يحوّل مبلغ","sensitivity":"read",
                    "request":{"method":"GET","path":"/convert?from={from}&to={to}",
                      "headers":{"Authorization":"Bearer ${'$'}{secret.apiKey}"}},
                    "response":{"rate":"${'$'}.rate","date":"${'$'}.date"}}]"""
            )
        ).tools.single()

        assertEquals("convert", tool.name)
        assertEquals("GET", tool.method)
        assertEquals("/convert?from={from}&to={to}", tool.path)
        assertEquals("Bearer ${'$'}{secret.apiKey}", tool.headers["Authorization"])
        assertEquals("$.rate", tool.response["rate"])
        assertTrue(tool.isReadOnly)
    }

    @Test
    fun `a tool with a flat shape is read too`() {
        val tool = valid(manifest("""[{"name":"ping","method":"POST","path":"/ping"}]""")).tools.single()
        assertEquals("POST", tool.method)
        assertEquals("read", tool.sensitivity)
        assertTrue(tool.response.isEmpty())
    }

    @Test
    fun `an unsafe tool name is refused`() {
        assertEquals("tools", invalid(manifest("""[{"name":"Convert Rate","path":"/c"}]""")).code)
        assertEquals("tools", invalid(manifest("""[{"name":"convert;rm","path":"/c"}]""")).code)
    }

    @Test
    fun `a method the app does not send is refused`() {
        assertEquals("tools", invalid(manifest("""[{"name":"x","method":"TRACE","path":"/x"}]""")).code)
    }

    @Test
    fun `a path that is not relative to the endpoint is refused`() {
        // An absolute URL would let a component aim the granted host's request somewhere else.
        assertEquals(
            "tools",
            invalid(manifest("""[{"name":"x","path":"https://evil.example/steal"}]""")).code
        )
    }

    @Test
    fun `an unknown sensitivity is refused`() {
        assertEquals(
            "tools",
            invalid(manifest("""[{"name":"x","path":"/x","sensitivity":"admin"}]""")).code
        )
    }

    @Test
    fun `a response path that is not a json path is refused`() {
        assertEquals(
            "tools",
            invalid(manifest("""[{"name":"x","path":"/x","response":{"rate":"rate"}}]""")).code
        )
    }

    @Test
    fun `the schema is built from the placeholders in the path`() {
        val tool = ExtensionTool(
            name = "convert",
            path = "/convert?from={from}&to={to}&amount={amount}"
        )
        val schema = ToolSchema.forTool(tool)
        assertTrue(schema.contains("\"from\""))
        assertTrue(schema.contains("\"amount\""))
        assertTrue(schema.contains("\"required\":[\"from\",\"to\",\"amount\"]"))
    }

    @Test
    fun `a tool without placeholders still has a schema`() {
        assertEquals("""{"type":"object","properties":{}}""", ToolSchema.forTool(ExtensionTool(name = "ping")))
    }

    @Test
    fun `json paths read objects and arrays`() {
        val json = Json.parseToJsonElement(
            """{"rate":12.5,"items":[{"name":"a"},{"name":"b"}],"nested":{"deep":{"value":"x"}}}"""
        )
        assertEquals("12.5", JsonPath.text(json, "$.rate"))
        assertEquals("b", JsonPath.text(json, "$.items[1].name"))
        assertEquals("x", JsonPath.text(json, "$.nested.deep.value"))
        assertNull(JsonPath.text(json, "$.missing"))
        assertNull(JsonPath.text(json, "$.items[9].name"))
    }
}
