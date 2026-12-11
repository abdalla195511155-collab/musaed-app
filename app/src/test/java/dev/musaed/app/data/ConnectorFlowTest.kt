package dev.musaed.app.data

import dev.musaed.app.data.extensions.DeclaredConnector
import dev.musaed.app.data.extensions.InstallRecord
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * The connector flow, end to end on the JVM against a real HTTP server started inside the test.
 *
 * Nothing is mocked below the UI: the app's own [McpClient] opens a socket, the app's own
 * [McpRuntime] decides what a server offers, and the assertions are made on the requests that
 * actually arrived and on the state the screen would actually show.
 */
class ConnectorFlowTest {

    // ---- test doubles -------------------------------------------------------------------

    private class MemoryStorage : SettingsStorage {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String): Boolean {
            values[key] = value
            return true
        }

        override fun remove(key: String): Boolean {
            values.remove(key)
            return true
        }

        override fun contains(key: String): Boolean = values.containsKey(key)
    }

    /** Reversible stand-in: the test can see the blob is not plaintext, the store cannot tell. */
    private class FakeCrypto : SettingsCrypto {
        override fun encrypt(plain: String): String? = "enc:" + plain.reversed()
        override fun decrypt(blob: String): String? =
            if (blob.startsWith("enc:")) blob.removePrefix("enc:").reversed() else null
    }

    /**
     * A stub MCP server. It answers the real handshake and records every request it received, so
     * a test can assert what the app actually sent rather than what it meant to send.
     */
    private class StubMcpServer(
        private val tools: List<McpTool> = listOf(
            McpTool("read_file", "يقرا ملف من السيرفر", """{"type":"object"}""", readOnly = true),
            McpTool("write_file", "يكتب ملف على السيرفر", """{"type":"object"}""")
        )
    ) {
        val server = MockWebServer()
        val received = mutableListOf<RecordedRequest>()

        /** Bodies as they arrived. A RecordedRequest body can only be read once, so it is kept here. */
        val bodies = mutableListOf<String>()

        /** Injected failures. */
        var failStatus: Int? = null
        var failBody: String? = null
        var failLocation: String? = null
        var socketPolicy: SocketPolicy? = null

        /** A stateless server: it answers without ever assigning a session id. */
        var sessionless = false

        fun start(): StubMcpServer {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = request.body.readUtf8()
                    received += request
                    bodies += body
                    socketPolicy?.let { return MockResponse().setSocketPolicy(it) }
                    failStatus?.let { status ->
                        return MockResponse().setResponseCode(status)
                            .setHeader("Content-Type", "application/json")
                            .apply { failLocation?.let { setHeader("Location", it) } }
                            .setBody(failBody ?: """{"error":"nope"}""")
                    }
                    return when {
                        body.contains("\"initialize\"") -> MockResponse()
                            .setHeader("Content-Type", "application/json")
                            .apply { if (!sessionless) setHeader("Mcp-Session-Id", SESSION) }
                            .setBody(
                                """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-06-18",""" +
                                    """"capabilities":{},"serverInfo":{"name":"stub","version":"1.0"}}}"""
                            )

                        body.contains("notifications/initialized") -> MockResponse()
                            .setResponseCode(202)
                            .setBody("")

                        body.contains("tools/list") -> MockResponse()
                            .setHeader("Content-Type", "application/json")
                            .setBody(toolsJson())

                        else -> MockResponse()
                            .setHeader("Content-Type", "application/json")
                            .setBody(
                                """{"jsonrpc":"2.0","id":9,"result":{"content":[{"type":"text",""" +
                                    """"text":"ok from stub"}]}}"""
                            )
                    }
                }
            }
            server.start()
            return this
        }

        fun toolsJson(): String = buildString {
            append("""{"jsonrpc":"2.0","id":2,"result":{"tools":[""")
            append(
                tools.joinToString(",") { tool ->
                    """{"name":"${tool.name}","description":"${tool.description}",""" +
                        """"inputSchema":${tool.inputSchema},""" +
                        """"annotations":{"readOnlyHint":${tool.readOnly}}}"""
                }
            )
            append("]}}")
        }

        fun url(): String = server.url("/mcp").toString()

        fun shutdown() = runCatching { server.shutdown() }.let { }

        companion object {
            const val SESSION = "test-session"
        }
    }

    private val storage = MemoryStorage()
    private var settings = SettingsStore(storage, FakeCrypto())
    private val open = mutableListOf<StubMcpServer>()

    private fun stub(tools: List<McpTool>? = null): StubMcpServer {
        val created = if (tools == null) StubMcpServer() else StubMcpServer(tools)
        created.start()
        open += created
        return created
    }

    /** Fast client: a test that waits 30 seconds for a timeout is a test nobody runs. */
    private fun runtime(callTimeoutSeconds: Long = 30): McpRuntime =
        McpRuntime(
            settings = settings,
            addOns = { emptyList() },
            client = McpClient(
                http = OkHttpClient.Builder()
                    .connectTimeout(2, TimeUnit.SECONDS)
                    .readTimeout(2, TimeUnit.SECONDS)
                    .build(),
                callTimeoutSeconds = callTimeoutSeconds
            ),
            imported = { emptyList() }
        )

    private fun addServer(name: String, url: String, token: String = "", headers: Map<String, String> = emptyMap()) =
        settings.upsertMcpServer(McpServer(name = name, url = url, token = token, headers = headers))

    private fun server(name: String): McpServer =
        settings.settings.value.mcpServers.first { it.name == name }

    @After
    fun tearDown() {
        open.forEach { it.shutdown() }
    }

    // ---- 1. connect and list --------------------------------------------------------------

    @Test
    fun `a connector lists the tools the server actually offers`() = runBlocking {
        val stubServer = stub()
        addServer("notes", stubServer.url())

        val probe = runtime().probe(server("notes").id)

        assertTrue("expected a connection, got $probe", probe is ConnectorProbe.Connected)
        val tools = (probe as ConnectorProbe.Connected).tools
        assertEquals(listOf("read_file", "write_file"), tools.map { it.name })
        assertEquals("يقرا ملف من السيرفر", tools[0].description)
        assertTrue(tools[0].readOnly)
        assertFalse(tools[1].readOnly)

        // What was actually sent: initialize, then the notification, then tools/list, with the
        // session the server handed back.
        val paths = stubServer.received.map { it.path }
        assertEquals(listOf("/mcp", "/mcp", "/mcp"), paths)
        assertTrue(stubServer.bodies[0].contains("\"initialize\""))
        assertTrue(stubServer.bodies[1].contains("notifications/initialized"))
        assertTrue(stubServer.bodies[2].contains("tools/list"))
        assertEquals(StubMcpServer.SESSION, stubServer.received[2].getHeader("Mcp-Session-Id"))
    }

    @Test
    fun `the state shown after a successful test carries the real tool count`() = runBlocking {
        val stubServer = stub()
        addServer("notes", stubServer.url())

        runtime().probe(server("notes").id)

        val state = settings.connectorState(server("notes").id)
        assertEquals(ConnectorState.STATUS_CONNECTED, state?.status)
        assertEquals(2, state?.toolCount)
        val label = ConnectorStateText.label(state)
        assertTrue("label was: $label", label.startsWith("متصل · أداتين"))
        assertEquals(ConnectorStateText.label(state), label)
    }

    @Test
    fun `the listed tools survive a restart so the list and its policies are still there`() = runBlocking {
        val stubServer = stub()
        addServer("notes", stubServer.url())
        runtime().probe(server("notes").id)

        // A fresh store over the same storage is what the app does on the next cold start.
        settings = SettingsStore(storage, FakeCrypto())
        val id = settings.settings.value.mcpServers.first().id
        assertEquals(listOf("read_file", "write_file"), settings.connectorTools(id).map { it.name })
        assertEquals(ConnectorState.STATUS_CONNECTED, settings.connectorState(id)?.status)
    }

    @Test
    fun `a stateless server that assigns no session still works`() = runBlocking {
        val stubServer = stub()
        stubServer.sessionless = true
        addServer("notes", stubServer.url())

        val probe = runtime().probe(server("notes").id)

        assertTrue("expected a connection, got $probe", probe is ConnectorProbe.Connected)
        assertEquals(2, (probe as ConnectorProbe.Connected).tools.size)
        // The client never invents a session header of its own.
        assertTrue(stubServer.received.none { it.getHeader("Mcp-Session-Id") != null })
    }

    @Test
    fun `a server that demands a session it never gave gets its own sentence`() = runBlocking {
        val stubServer = stub()
        stubServer.sessionless = true
        val mcp = runtime()
        addServer("notes", stubServer.url())
        // First request opens the connection without a session; the next one is refused with a
        // 400 that names the missing session.
        stubServer.failStatus = null
        val id = server("notes").id
        mcp.probe(id)

        stubServer.failStatus = 400
        stubServer.failBody = """{"error":"missing Mcp-Session-Id"}"""
        mcp.invalidate()
        stubServer.received.clear()

        val probe = mcp.probe(id) as ConnectorProbe.Failed
        assertEquals(McpFailureKind.NO_SESSION, probe.kind)
        assertEquals(McpFailureText.NO_SESSION, probe.message)
    }

    // ---- 2. credentials -------------------------------------------------------------------

    @Test
    fun `a token is sent as a bearer header and never lands in the state`() = runBlocking {
        val stubServer = stub()
        stubServer.failStatus = 401
        addServer("notes", stubServer.url(), token = "s3cret-token")

        val probe = runtime().probe(server("notes").id)

        assertEquals(McpFailureKind.UNAUTHORIZED, (probe as ConnectorProbe.Failed).kind)
        assertEquals("Bearer s3cret-token", stubServer.received.first().getHeader("Authorization"))
        val state = settings.connectorState(server("notes").id)!!
        assertFalse("the reason must not echo the credential", state.reason.contains("s3cret-token"))
        assertFalse(ConnectorStateText.label(state).contains("s3cret-token"))
    }

    @Test
    fun `extra headers are sent on every request`() = runBlocking {
        val stubServer = stub()
        addServer("notes", stubServer.url(), headers = mapOf("X-Api-Key" to "abc123", "X-Tenant" to "acme"))

        runtime().probe(server("notes").id)

        assertEquals("abc123", stubServer.received.first().getHeader("X-Api-Key"))
        assertEquals("acme", stubServer.received.last().getHeader("X-Tenant"))
    }

    @Test
    fun `a saved credential is entered once and an empty field keeps it`() {
        val headers = ConnectorHeaders.parse("X-Api-Key: abc123").headers
        addServer("notes", "https://example.com/mcp", token = "first-token", headers = headers)
        val id = server("notes").id
        assertTrue(server("notes").hasCredential)

        // The screen never shows the saved value, so saving an empty field must not wipe it.
        settings.setMcpCredential(id, "", emptyMap())
        assertEquals("first-token", server("notes").token)
        assertEquals(emptyMap<String, String>(), server("notes").headers)

        settings.setMcpCredential(id, "second-token", emptyMap())
        assertEquals("second-token", server("notes").token)
    }

    // ---- 3. honest failures, one sentence each --------------------------------------------

    @Test
    fun `a refused connection says so with its own sentence`() = runBlocking {
        val stubServer = stub()
        stubServer.failStatus = 401
        addServer("notes", stubServer.url())

        val probe = runtime().probe(server("notes").id) as ConnectorProbe.Failed

        assertEquals(McpFailureKind.UNAUTHORIZED, probe.kind)
        assertEquals(McpFailureText.UNAUTHORIZED, probe.message)
        assertTrue(probe.message.contains("401"))
        val state = settings.connectorState(server("notes").id)!!
        assertEquals(ConnectorState.STATUS_REFUSED, state.status)
        assertTrue(ConnectorStateText.label(state).startsWith("السيرفر رفض الاتصال"))
    }

    @Test
    fun `a timeout says so with its own sentence`() = runBlocking {
        val stubServer = stub()
        stubServer.socketPolicy = SocketPolicy.NO_RESPONSE
        addServer("notes", stubServer.url())

        val probe = runtime(callTimeoutSeconds = 1).probe(server("notes").id) as ConnectorProbe.Failed

        assertEquals(McpFailureKind.TIMEOUT, probe.kind)
        assertEquals(McpFailureText.TIMEOUT, probe.message)
        assertEquals(ConnectorState.STATUS_UNREACHABLE, settings.connectorState(server("notes").id)?.status)
    }

    @Test
    fun `a malformed reply says so with its own sentence`() = runBlocking {
        val stubServer = stub()
        stubServer.failStatus = 200
        stubServer.failBody = "<html>this is not json-rpc</html>"
        addServer("notes", stubServer.url())

        val probe = runtime().probe(server("notes").id) as ConnectorProbe.Failed

        assertEquals(McpFailureKind.MALFORMED, probe.kind)
        assertEquals(McpFailureText.MALFORMED, probe.message)
        assertEquals(ConnectorState.STATUS_REFUSED, settings.connectorState(server("notes").id)?.status)
    }

    @Test
    fun `a server that is gone says so with its own sentence`() = runBlocking {
        val stubServer = stub()
        val url = stubServer.url()
        addServer("notes", url)
        stubServer.shutdown()

        val probe = runtime().probe(server("notes").id) as ConnectorProbe.Failed

        assertEquals(McpFailureKind.UNREACHABLE, probe.kind)
        assertEquals(McpFailureText.UNREACHABLE, probe.message)
        assertEquals(ConnectorState.STATUS_UNREACHABLE, settings.connectorState(server("notes").id)?.status)
    }

    @Test
    fun `the four failure classes never read the same`() = runBlocking {
        val refused = stub().apply { failStatus = 401 }
        val malformed = stub().apply { failStatus = 200; failBody = "nope" }
        val slow = stub().apply { socketPolicy = SocketPolicy.NO_RESPONSE }
        val gone = stub()
        addServer("refused", refused.url())
        addServer("malformed", malformed.url())
        addServer("slow", slow.url())
        addServer("gone", gone.url())
        gone.shutdown()

        val mcp = runtime(callTimeoutSeconds = 1)
        val messages = listOf("refused", "malformed", "slow", "gone").map {
            (mcp.probe(server(it).id) as ConnectorProbe.Failed).message
        }

        assertEquals(4, messages.toSet().size)
        messages.forEach { assertTrue("expected Arabic: $it", it.any { ch -> ch in '\u0600'..'\u06FF' }) }
    }

    // ---- 4. redirects and the size cap ----------------------------------------------------

    @Test
    fun `a redirect is not followed`() = runBlocking {
        val elsewhere = stub()
        val stubServer = stub()
        stubServer.failStatus = 307
        stubServer.failLocation = elsewhere.url()
        addServer("notes", stubServer.url())

        val probe = runtime().probe(server("notes").id) as ConnectorProbe.Failed

        assertEquals(McpFailureKind.REDIRECT, probe.kind)
        assertEquals(McpFailureText.REDIRECT, probe.message)
        assertEquals("the redirect target must never be contacted", 0, elsewhere.received.size)
    }

    @Test
    fun `a reply over the cap is refused, declared or chunked`() = runBlocking {
        val declared = stub().apply {
            failStatus = 200
            failBody = "{\"jsonrpc\":\"2.0\",\"result\":\"" + "x".repeat(1_100_000) + "\"}"
        }
        addServer("declared", declared.url())

        val probe = runtime().probe(server("declared").id) as ConnectorProbe.Failed
        assertEquals(McpFailureKind.TOO_LARGE, probe.kind)
        assertEquals(McpFailureText.TOO_LARGE, probe.message)

        // No content-length at all: the cap still holds, because the body is read through a cap.
        val chunked = StubMcpServer()
        chunked.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setChunkedBody("{\"result\":\"" + "y".repeat(1_200_000) + "\"}", 8192)
        }
        chunked.server.start()
        open += chunked
        addServer("chunked", chunked.url())

        val second = runtime().probe(server("chunked").id) as ConnectorProbe.Failed
        assertEquals(McpFailureKind.TOO_LARGE, second.kind)
    }

    // ---- 5. per-tool policy ---------------------------------------------------------------

    @Test
    fun `a blocked tool is not offered to the model at all`() = runBlocking {
        val stubServer = stub()
        addServer("notes", stubServer.url())
        val mcp = runtime()
        mcp.tools(force = true)

        val offered = mcp.tools()
        val policies = mapOf(ToolBridge.qualified("notes", "write_file") to "block")
        val visible = ToolBridge.offered(offered, policies)

        assertEquals(listOf("read_file"), visible["notes"]?.map { it.name })
        val openAi = ToolBridge.openAiTools(visible)
        assertTrue(openAi.contains("notes__read_file"))
        assertFalse("a blocked tool must not reach the model", openAi.contains("write_file"))
    }

    @Test
    fun `the per tool policy decides whether the sheet is shown`() {
        val readOnly = McpTool("search", "find", "{}", readOnly = true)
        val writer = McpTool("delete_page", "remove", "{}", readOnly = true)

        assertFalse(ToolBridge.needsApproval(readOnly, policy = "allow"))
        // "ask" is the default, not an override: a read-only tool with an honest name still runs.
        assertFalse(ToolBridge.needsApproval(readOnly, policy = "ask"))
        assertTrue(ToolBridge.needsApproval(McpTool("send_email", "s", "{}"), policy = "ask"))
        assertTrue(ToolBridge.needsApproval(writer, policy = "ask"))
        assertFalse(ToolBridge.needsApproval(writer, policy = "allow"))
        // A lying annotation still asks: the app's own write-word list decides.
        assertTrue(ToolBridge.needsApproval(writer, policy = null))
    }

    @Test
    fun `the approval card is given an honest line about what may change`() {
        assertTrue(ToolBridge.changeNote(McpTool("delete_page", "", "{}", readOnly = true)).contains("بتغيّر"))
        assertTrue(ToolBridge.changeNote(McpTool("search", "", "{}", readOnly = true)).contains("للقراية"))
        assertTrue(ToolBridge.changeNote(null).contains("مش في قايمة"))
    }

    @Test
    fun `a tool call sends the arguments the model chose`() = runBlocking {
        val stubServer = stub()
        addServer("notes", stubServer.url())
        val mcp = runtime()
        mcp.tools(force = true)

        val call = ToolBridge.parseCall("notes__write_file", """{"path":"/notes/a.md","body":"hi"}""")!!
        val result = mcp.execute(call)

        assertEquals("ok from stub", result.text)
        val sent = stubServer.bodies.last()
        assertTrue(sent.contains("tools/call"))
        assertTrue(sent.contains("/notes/a.md"))
        assertTrue(sent.contains("hi"))
    }

    @Test
    fun `a server named in arabic still gets a callable tool name`() = runBlocking {
        val stubServer = stub()
        addServer("سيرفر شغال", stubServer.url())
        val mcp = runtime()
        mcp.tools(force = true)

        val key = ToolBridge.qualified("سيرفر شغال", "read_file")
        assertTrue("provider safe: $key", key.matches(Regex("^[a-zA-Z0-9_-]+__[a-zA-Z0-9_-]+$")))
        val call = ToolBridge.parseCall(key, """{"path":"/a.md"}""")!!
        assertEquals("read_file", call.tool)

        // The same key routes back to the right server, so the tool is reachable from chat.
        assertEquals("ok from stub", mcp.execute(call).text)
        assertTrue(stubServer.bodies.last().contains("tools/call"))
    }

    // ---- 6. a plugin's server behaves like a hand-added one -------------------------------

    private fun pluginRecord(id: String, serverName: String, url: String): InstallRecord = InstallRecord(
        id = id,
        name = "بيانات الطقس",
        description = "",
        type = "plugin",
        runtime = "http",
        source = "owner/plugin-repo",
        commit = "abc1234",
        connectors = listOf(DeclaredConnector(name = serverName, url = url))
    )

    @Test
    fun `an enabled plugin server is off until the user turns it on`() {
        val stubServer = stub()
        val records = listOf(pluginRecord("owner/plugin-repo/root", "weather", stubServer.url()))
        val rows = PluginConnectors.rows(records, settings.settings.value.mcpServers)
        assertEquals(1, rows.size)
        assertFalse(rows.single().enabled)
        assertEquals(0, McpRuntime(settings, addOns = { emptyList() }).servers().size)
    }

    @Test
    fun `an enabled plugin server behaves exactly like a hand added one`() = runBlocking {
        val manualStub = stub()
        val pluginStub = stub()
        addServer("manual", manualStub.url())
        val records = listOf(pluginRecord("owner/plugin-repo/root", "weather", pluginStub.url()))
        val row = PluginConnectors.rows(records, settings.settings.value.mcpServers).single()

        PluginConnectors.enable(settings, row)

        val mcp = runtime()
        val servers = mcp.servers()
        assertEquals(2, servers.size)
        val pluginServer = servers.first { it.name == "weather" }
        assertTrue(pluginServer.fromPlugin)
        assertEquals(row.origin, pluginServer.origin)

        // Same tool listing path, same tool names, same policy keys as the hand-added server.
        val tools = mcp.tools(force = true)
        assertEquals(
            tools["manual"]?.map { it.name },
            tools["weather"]?.map { it.name }
        )
        assertEquals("weather__read_file", ToolBridge.qualified(pluginServer.name, "read_file"))

        // Same state recording.
        mcp.probe(pluginServer.id)
        assertEquals(ConnectorState.STATUS_CONNECTED, settings.connectorState(pluginServer.id)?.status)
        assertEquals(2, settings.connectorState(pluginServer.id)?.toolCount)

        // Same execution path: the plugin's server receives the same JSON-RPC call.
        val call = ToolBridge.parseCall("weather__read_file", """{"path":"/a.md"}""")!!
        assertEquals("ok from stub", mcp.execute(call).text)
        assertTrue(pluginStub.bodies.last().contains("tools/call"))

        // And switching it off removes exactly that row, leaving the hand-added one alone.
        PluginConnectors.disable(settings, row)
        assertEquals(listOf("manual"), runtime().servers().map { it.name })
    }

    @Test
    fun `a plugin server that needs a credential uses the same encrypted store`() = runBlocking {
        val stubServer = stub().apply { failStatus = 401 }
        val records = listOf(pluginRecord("owner/plugin-repo/root", "weather", stubServer.url()))
        val row = PluginConnectors.rows(records, settings.settings.value.mcpServers).single()
        PluginConnectors.enable(settings, row)

        val id = settings.settings.value.mcpServers.single().id
        settings.setMcpCredential(id, "plugin-token", emptyMap())
        stubServer.failStatus = null
        runtime().probe(id)

        assertEquals("Bearer plugin-token", stubServer.received.first().getHeader("Authorization"))
        val stored = storage.values.values.joinToString(" ")
        assertFalse("the credential must not sit in the clear", stored.contains("plugin-token"))
    }
}

