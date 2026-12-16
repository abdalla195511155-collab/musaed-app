package dev.musaed.app.data.search

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The index itself: one row per file, a full-text table over the normalised text, and the answers
 * the Files screen draws.
 *
 * The break this covers: a search that finds a file only when it is spelled exactly like the file,
 * and an empty answer that does not say whether nothing matched or nothing could be searched.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FileIndexTest {

    private lateinit var index: FileIndex

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.cacheDir, "file-index-test").apply {
            deleteRecursively()
            mkdirs()
        }
        index = FileIndex(File(dir, "index.db"))
    }

    private fun text(
        id: String,
        name: String,
        body: String,
        source: String = FileIndex.SOURCE_FILE
    ) = FileIndex.Entry(
        fileId = id,
        source = source,
        name = name,
        mime = "text/plain",
        state = FileIndex.STATE_INDEXED,
        reason = "",
        content = StoredContent(kind = StoredContent.Kind.TEXT, text = body)
    )

    @Test
    fun `a word inside a file is found however it was spelled`() {
        index.put(text("f1", "كشف الحساب", "إجمالي الفاتورة 1450.75 جنيه\nمدفوع"))

        val hits = index.search("فاتوره")

        assertEquals(1, hits.size)
        assertEquals("f1", hits.first().fileId)
        assertTrue(
            "the snippet shows the text as it was written: ${hits.first().snippet}",
            hits.first().snippet.contains("الفاتورة")
        )
    }

    @Test
    fun `a file with no text is found by its name and says why it has none`() {
        index.put(
            FileIndex.Entry(
                fileId = "f2",
                source = FileIndex.SOURCE_FILE,
                name = "كشف مصور",
                mime = "application/pdf",
                state = FileIndex.STATE_NO_TEXT,
                reason = "مفيش نص اتقرا من الـPDF، ده محتاج OCR.",
                content = StoredContent(
                    kind = StoredContent.Kind.BINARY,
                    why = "مفيش نص اتقرا من الـPDF، ده محتاج OCR."
                )
            )
        )

        val byName = index.search("كشف")
        assertEquals("a file the user named has to be findable by that name", 1, byName.size)
        assertTrue("the row says why: ${byName.first().reason}", byName.first().reason.contains("OCR"))
        assertTrue("a word that is not in it finds nothing", index.search("فاتوره").isEmpty())
    }

    @Test
    fun `writing the same file twice leaves one row and one result`() {
        index.put(text("f1", "كشف", "النسخة الأولى"))
        index.put(text("f1", "كشف", "النسخة التانية"))

        assertEquals(1, index.search("النسخه").size)
        assertEquals("النسخة التانية", index.content("f1")!!.text)
    }

    @Test
    fun `the text comes back out of the index as it went in`() {
        index.put(text("f1", "كشف الحساب", "سطر أول\nسطر تاني"))

        val stored = index.content("f1")

        assertNotNull(stored)
        assertEquals(StoredContent.Kind.TEXT, stored!!.kind)
        assertEquals("سطر أول\nسطر تاني", stored.text)
        assertNull("a file that was never read has no text", index.content("nope"))
    }

    @Test
    fun `forgetting a file takes it out of the search`() {
        index.put(text("f1", "كشف الحساب", "الفاتورة 1450"))
        assertTrue(index.has("f1"))

        index.forget("f1")

        assertTrue(index.search("فاتوره").isEmpty())
        assertNull(index.content("f1"))
        assertEquals(emptySet<String>(), index.knownIds())
    }

    @Test
    fun `the counts say what was read, what had no text, and what failed`() {
        index.put(text("f1", "كشف", "الفاتورة 1450"))
        index.put(
            FileIndex.Entry(
                fileId = "f2",
                source = FileIndex.SOURCE_FILE,
                name = "صورة",
                mime = "image/png",
                state = FileIndex.STATE_NO_TEXT,
                reason = "صورة",
                content = StoredContent(kind = StoredContent.Kind.BINARY, why = "صورة")
            )
        )
        index.put(
            FileIndex.Entry(
                fileId = "f3",
                source = FileIndex.SOURCE_FILE,
                name = "ناقص",
                mime = "application/pdf",
                state = FileIndex.STATE_FAILED,
                reason = "مقدرتش أقراه",
                content = StoredContent.empty()
            )
        )

        val stats = index.stats()

        assertEquals(1, stats.indexed)
        assertEquals(1, stats.noText)
        assertEquals(1, stats.failed)
        assertEquals(3, stats.total)
        assertEquals(3, index.knownIds().size)
    }

    @Test
    fun `the outputs the assistant wrote are in the same index as the user's files`() {
        index.put(text("a1", "تقرير.csv", "بند,مبلغ\nإيجار,3000", source = FileIndex.SOURCE_ARTIFACT))

        val hits = index.search("ايجار")

        assertEquals(1, hits.size)
        assertEquals(FileIndex.SOURCE_ARTIFACT, hits.first().source)
    }

    @Test
    fun `a query with nothing searchable in it answers nothing, and does not throw`() {
        index.put(text("f1", "كشف", "الفاتورة 1450"))

        assertTrue(index.search("   ").isEmpty())
        assertTrue(index.search("،،،").isEmpty())
    }
}
