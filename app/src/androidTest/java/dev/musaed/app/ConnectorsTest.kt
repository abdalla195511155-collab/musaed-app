package dev.musaed.app

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Adding an MCP connector against a real HTTP server, testing it, and setting a tool policy. */
class ConnectorsTest : AppUiTest() {

    private val mcp = MockWebServer()

    override val startRoute: String get() = "connectors"

    override fun onBeforeLaunch() {
        skipOnboarding()
    }

    private fun startMcp() {
        mcp.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                return when {
                    body.contains("\"initialize\"") -> MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setHeader("Mcp-Session-Id", "test-session")
                        .setBody(
                            """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-06-18",""" +
                                """"capabilities":{},"serverInfo":{"name":"mock","version":"1.0"}}}"""
                        )
                    body.contains("tools/list") -> MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody(
                            """{"jsonrpc":"2.0","id":2,"result":{"tools":[""" +
                                """{"name":"read_file","description":"يقرا ملف","inputSchema":{"type":"object"},""" +
                                """"annotations":{"readOnlyHint":true}},""" +
                                """{"name":"write_file","description":"يكتب ملف","inputSchema":{"type":"object"}}]}}"""
                        )
                    else -> MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"ok"}]}}""")
                }
            }
        }
        mcp.start()
    }

    @After
    fun stopMcp() {
        runCatching { mcp.shutdown() }
    }

    @Test
    fun addTestAndConfigureATool() {
        startMcp()
        waitForText("ضيف كونكتور")

        typeIntoField(0, "سيرفر الاختبار")
        typeIntoField(1, mcp.url("mcp").toString())
        tap("اختبار الاتصال")
        waitForText("اتصل بنجاح")

        tapExact("حفظ")
        waitForText("سيرفر الاختبار")
        assertEquals(1, Graph.settings.settings.value.mcpServers.size)

        // Open the tool list and change one tool's policy.
        tap("الأدوات (2)")
        waitForText("read_file")
        assertTrue(hasText("write_file"))
        tap("اسمح")
        val policies = Graph.settings.settings.value.toolPolicies
        assertTrue("a policy should have been recorded", policies.isNotEmpty())
        tap("امنع")
        tap("اسأل")
    }
}
