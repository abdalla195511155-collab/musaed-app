package dev.musaed.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetSafetyTest {

    @Test
    fun `https is never flagged`() {
        assertFalse(NetSafety.isPublicPlainHttp("https://api.openai.com/v1"))
    }

    @Test
    fun `plain http on a public host is flagged`() {
        assertTrue(NetSafety.isPublicPlainHttp("http://mcp.example.com/mcp"))
        assertTrue(NetSafety.isPublicPlainHttp("http://172.32.0.1:8080"))
        assertTrue(NetSafety.isPublicPlainHttp("http://8.8.8.8/v1"))
    }

    @Test
    fun `the lan and the loopback are not flagged`() {
        assertFalse(NetSafety.isPublicPlainHttp("http://192.168.1.5:1234/v1"))
        assertFalse(NetSafety.isPublicPlainHttp("http://10.0.0.7:8080/mcp"))
        assertFalse(NetSafety.isPublicPlainHttp("http://172.20.1.1"))
        assertFalse(NetSafety.isPublicPlainHttp("http://127.0.0.1:11434/v1"))
        assertFalse(NetSafety.isPublicPlainHttp("http://localhost:1234"))
        assertFalse(NetSafety.isPublicPlainHttp("http://box.local:8000/mcp"))
        assertFalse(NetSafety.isPublicPlainHttp("http://169.254.10.1"))
        assertFalse(NetSafety.isPublicPlainHttp("http://[::1]:8080"))
    }

    @Test
    fun `a url without a scheme is left alone`() {
        assertFalse(NetSafety.isPublicPlainHttp("mcp.example.com/mcp"))
        assertFalse(NetSafety.isPublicPlainHttp(""))
        assertFalse(NetSafety.isPublicPlainHttp("http://"))
    }

    @Test
    fun `user info and ports do not confuse the host check`() {
        assertFalse(NetSafety.isPublicPlainHttp("http://user:pass@192.168.0.2:9000"))
        assertTrue(NetSafety.isPublicPlainHttp("http://user:pass@example.com:9000/v1"))
    }
}
