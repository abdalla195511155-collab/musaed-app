package dev.musaed.app.data.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionManifestTest {

    private val appVersion = "1.46.0"

    private fun manifestJson(
        id: String = "io.github.acme.bank-reconcile",
        type: String = "skill",
        runtime: String? = "prompt",
        version: String = "1.2.0",
        entry: String = """{"file": "SKILL.md"}""",
        permissions: String = """[{"cap": "fs.read.project", "reason": "قراءة كشوف البنك"}]""",
        extra: String = ""
    ): String = """
        {
          "manifestVersion": 1,
          "id": "$id",
          "name": "المطابقة البنكية",
          "description": "يطابق حركات كشف البنك مع دفتر الأستاذ",
          "version": "$version",
          "type": "$type",
          ${if (runtime == null) "" else "\"runtime\": \"$runtime\","}
          "source": {"repo": "acme/skills", "path": "skills/bank", "ref": "v1.2.0", "commit": "8c1f0d2", "license": "MIT"},
          "entry": $entry,
          "resources": [{"path": "references/matching-rules.md", "bytes": 8123}],
          "permissions": $permissions,
          "compat": {"minApp": "1.40.0"}
          $extra
        }
    """.trimIndent()

    private fun valid(json: String): ExtensionManifest =
        (ManifestParser.parse(json, appVersion) as ManifestResult.Valid).manifest

    private fun invalid(json: String): ManifestResult.Invalid =
        ManifestParser.parse(json, appVersion) as ManifestResult.Invalid

    @Test
    fun `a skill manifest is read field by field`() {
        val manifest = valid(manifestJson())
        assertEquals(1, manifest.manifestVersion)
        assertEquals("io.github.acme.bank-reconcile", manifest.id)
        assertEquals("المطابقة البنكية", manifest.name)
        assertEquals("1.2.0", manifest.version)
        assertEquals(ComponentKind.SKILL, manifest.type)
        assertEquals(ComponentRuntime.PROMPT, manifest.runtime)
        assertEquals("acme/skills", manifest.repo)
        assertEquals("skills/bank", manifest.sourcePath)
        assertEquals("MIT", manifest.license)
        assertEquals("SKILL.md", manifest.entryFile)
        assertEquals(1, manifest.resources.size)
        assertEquals(1, manifest.permissions.size)
        assertEquals("fs.read.project", manifest.permissions.first().cap)
        assertEquals("قراءة كشوف البنك", manifest.permissions.first().reason)
    }

    @Test
    fun `a newer manifest version is refused with the reason`() {
        val json = manifestJson().replace("\"manifestVersion\": 1", "\"manifestVersion\": 2")
        val refusal = invalid(json)
        assertEquals("manifestVersion", refusal.code)
        assertTrue(refusal.message.contains("أحدث"))
    }

    @Test
    fun `an id that is not reverse dns is refused`() {
        assertEquals("id", invalid(manifestJson(id = "bank-reconcile")).code)
        assertEquals("id", invalid(manifestJson(id = "io.github.Acme")).code)
    }

    @Test
    fun `a version that is not semver is refused`() {
        assertEquals("version", invalid(manifestJson(version = "1.2")).code)
    }

    @Test
    fun `an unknown capability is refused instead of installed`() {
        val json = manifestJson(
            permissions = """[{"cap": "device.admin", "reason": "محتاجها"}]"""
        )
        val refusal = invalid(json)
        assertEquals("permissions", refusal.code)
        assertTrue(refusal.message.contains("device.admin"))
    }

    @Test
    fun `a capability without a stated reason is refused`() {
        val json = manifestJson(permissions = """[{"cap": "fs.write.project"}]""")
        assertEquals("permissions", invalid(json).code)
    }

    @Test
    fun `a runtime the type does not have is refused`() {
        assertEquals("runtime", invalid(manifestJson(type = "skill", runtime = "http")).code)
        assertEquals("runtime", invalid(manifestJson(type = "plugin", runtime = "mcp")).code)
    }

    @Test
    fun `a skill without an entry file is refused`() {
        assertEquals("entry", invalid(manifestJson(entry = "{}")).code)
    }

    @Test
    fun `a plugin needs an https endpoint`() {
        val ok = valid(
            manifestJson(
                type = "plugin",
                runtime = "http",
                entry = """{"endpoint": "https://api.acme.example/v1"}"""
            )
        )
        assertEquals("https://api.acme.example/v1", ok.entryEndpoint)

        val bad = invalid(
            manifestJson(
                type = "plugin",
                runtime = "http",
                entry = """{"endpoint": "http://api.acme.example/v1"}"""
            )
        )
        assertEquals("entry", bad.code)
    }

    @Test
    fun `a local http endpoint is allowed`() {
        val ok = valid(
            manifestJson(
                type = "connector",
                runtime = "mcp",
                entry = """{"endpoint": "http://192.168.1.20:8080"}"""
            )
        )
        assertEquals("http://192.168.1.20:8080", ok.entryEndpoint)
    }

    @Test
    fun `a resource path with traversal is refused`() {
        val json = manifestJson().replace(
            "\"references/matching-rules.md\"",
            "\"../../secrets.txt\""
        )
        assertEquals("resources", invalid(json).code)
    }

    @Test
    fun `a component that needs a newer app is refused`() {
        val json = manifestJson().replace("\"minApp\": \"1.40.0\"", "\"minApp\": \"1.50.0\"")
        val refusal = invalid(json)
        assertEquals("compat", refusal.code)
        assertTrue(refusal.message.contains("1.50.0"))
    }

    @Test
    fun `broken json is a message, not a crash`() {
        val refusal = invalid("not json at all")
        assertEquals("json", refusal.code)
    }

    @Test
    fun `versions compare numerically`() {
        assertTrue(Versions.compare("1.46.0", "1.50.0") < 0)
        assertTrue(Versions.compare("1.46.10", "1.46.9") > 0)
        assertEquals(0, Versions.compare("1.46", "1.46.0"))
        assertTrue(Versions.isNewer("2.0.0", "1.9.9"))
    }
}
