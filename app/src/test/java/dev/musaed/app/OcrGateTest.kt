package dev.musaed.app

import dev.musaed.app.data.ocr.OcrGate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gate that decides whether a page that was read is kept.
 *
 * Two real readings from the emulator run are the fixtures here: the clean statement page (kept)
 * and the blurred photo of it (fifty characters of noise, dropped). A page of prose with no
 * figures at all is kept, because reading a document and throwing it away is a different mistake.
 */
class OcrGateTest {

    private val statementPage = """
        رقم الحساب: 608010169076001
        الفترة: من 01/09/2026 إلى 30/09/2026
        01/09/2026 رصيد افتتاحي 18,420.00
        02/09/2026 تحويل وارد من شركة النور 5,000.00 23,420.00
        03/09/2026 شراء نقاط بيع، بنده 1,250.75 22,169.25
        الرصيد الختامي: 29,660.55
    """.trimIndent()

    private val blurredPhoto = "wien ‏ا‎ 14;05jl sc 1.250.75"

    @Test
    fun aStatementPageIsKept() {
        val page = OcrGate.judge(0, statementPage)
        assertTrue(page.kept)
        assertTrue(page.reason.isEmpty())
    }

    @Test
    fun aBlurredPhotoIsDroppedAndSaysWhy() {
        val page = OcrGate.judge(0, blurredPhoto)
        assertFalse(page.kept)
        assertTrue(page.reason.isNotBlank())
    }

    @Test
    fun anEmptyReadingIsDropped() {
        assertFalse(OcrGate.judge(0, "").kept)
        assertFalse(OcrGate.judge(0, "   \n\n  ").kept)
    }

    @Test
    fun aPageOfProseWithNoFiguresIsStillKept() {
        val prose = "هذا الكشف صادر آلياً ولا يحتاج إلى توقيع. في حال وجود أي استفسار يرجى " +
            "مراجعة أقرب فرع أو الاتصال بخدمة العملاء على الرقم الموحد خلال أوقات العمل الرسمية."
        val page = OcrGate.judge(0, prose)
        assertTrue(page.kept)
    }

    @Test
    fun aPageWithFiguresButNoDatesIsKept() {
        val table = "مدين 1,250.75 342.00 3,000.00 25.00 486.30 4,497.40 5,000.00 2,500.00"
        assertTrue(OcrGate.judge(0, table).kept)
    }

    @Test
    fun theSameRuleAppliesToEveryPageOfADocument() {
        val pages = listOf(
            dev.musaed.app.data.ocr.OcrPage(index = 0, text = statementPage),
            dev.musaed.app.data.ocr.OcrPage(index = 1, text = blurredPhoto)
        )
        val judged = OcrGate.keep(pages)
        assertTrue(judged[0].kept)
        assertFalse(judged[1].kept)
    }
}
