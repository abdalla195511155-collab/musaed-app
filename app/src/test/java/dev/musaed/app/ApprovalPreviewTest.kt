package dev.musaed.app

import dev.musaed.app.data.ApprovalPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalPreviewTest {

    @Test
    fun flattensOneLevelOfNesting() {
        val preview = ApprovalPreview.preview("""{"body":{"title":"Hello","draft":false}}""")
        assertEquals(listOf("body.title", "body.draft"), preview.fields.map { it.name })
        assertEquals("Hello", preview.fields[0].value)
        assertEquals("false", preview.fields[1].value)
    }

    @Test
    fun joinsPrimitiveArrays() {
        val preview = ApprovalPreview.preview("""{"labels":["a","b","c"]}""")
        assertEquals("a, b, c", preview.fields.single().value)
    }

    @Test
    fun truncatesLongValues() {
        val long = "x".repeat(400)
        val value = ApprovalPreview.preview("""{"text":"$long"}""").fields.single().value
        assertTrue(value.length <= 144)
        assertTrue(value.endsWith("..."))
    }

    @Test
    fun collapsesNewlines() {
        val value = ApprovalPreview.preview("""{"text":"line one\nline two"}""").fields.single().value
        assertEquals("line one line two", value)
    }

    @Test
    fun capsFieldsAndReportsTheRest() {
        val body = (1..12).joinToString(",") { "\"f$it\":$it" }
        val preview = ApprovalPreview.preview("{$body}")
        assertEquals(8, preview.fields.size)
        assertEquals(4, preview.hidden)
    }

    @Test
    fun badJsonIsEmptyRatherThanThrowing() {
        assertTrue(ApprovalPreview.preview("not json at all").isEmpty)
        assertTrue(ApprovalPreview.preview("{}").isEmpty)
        assertEquals("{}", ApprovalPreview.preview("""{"a":{}}""").fields.single().value)
    }
}
