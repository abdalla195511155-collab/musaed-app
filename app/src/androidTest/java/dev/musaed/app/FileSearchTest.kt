package dev.musaed.app

import dev.musaed.app.data.search.FileIndex
import dev.musaed.app.data.search.StoredContent
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The search on a real device: the full-text table is real SQLite there, and the Files screen has
 * to answer a query with the file that holds the word.
 *
 * The JVM suite proves the rules; this proves the platform builds the table the rules assume. If
 * it does not, the app still answers from a scan, but nobody would know the fast path was never
 * used, so the engine is asserted here rather than assumed.
 */
class FileSearchTest : AppUiTest() {

    override val startRoute: String get() = "files"

    override fun onBeforeLaunch() {
        skipOnboarding()
        seedKey()
    }

    @Test
    fun thePlatformBuildsTheFullTextTable() {
        val dir = File(app.cacheDir, "search-engine-test").apply {
            deleteRecursively()
            mkdirs()
        }
        val index = FileIndex(File(dir, "index.db"))
        index.put(
            FileIndex.Entry(
                fileId = "f1",
                source = FileIndex.SOURCE_FILE,
                name = "كشف الحساب",
                mime = "text/plain",
                state = FileIndex.STATE_INDEXED,
                reason = "",
                content = StoredContent(
                    kind = StoredContent.Kind.TEXT,
                    text = "إجمالي الفاتورة 1450.75 جنيه"
                )
            )
        )

        assertTrue("FTS4 with the unicode61 tokenizer has to exist on Android", index.ftsAvailable)
        val hits = index.search("فاتوره")
        assertEquals(1, hits.size)
        assertTrue(hits.first().snippet.contains("الفاتورة"))
    }

    @Test
    fun aWordInsideAFileIsFoundFromTheFilesScreen() {
        // A file the user brought in, holding a word that is not in its name.
        Graph.ingest.ingest("كشف الحساب.txt") {
            ByteArrayInputStream("فاتورة مورد\nالمبلغ 1450 جنيه\n".toByteArray())
        }
        awaitTrue(30_000) { Graph.fileWorkspace.status.value.indexed >= 1 }
        waitForText("كشف الحساب")

        typeIntoField(0, "فاتوره")

        // The results header names the query, and the row is the file that holds the word.
        waitForText("نتايج")
        waitForText("فاتورة مورد")
        shoot("search-hit")
    }

    @Test
    fun aQueryNothingHoldsSaysWhatWasSearched() {
        Graph.ingest.ingest("ملاحظات.txt") {
            ByteArrayInputStream("سطر أول\n".toByteArray())
        }
        awaitTrue(30_000) { Graph.fileWorkspace.status.value.indexed >= 1 }

        typeIntoField(0, "كلمه-مش-موجوده")

        waitForText("مفيش نتايج")
        waitForText("دورت في")
        shoot("search-empty")
    }

    /**
     * A file with no text at all is the honest reason a word is not found, and the screen says so.
     *
     * Without this line "no results" reads as "the app did not look". A picture is stored and shown
     * like any other file, and reading text out of a picture is OCR, which this build does not have,
     * so the answer has to name that instead of pretending the file was searched.
     */
    @Test
    fun aPictureIsNamedAsTheReasonTheWordIsNotThere() {
        Graph.ingest.ingest("صورة.png") { ByteArrayInputStream(png()) }
        awaitTrue(30_000) { Graph.fileWorkspace.status.value.noText >= 1 }
        waitForText("صورة")

        typeIntoField(0, "فاتوره")

        waitForText("مفيش نتايج")
        waitForText("مفيش فيهم نص يتقرا")
        shoot("search-no-text")
    }

    /** A real PNG header, so the app detects a picture from the bytes rather than a name. */
    private fun png(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        out.write(byteArrayOf(0x00, 0x00, 0x00, 0x0D))
        out.write("IHDR".toByteArray())
        out.write(ByteArray(13) { 0x01 })
        return out.toByteArray()
    }
}