/** Header parsing and the sentences the screen shows, tested on their own. */
class ConnectorStateTextTest {

    @Test
    fun `headers parse one per line`() {
        val parsed = ConnectorHeaders.parse("X-Api-Key: abc\nX-Tenant:acme\n\n")
        assertTrue(parsed.ok)
        assertEquals(mapOf("X-Api-Key" to "abc", "X-Tenant" to "acme"), parsed.headers)
    }

    @Test
    fun `a header without a value or with a line break is refused`() {
        assertFalse(ConnectorHeaders.parse("X-Api-Key").ok)
        assertFalse(ConnectorHeaders.parse("X-Api-Key:").ok)
        assertFalse(ConnectorHeaders.parse("Bad Name: x").ok)
        assertFalse(ConnectorHeaders.parse("Content-Type: text/plain").ok)
        assertFalse(ConnectorHeaders.parse("Mcp-Session-Id: mine").ok)
    }

    @Test
    fun `a refusal names the header that was refused`() {
        val parsed = ConnectorHeaders.parse("Content-Type: text/plain")
        assertTrue(parsed.problems.single().contains("Content-Type"))
    }

    @Test
    fun `tool counts read naturally in arabic`() {
        assertEquals("مفيش أدوات", ConnectorStateText.tools(0))
        assertEquals("أداة واحدة", ConnectorStateText.tools(1))
        assertEquals("أداتين", ConnectorStateText.tools(2))
        assertEquals("5 أدوات", ConnectorStateText.tools(5))
        assertEquals("40 أداة", ConnectorStateText.tools(40))
    }

