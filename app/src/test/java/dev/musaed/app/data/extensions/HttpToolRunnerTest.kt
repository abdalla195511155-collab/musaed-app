package dev.musaed.app.data.extensions

import dev.musaed.app.data.ToolBridge
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The runner that sends a plugin's declared request. These tests hit a local mock server, never
 * the network, and pin the three things that must hold before a request leaves the device.
 */
class HttpToolRunnerTest {

    private lateinit var server: MockWebServer
    private lateinit var runner: HttpToolRunner

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        runner = HttpToolRunner(secrets = { name -> if (name == "apiKey") "s3cret" else null })
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun host() = server.url("/").host

    private fun record(
        endpoint: String = server.url("/v1").toString(),
        granted: List<String> = listOf(Capabilities.hostCap(host())),
        tools: List<ExtensionTool> = emptyList(),
        enabled: Boolean = true
    ) = InstallRecord(
        id = "io.github.acme.rates",
        name = "أسعار الصرف",
        type = "plugin",
        runtime = "http",
        source = "acme/rates",
        commit = "3ad0c1e",
        enabled = enabled,
        endpoint = endpoint,
        tools = tools,
        granted = granted,
        permissions = listOf(ExtensionPermission("net.host:${host()}", "نداء"))
    )

    private fun args(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    @Test
    fun `a declared GET is sent with its arguments and shaped by its response fields`() = runBlocking {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"rate":48.2,"date":"2026-12-11","extra":"ignored"}""")
        )
        val tool = ExtensionTool(
            name = "convert",
            method = "GET",
            path = "/convert?from={from}&to={to}",
            response = mapOf("rate" to "$.rate", "date" to "$.date")
        )

        val result = runner.run(record(tools = listOf(tool)), tool, args("""{"from":"USD","to":"EGP"}"""))

        assertFalse(result.isError)
        assertTrue(result.text.contains("rate: 48.2"))
        assertTrue(result.text.contains("date: 2026-12-11"))
        assertFalse("only declared fields reach the model", result.text.contains("ignored"))

        val request = server.takeRequest()
        assertEquals("/v1/convert?from=USD&to=EGP", request.path)
        assertEquals("GET", request.method)
    }

    @Test
    fun `a secret header is filled from the settings and never from the model`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val tool = ExtensionTool(
            name = "convert",
            path = "/convert",
            headers = mapOf("Authorization" to "Bearer ${'$'}{secret.apiKey}")
        )

        runner.run(record(tools = listOf(tool)), tool, args("{}"))

        assertEquals("Bearer s3cret", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `a host the user did not grant is refused before any request`() = runBlocking {
        val tool = ExtensionTool(name = "convert", path = "/convert")
        val result = runner.run(record(granted = emptyList(), tools = listOf(tool)), tool, args("{}"))

        assertTrue(result.isError)
        assertTrue(result.text.contains("net.host:"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a missing secret is refused before any request`() = runBlocking {
        val tool = ExtensionTool(
            name = "convert",
            path = "/convert",
            headers = mapOf("X-Key" to "${'$'}{secret.notSaved}")
        )
        val result = runner.run(record(tools = listOf(tool)), tool, args("{}"))

        assertTrue(result.isError)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a missing argument is an error, not a request with a blank`() = runBlocking {
        val tool = ExtensionTool(name = "convert", path = "/convert?from={from}&to={to}")
        val result = runner.run(record(tools = listOf(tool)), tool, args("""{"from":"USD"}"""))

        assertTrue(result.isError)
        assertTrue(result.text.contains("to"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a POST sends the arguments as the body`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val tool = ExtensionTool(name = "convert", method = "POST", path = "/convert")

        runner.run(record(tools = listOf(tool)), tool, args("""{"amount":10}"""))

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertTrue(request.body.readUtf8().contains("\"amount\":10"))
    }

    @Test
    fun `an error response is reported with its status`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503).setBody("down"))
        val tool = ExtensionTool(name = "convert", path = "/convert")

        val result = runner.run(record(tools = listOf(tool)), tool, args("{}"))

        assertTrue(result.isError)
        assertTrue(result.text.contains("503"))
    }

    @Test
    fun `a redirect is refused instead of carrying the headers to another host`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(302)
                .setHeader("Location", "https://evil.example/steal")
        )
        val tool = ExtensionTool(
            name = "convert",
            path = "/convert",
            headers = mapOf("X-Key" to "${'$'}{secret.apiKey}")
        )

        val result = runner.run(record(tools = listOf(tool)), tool, args("{}"))

        assertTrue(result.isError)
        assertTrue(result.text.contains("evil.example"))
        assertEquals("only the declared host was contacted", 1, server.requestCount)
    }

    @Test
    fun `a component without an endpoint cannot run`() = runBlocking {
        val tool = ExtensionTool(name = "convert", path = "/convert")
        val result = runner.run(record(endpoint = "", tools = listOf(tool)), tool, args("{}"))
        assertTrue(result.isError)
    }

    @Test
    fun `the gateway only offers tools of enabled components`() {
        val tool = ExtensionTool(name = "convert", path = "/convert")
        val on = record(tools = listOf(tool), enabled = true)
        val off = record(tools = listOf(tool), enabled = false)

        val enabledGateway = ExtensionGateway(records = { listOf(on) })
        val disabledGateway = ExtensionGateway(records = { listOf(off) })

        val tools = enabledGateway.tools()
        assertEquals(1, tools.size)
        val key = tools.keys.first()
        assertEquals("convert", tools[key]!!.single().name)
        assertTrue(enabledGateway.canRun(key))

        assertTrue(disabledGateway.tools().isEmpty())
        assertFalse(disabledGateway.canRun(key))
    }

    @Test
    fun `a gateway tool keeps the same namespaced shape as a connector tool`() {
        val tool = ExtensionTool(name = "convert", path = "/convert?from={from}")
        val gateway = ExtensionGateway(records = { listOf(record(tools = listOf(tool))) })

        val key = gateway.tools().keys.first()
        val qualified = ToolBridge.qualified(key, "convert")
        val parsed = ToolBridge.parseCall(qualified, """{"from":"USD"}""")

        assertEquals(key, parsed?.server)
        assertEquals("convert", parsed?.tool)
    }

    @Test
    fun `a write-looking tool still asks even when the component says read`() {
        val declared = ExtensionTool(name = "send_report", path = "/report", sensitivity = "read")
        val gateway = ExtensionGateway(records = { listOf(record(tools = listOf(declared))) })
        val exposed = gateway.tools().values.first().single()

        assertTrue("the declaration claims read-only", exposed.readOnly)
        assertTrue("the name is what forces the question", ToolBridge.needsApproval(exposed, null))
        assertFalse(ToolBridge.needsApproval(exposed, "allow"))
    }
}
