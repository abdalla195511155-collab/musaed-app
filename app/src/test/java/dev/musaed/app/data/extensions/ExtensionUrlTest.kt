package dev.musaed.app.data.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A pasted link is untrusted text, and it decides which repository is read and which files are
 * stored. Every case here is either a shape the app supports or a shape it refuses outright.
 */
class ExtensionUrlTest {

    @Test
    fun `a full repository link is parsed`() {
        val source = ExtensionUrl.parseOrThrow("https://github.com/acme/skills")
        assertEquals("acme", source.owner)
        assertEquals("skills", source.repo)
        assertEquals("acme/skills", source.fullName)
        assertEquals("", source.path)
        assertEquals("", source.ref)
    }

    @Test
    fun `bare owner slash repo is parsed`() {
        assertEquals("acme/skills", ExtensionUrl.parseOrThrow("acme/skills").fullName)
        assertEquals("acme/skills", ExtensionUrl.parseOrThrow("  acme/skills  ").fullName)
        assertEquals("acme/skills", ExtensionUrl.parseOrThrow("github.com/acme/skills/").fullName)
    }

    @Test
    fun `a git suffix is dropped`() {
        assertEquals("acme/skills", ExtensionUrl.parseOrThrow("https://github.com/acme/skills.git").fullName)
    }

    @Test
    fun `a tree link carries the ref and the folder`() {
        val source = ExtensionUrl.parseOrThrow(
            "https://github.com/acme/skills/tree/v1.2.0/skills/bank-reconcile"
        )
        assertEquals("v1.2.0", source.ref)
        assertEquals("skills/bank-reconcile", source.path)
        assertEquals("acme/skills/skills/bank-reconcile", source.componentId)
    }

    @Test
    fun `a blob link keeps the file path`() {
        val source = ExtensionUrl.parseOrThrow("https://github.com/acme/skills/blob/main/SKILL.md")
        assertEquals("main", source.ref)
        assertEquals("SKILL.md", source.path)
    }

    @Test
    fun `a folder without a ref is a folder`() {
        val source = ExtensionUrl.parseOrThrow("acme/skills/skills/bank-reconcile")
        assertEquals("", source.ref)
        assertEquals("skills/bank-reconcile", source.path)
    }

    @Test
    fun `another host is refused`() {
        assertNull(ExtensionUrl.parse("https://gitlab.com/acme/skills"))
        assertNull(ExtensionUrl.parse("https://raw.githubusercontent.com/acme/skills/main/SKILL.md"))
    }

    @Test
    fun `a host that only looks like github is refused`() {
        assertNull(ExtensionUrl.parse("https://github.com.evil.example/acme/skills"))
        assertNull(ExtensionUrl.parse("https://evil.example/github.com/acme/skills"))
        assertNull(ExtensionUrl.parse("https://github.io/acme/skills"))
    }

    @Test
    fun `user info in a link is refused`() {
        // Reads as github.com to a human, resolves to evil.example.
        assertNull(ExtensionUrl.parse("https://github.com@evil.example/acme/skills"))
        assertNull(ExtensionUrl.parse("https://user:pass@github.com/acme/skills"))
    }

    @Test
    fun `the ssh form is refused with a hint`() {
        val thrown = runCatching { ExtensionUrl.parseOrThrow("git@github.com:acme/skills.git") }
            .exceptionOrNull()
        assertTrue(thrown is ExtensionException)
        assertTrue(thrown!!.message!!.contains("https"))
    }

    @Test
    fun `dot dot segments are refused`() {
        assertNull(ExtensionUrl.parse("https://github.com/acme/skills/tree/main/../../etc"))
        assertNull(ExtensionUrl.parse("acme/../skills"))
        assertNull(ExtensionUrl.parse("acme/skills/./secrets"))
    }

    @Test
    fun `percent encoded traversal is refused`() {
        assertNull(ExtensionUrl.parse("https://github.com/acme/skills/tree/main/%2e%2e/secrets"))
        assertNull(ExtensionUrl.parse("acme/skills%2F..%2Fsecret"))
    }

    @Test
    fun `control characters and spaces are refused`() {
        assertNull(ExtensionUrl.parse("acme/sk\u0007ills"))
        assertNull(ExtensionUrl.parse("acme/skills\u0000"))
        assertNull(ExtensionUrl.parse("acme /skills"))
    }

    @Test
    fun `a query or a fragment is refused`() {
        assertNull(ExtensionUrl.parse("https://github.com/acme/skills?tab=readme"))
        assertNull(ExtensionUrl.parse("https://github.com/acme/skills#readme"))
    }

    @Test
    fun `a link with no repository is refused`() {
        assertNull(ExtensionUrl.parse(""))
        assertNull(ExtensionUrl.parse("   "))
        assertNull(ExtensionUrl.parse("https://github.com"))
        assertNull(ExtensionUrl.parse("https://github.com/acme"))
        assertNull(ExtensionUrl.parse("not a repo"))
    }

    @Test
    fun `a tree link without a ref is refused`() {
        val thrown = runCatching { ExtensionUrl.parseOrThrow("https://github.com/acme/skills/tree") }
            .exceptionOrNull()
        assertTrue(thrown is ExtensionException)
    }

    @Test
    fun `an absurdly long link is refused`() {
        val long = "https://github.com/acme/" + "a".repeat(500)
        assertNull(ExtensionUrl.parse(long))
    }

    @Test
    fun `an unsupported scheme is refused`() {
        assertNull(ExtensionUrl.parse("javascript:alert(1)"))
        assertNull(ExtensionUrl.parse("file:///etc/passwd"))
        assertNull(ExtensionUrl.parse("ftp://github.com/acme/skills"))
    }

    @Test
    fun `a repository name with a dot is still accepted`() {
        assertEquals("acme/skills.md", ExtensionUrl.parseOrThrow("acme/skills.md").fullName)
        assertEquals("acme/.github", ExtensionUrl.parseOrThrow("acme/.github").fullName)
    }
}
