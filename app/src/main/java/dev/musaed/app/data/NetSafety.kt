package dev.musaed.app.data

/**
 * The app permits plain HTTP on purpose: a local model server or an MCP connector on the LAN
 * often has no TLS. That is a real exposure on a public host, though, because everything on the
 * wire is readable, the API key included. This decides when to say so, in one line, without
 * blocking the user.
 */
object NetSafety {

    const val WARNING = "الرابط ده http على سيرفر عام، فأي حاجة تتبعت عليه — بما فيها مفتاحك — ممكن حد يقراها على الشبكة."

    /** True only for `http://` on a host that is not loopback, link-local or a private range. */
    fun isPublicPlainHttp(url: String): Boolean {
        val trimmed = url.trim()
        val scheme = trimmed.substringBefore("://", "").lowercase()
        if (scheme != "http") return false
        val host = hostOf(trimmed.substringAfter("://")).lowercase()
        if (host.isEmpty()) return false
        return !isPrivateHost(host)
    }

    private fun hostOf(afterScheme: String): String {
        var host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        // Strip user info and port, keeping bracketed IPv6 literals intact.
        if (host.startsWith("[")) return host.substringAfter('[').substringBefore(']')
        host = host.substringAfterLast('@')
        return host.substringBefore(':')
    }

    private fun isPrivateHost(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return true
        val octets = host.split('.').mapNotNull { it.toIntOrNull() }
        if (octets.size == 4 && octets.all { it in 0..255 }) {
            val (a, b) = octets
            return when {
                a == 127 || a == 10 || a == 0 -> true
                a == 192 && b == 168 -> true
                a == 172 && b in 16..31 -> true
                a == 169 && b == 254 -> true
                else -> false
            }
        }
        // IPv6 loopback, unique-local (fc00::/7) and link-local (fe80::/10).
        val v6 = host.lowercase()
        return v6 == "::1" || v6.startsWith("fc") || v6.startsWith("fd") ||
            v6.startsWith("fe8") || v6.startsWith("fe9") || v6.startsWith("fea") || v6.startsWith("feb")
    }
}
