package dev.musaed.app

import dev.musaed.app.ui.MixedBidi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The body that proved the defect, taken word for word from run 50008040637 on 3fa3ce7.
 *
 * The chat drew it as «reconciliation successful. workbook generated with تم» with «: 4 sheets» on
 * the next line: the colon at the end of the English clause had taken the paragraph's direction and
 * started a line of its own. These assertions are the rule behind the fix, and the last one is the
 * guard that matters most: the isolate is drawing only and never changes the words.
 */
class MixedBidiTest {

    private val body = "تم reconciliation successful. workbook generated with 4 sheets:"

    @Test
    fun `the english clause is one isolated run, colon included`() {
        assertEquals(
            "تم ${MixedBidi.LRI}reconciliation successful. workbook generated with 4 sheets:${MixedBidi.PDI}",
            MixedBidi.isolate(body)
        )
    }

    @Test
    fun `an arabic paragraph with no latin is left exactly as it is`() {
        val arabic = "التسوية خلصت. افتح ملف التسوية من البطاقة."
        assertEquals(arabic, MixedBidi.isolate(arabic))
    }

    @Test
    fun `a latin paragraph is left alone, because its own direction is already right`() {
        val latin = "Reconciliation complete. The workbook has 4 sheets:"
        assertEquals(latin, MixedBidi.isolate(latin))
    }

    @Test
    fun `two clauses are isolated separately and the arabic between them is untouched`() {
        val text = "الملف reconciliation-f1-gl.xlsx جاهز"
        val isolated = MixedBidi.isolate(text)
        assertTrue("the file name is its own run: $isolated", isolated.contains("${MixedBidi.LRI}reconciliation-f1-gl.xlsx${MixedBidi.PDI}"))
        assertTrue("the Arabic is not inside an isolate: $isolated", isolated.startsWith("الملف "))
        assertTrue("and it ends as it was written: $isolated", isolated.endsWith(" جاهز"))
    }

    @Test
    fun `the isolate is invisible to the words that are stored or sent`() {
        val isolated = MixedBidi.isolate(body)
        assertEquals(body, isolated.replace(MixedBidi.LRI, "").replace(MixedBidi.PDI, ""))
    }

    @Test
    fun `a sentence final full stop after arabic is not pulled into the latin run`() {
        val text = "تم. reconciliation successful"
        val isolated = MixedBidi.isolate(text)
        assertTrue(
            "the full stop after the Arabic word stays outside the isolate: $isolated",
            isolated.startsWith("تم. ${MixedBidi.LRI}")
        )
    }
}
