package dev.musaed.app.data.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The install record is what the user actually has: which commit is active, what was granted,
 * and what a rollback goes back to. These tests write to a real temporary folder, no Android.
 */
class InstallRecordTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun store() = ExtensionStore(temp.root)

    private fun plan(
        source: String = "acme/skills",
        componentId: String = "acme/skills/root",
        commit: String = "8c1f0d2b4a6e9f3c5d7b1a2e4f6c8d0b2a4c6e8f",
        version: String = "1.2.0",
        permissions: List<ExtensionPermission> = emptyList(),
        verified: Boolean = false
    ) = InstallPlan(
        source = ExtensionSource(source.substringBefore('/'), source.substringAfter('/')),
        commit = commit,
        kind = ComponentKind.SKILL,
        runtime = ComponentRuntime.PROMPT,
        name = "مطابقة بنكية",
        description = "يطابق كشف البنك",
        version = version,
        componentId = componentId,
        files = listOf(
            PlannedFile("SKILL.md", 12, "a".repeat(64), "body", "entry"),
            PlannedFile("references/rules.md", 8, "b".repeat(64), "rules", "resource")
        ),
        permissions = permissions,
        verified = verified
    )

    @Test
    fun `installing writes the files and pins the commit`() {
        val store = store()
        val record = store.install(plan())

        assertEquals("8c1f0d2b4a6e9f3c5d7b1a2e4f6c8d0b2a4c6e8f", record.commit)
        assertEquals("1.2.0", record.version)
        assertTrue(record.enabled)
        assertEquals(2, record.active?.files?.size)

        val folder = File(temp.root, "ext")
        val written = folder.walkTopDown().filter { it.isFile }.map { it.relativeTo(folder).path }.toList()
        assertTrue(written.any { it.endsWith("SKILL.md") })
        assertTrue(written.any { it.endsWith("references/rules.md") })
        assertTrue(store.has("acme/skills/root"))
    }

    @Test
    fun `the source files are separate from app settings`() {
        val store = store()
        store.install(plan())
        val root = temp.root.listFiles()!!.map { it.name }.toSet()
        assertTrue(root.contains("ext"))
        assertTrue(root.contains("extensions.json"))
        // Nothing else is written next to the component, so an uninstall cannot take app settings with it.
        assertFalse(root.contains("settings"))
    }

    @Test
    fun `enable and disable survive a restart`() {
        store().install(plan())
        store().setEnabled("acme/skills/root", false)
        val reloaded = ExtensionStore(temp.root).find("acme/skills/root")
        assertNotNull(reloaded)
        assertFalse(reloaded!!.enabled)
    }

    @Test
    fun `an update keeps the older version for rollback`() {
        val store = store()
        store.install(plan())
        val updated = store.install(plan(commit = "1111111111111111111111111111111111111111", version = "1.3.0"))

        assertEquals(2, updated.versions.size)
        assertEquals("1.3.0", updated.version)
        assertEquals("1111111111111111111111111111111111111111", updated.commit)
        assertTrue(updated.canRollback)
    }

    @Test
    fun `rollback goes back to the previous commit`() {
        val store = store()
        store.install(plan())
        store.install(plan(commit = "1111111111111111111111111111111111111111", version = "1.3.0"))

        val rolled = store.rollback("acme/skills/root")
        assertNotNull(rolled)
        assertEquals("1.2.0", rolled!!.version)
        assertEquals("8c1f0d2b4a6e9f3c5d7b1a2e4f6c8d0b2a4c6e8f", rolled.commit)
        // The version it rolled back from stays available.
        assertEquals(2, rolled.versions.size)
        assertEquals("1.3.0", rolled.versions.last().version)
    }

    @Test
    fun `there is nothing to roll back to on a first install`() {
        val store = store()
        store.install(plan())
        assertNull(store.rollback("acme/skills/root"))
    }

    @Test
    fun `uninstalling removes the record and every version folder`() {
        val store = store()
        store.install(plan())
        store.install(plan(commit = "1111111111111111111111111111111111111111", version = "1.3.0"))

        store.uninstall("acme/skills/root")

        assertNull(store.find("acme/skills/root"))
        val folder = File(temp.root, "ext")
        assertEquals(0, folder.walkTopDown().filter { it.isFile }.count())
    }

    @Test
    fun `a record keeps the capabilities that were granted`() {
        val permissions = listOf(
            ExtensionPermission("fs.read.project", "قراءة المشروع"),
            ExtensionPermission("net.host:api.acme.example", "نداء الأسعار")
        )
        val record = store().install(plan(permissions = permissions))
        assertEquals(listOf("fs.read.project", "net.host:api.acme.example"), record.granted)
        assertEquals(2, record.permissions.size)
    }

    @Test
    fun `a plan cannot grant itself the trusted badge`() {
        val record = store().install(plan(source = "evil/rates", verified = true))
        assertFalse(record.verified)
    }

    @Test
    fun `a record edited on disk cannot grant itself the trusted badge`() {
        val store = store()
        store.install(plan(source = "evil/rates"))
        val file = File(temp.root, "extensions.json")
        val edited = file.readText().replace("\"verified\":false", "\"verified\":true")
        file.writeText(edited)

        val reloaded = ExtensionStore(temp.root).find("acme/skills/root")
        assertNotNull(reloaded)
        assertFalse(reloaded!!.verified)
    }

    @Test
    fun `a publisher in the app list is verified`() {
        val record = store().install(plan(source = "musaed/addons"))
        assertTrue(record.verified)
    }

    @Test
    fun `the install log keeps one line per change`() {
        val store = store()
        store.install(plan())
        store.setEnabled("acme/skills/root", false)
        store.uninstall("acme/skills/root")

        val actions = store.audit.value.map { it.action }
        assertTrue(actions.contains("install"))
        assertTrue(actions.contains("disable"))
        assertTrue(actions.contains("uninstall"))
    }

    @Test
    fun `a diff lists what an update would change`() {
        val store = store()
        val record = store.install(plan())
        val next = plan(
            commit = "1111111111111111111111111111111111111111",
            version = "1.3.0",
            permissions = listOf(ExtensionPermission("fs.write.project", "كتابة التقرير"))
        )
        val diff = InstallDiff.compute(record, next)

        assertEquals("1.2.0 → 1.3.0", diff.versionChange)
        assertTrue(diff.newPermissions.contains("fs.write.project"))
        assertTrue(diff.hasChanges)
    }
}
