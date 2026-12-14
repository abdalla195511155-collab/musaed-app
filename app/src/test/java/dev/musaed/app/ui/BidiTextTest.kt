package dev.musaed.app.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two ways a Latin value keeps its own order inside an Arabic screen.
 *
 * Pure, so the wording a person ends up reading is asserted here instead of looked at on a
 * screenshot: a size that reads "B 31" and a path whose leading slash has travelled to the end are
 * exactly the two defects these cover.
 */
class BidiTextTest {

    @Test
    fun `a size is one value, isolated from the sentence around it`() {
        // LRI before it and PDI after it: what the paragraph sees is a single left-to-right object.
        assertEquals("\u206631 B\u2069", isolate("31 B"))
        assertEquals("\u206612 KB\u2069", isolate("12 KB"))
    }

    @Test
    fun `isolating keeps every character of the value and adds only the two marks`() {
        val value = "/finance/skills/reconciliation/SKILL.md"
        assertEquals(2 + value.length, isolate(value).length)
        assertEquals(value, isolate(value).removePrefix("\u2066").removeSuffix("\u2069"))
    }

    @Test
    fun `a whole Latin field takes its own direction instead`() {
        assertEquals(TextDirection.Ltr, TextStyle().ltr().textDirection)
    }

    @Test
    fun `a name that mixes Arabic and Latin is held together, and one script is left alone`() {
        val mixed = "كشف-مصروفات-رقم-1--a95bb68b-63917684.xlsx"
        assertEquals("\u2066$mixed\u2069", heldTogether(mixed))
        // A pure Latin or pure Arabic value is a single run already: nothing is added to it.
        assertEquals("gl.xlsx", heldTogether("gl.xlsx"))
        assertEquals("كشف الحساب", heldTogether("كشف الحساب"))
    }

    @Test
    fun `a step's title holds its value together and leaves its own words alone`() {
        val title = titleForDisplay("تحليل الملف · كشف-مصروفات-رقم-1--a95bb68b-63917684.xlsx")
        assertTrue(title.startsWith("تحليل الملف · "))
        assertTrue(title.contains("\u2066") && title.endsWith("\u2069"))
        // No value, or a value in one script: the title comes back exactly as it was.
        assertEquals("تحليل الملف", titleForDisplay("تحليل الملف"))
        assertEquals("تحليل الملف · gl.xlsx", titleForDisplay("تحليل الملف · gl.xlsx"))
    }

    @Test
    fun `a sentence keeps its own words and holds only the names in it`() {
        val name = "كشف-مصروفات-رقم-1--a95bb68b-63917684.xlsx"
        val sentence = "شوف الملفات المرفقة: $name، ونفّذ مهارة «journal-entry-prep» عليهم."
        val held = withNamesHeld(sentence, listOf(name))
        assertTrue(held.startsWith("شوف الملفات المرفقة: "))
        assertTrue(held.endsWith("عليهم."))
        assertTrue(held.contains("\u2066$name\u2069"))
    }

    @Test
    fun `a numbered Latin heading is a Latin paragraph`() {
        // The digit is not a strong character, so the first strong character decides, and in
        // "1. Expense Report Analysis" it is the E. Read as an Arabic paragraph, that heading put
        // the number at the end of the line and the full stop to its left, which is what the
        // answer on the phone read on 2026-12-13.
        assertTrue(latinFirst("1. Expense Report Analysis (كشف.xlsx)"))
        assertTrue(latinFirst("The workbook remains in the Files screen."))
        assertFalse(latinFirst("تحليل كشف المصروفات"))
        assertFalse(latinFirst("١. بند"))
        assertEquals(TextDirection.Ltr, TextStyle().forText("1. Expense Report Analysis").textDirection)
    }
}
