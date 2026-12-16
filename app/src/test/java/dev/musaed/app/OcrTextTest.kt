package dev.musaed.app

import dev.musaed.app.data.ocr.OcrText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The folding that happens between a recognizer's output and anything that compares it to a figure.
 *
 * A statement read back correctly but written with Arabic-Indic digits is right about the number
 * and wrong about every comparison made against it, so this is where "correct" becomes "matchable".
 */
class OcrTextTest {

    @Test
    fun arabicIndicDigitsBecomeTheSameNumber() {
        assertEquals("1250.75", OcrText.foldDigits("١٢٥٠.٧٥"))
        assertEquals("18420.00", OcrText.foldDigits("١٨٤٢٠.٠٠"))
    }

    @Test
    fun persianDigitsBecomeTheSameNumber() {
        assertEquals("4497.40", OcrText.foldDigits("۴۴۹۷.۴۰"))
    }

    @Test
    fun bidiMarksAreRemovedAndLeaveTheTextAlone() {
        val withMarks = "\u200fSA44 8000\u200e 0000 6080 1016 9076\u200f"
        assertEquals("SA44 8000 0000 6080 1016 9076", OcrText.stripBidi(withMarks))
    }

    @Test
    fun amountsAreFoldedAndTheirThousandsSeparatorDropped() {
        assertEquals(
            listOf("1250.75", "18420.00", "5000.00"),
            OcrText.amounts("مدين 1,250.75 ثم 18,420.00 ثم 5,000.00")
        )
    }

    @Test
    fun anAmountWithArabicDigitsIsTheSameAmount() {
        assertEquals(listOf("1250.75"), OcrText.amounts("١,٢٥٠.٧٥"))
    }

    @Test
    fun datesArePaddedSoOneDayIsOneString() {
        assertEquals(listOf("01/09/2026", "24/09/2026"), OcrText.dates("01/09/2026 و 24/9/2026"))
    }

    @Test
    fun accountDigitsSurviveAReadingWithSpaces() {
        assertEquals("608010169076001", OcrText.digitsOnly("6080 1016 9076 001"))
        assertEquals(listOf("608010169076001"), OcrText.digitRuns("الحساب 608010169076001"))
    }

    @Test
    fun aPdfWithNoTextLayerIsAScan() {
        assertTrue(OcrText.looksLikeScan(null))
        assertTrue(OcrText.looksLikeScan(""))
        assertTrue(OcrText.looksLikeScan("   \n  "))
        // A scan with a stamp or a header still has to be read from its pixels.
        assertTrue(OcrText.looksLikeScan("صفحة 1"))
    }

    @Test
    fun aRealTextLayerIsNotAScan() {
        val page = "التاريخ البيان مدين دائن الرصيد 01/09/2026 رصيد افتتاحي 18,420.00"
        assertFalse(OcrText.looksLikeScan(page))
    }

    @Test
    fun normalizingKeepsLinesAndCollapsesSpaces() {
        assertEquals("سطر أول\nسطر تاني", OcrText.normalize("سطر   أول\n   سطر تاني  "))
    }
}