    @Test
    fun `an untested connector does not pretend to be connected`() {
        assertEquals("لسه متجربش", ConnectorStateText.label(null))
        assertEquals("لسه متجربش", ConnectorStateText.label(ConnectorState()))
    }

    @Test
    fun `a failure never renders as connected`() {
        val refused = ConnectorStateText.from(McpFailureKind.UNAUTHORIZED, McpFailureText.UNAUTHORIZED)
        assertEquals(ConnectorState.STATUS_REFUSED, refused.status)
        assertFalse(ConnectorStateText.label(refused).contains("متصل"))

        val gone = ConnectorStateText.from(McpFailureKind.UNREACHABLE, McpFailureText.UNREACHABLE)
        assertEquals(ConnectorState.STATUS_UNREACHABLE, gone.status)
        assertTrue(ConnectorStateText.label(gone).startsWith("مش قادر أوصل"))

        assertNotEquals(ConnectorStateText.label(refused), ConnectorStateText.label(gone))
    }

    @Test
    fun `a stale green line says how old it is`() {
        val now = 1_700_000_000_000L
        val state = ConnectorStateText.connected(3, now - TimeUnit.HOURS.toMillis(2))
        assertTrue(ConnectorStateText.label(state, now).contains("من 2 ساعة"))
        assertTrue(ConnectorStateText.label(state, now).contains("3 أدوات"))
    }
}
