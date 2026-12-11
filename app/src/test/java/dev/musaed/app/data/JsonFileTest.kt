package dev.musaed.app.data

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class JsonFileTest {

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("jsonfile").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun `round trips and leaves no temp file behind`() {
        val file = File(dir, "store.json")
        JsonFile.writeAtomic(file, """{"a":1}""")
        assertEquals("""{"a":1}""", JsonFile.read(file))
        assertTrue(File(dir, "store.json.tmp").let { !it.exists() })
    }

    @Test
    fun `a second write keeps the first as a backup`() {
        val file = File(dir, "store.json")
        JsonFile.writeAtomic(file, "first")
        JsonFile.writeAtomic(file, "second")
        assertEquals("second", JsonFile.read(file))
        assertEquals("first", File(dir, "store.json.bak").readText())
    }

    @Test
    fun `a truncated main file falls back to the backup`() {
        val file = File(dir, "store.json")
        JsonFile.writeAtomic(file, """["saved"]""")
        JsonFile.writeAtomic(file, """["newer"]""")
        file.writeText("") // what a crash mid-write leaves behind
        assertEquals("""["saved"]""", JsonFile.read(file))
    }

    @Test
    fun `nothing saved reads as null rather than empty text`() {
        assertNull(JsonFile.read(File(dir, "missing.json")))
        val blank = File(dir, "blank.json").apply { writeText("") }
        assertNull(JsonFile.read(blank))
    }
}
