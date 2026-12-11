package dev.musaed.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream

/** The content store: one blob per distinct content, addressed by its SHA-256. */
class ContentStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val store: ContentStore get() = ContentStore(tmp.root)

    private fun put(text: String) = store.put(ByteArrayInputStream(text.toByteArray()))

    @Test
    fun `the hash is the SHA-256 of the bytes`() {
        val stored = put("hello")

        // The published SHA-256 of "hello".
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", stored.sha256)
        assertEquals(5L, stored.sizeBytes)
    }

    @Test
    fun `the same bytes twice are stored once`() {
        val first = put("نفس المحتوى")
        val second = put("نفس المحتوى")

        assertEquals(first.sha256, second.sha256)
        assertEquals(1, store.blobCount())
        assertEquals(first.sha256, store.file(second.sha256).name)
        assertTrue(store.has(first.sha256))
        assertEquals("نفس المحتوى", store.file(second.sha256).readText())
    }

    @Test
    fun `different bytes are different blobs`() {
        put("one")
        put("two")

        assertEquals(2, store.blobCount())
    }

    @Test
    fun `discarding a blob removes only that one`() {
        val keep = put("keep")
        val drop = put("drop")

        store.discard(drop.sha256)

        assertFalse(store.has(drop.sha256))
        assertTrue(store.has(keep.sha256))
        assertEquals(1, store.blobCount())
    }
}
