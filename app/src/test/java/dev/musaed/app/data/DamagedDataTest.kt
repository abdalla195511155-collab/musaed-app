package dev.musaed.app.data

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * What the app does with a file on disk that is not what it wrote.
 *
 * The old reader answered null for "nothing saved" and "something saved but unreadable" alike, and
 * every store turned that into an empty list, so a damaged index looked like a fresh install: the
 * user's chats or files appeared deleted with nothing on screen. These cases pin the three answers
 * apart, and pin the copy that is kept before a store starts empty.
 */
class DamagedDataTest {

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("damaged").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun `nothing saved is missing, not damage`() {
        assertTrue(JsonFile.load(File(dir, "never.json")) is StoredText.Missing)
    }

    @Test
    fun `an empty file with no backup is a first write that never finished`() {
        val file = File(dir, "blank.json").apply { writeText("") }
        assertTrue(JsonFile.load(file) is StoredText.Missing)
    }

    @Test
    fun `a file that cannot be read and no backup is damage`() {
        // A directory where the file should be: it exists, and reading it throws.
        val file = File(dir, "store.json").apply { mkdirs() }
        assertTrue(JsonFile.load(file) is StoredText.Damaged)
    }

    @Test
    fun `an unreadable main file still reads its backup`() {
        val file = File(dir, "store.json")
        JsonFile.writeAtomic(file, """["saved"]""")
        JsonFile.writeAtomic(file, """["newer"]""")
        file.writeText("")
        val loaded = JsonFile.load(file)
        assertTrue(loaded is StoredText.Ok)
        assertEquals("""["saved"]""", (loaded as StoredText.Ok).text)
    }

    @Test
    fun `a store whose file is not the JSON it wrote reports damage and keeps the bytes`() {
        val file = File(dir, "files.json").apply { writeText("{ this is not the list we wrote }") }

        val store = FileRecordStore(file)

        val report = store.damaged.value
        assertNotNull("the store has to know its file was damaged", report)
        assertEquals("الملفات", report!!.what)
        assertTrue("the list starts empty rather than pretending", store.all().isEmpty())
        val kept = report.kept
        assertNotNull("the damaged bytes have to be kept before the store starts empty", kept)
        assertEquals(
            "the copy is the same bytes as the file that could not be read",
            file.readText(),
            kept!!.readText()
        )
        assertTrue("the copy is named so the user can find it", kept.name.contains(".damaged-"))
    }

    @Test
    fun `dismissing the report keeps the copy on disk`() {
        val file = File(dir, "files.json").apply { writeText("not json") }
        val store = FileRecordStore(file)
        val kept = store.damaged.value!!.kept!!

        store.dismissDamage()

        assertNull("the banner is gone", store.damaged.value)
        assertTrue("but the bytes are still there", kept.isFile)
        assertEquals("not json", kept.readText())
    }

    @Test
    fun `the kept copies are listed from the folder, so they can be found again`() {
        val file = File(dir, "files.json").apply { writeText("not json") }
        val store = FileRecordStore(file)
        val kept = store.damaged.value!!.kept!!

        val copies = DamagedData.copies(dir)

        assertEquals(1, copies.size)
        assertEquals(kept.name, copies.first().name)
    }

    @Test
    fun `a healthy store reports nothing`() {
        val store = FileRecordStore(File(dir, "files.json"))
        store.add(
            FileRecord(
                displayName = "statement",
                originalName = "statement.pdf",
                mime = "application/pdf",
                sizeBytes = 10,
                sha256 = "abc",
                storagePath = File(dir, "statement.pdf").apply { writeText("x".repeat(10)) }.absolutePath
            )
        )

        val reopened = FileRecordStore(File(dir, "files.json"))

        assertNull("a readable file is not damage", reopened.damaged.value)
        assertEquals(1, reopened.all().size)
    }
}
