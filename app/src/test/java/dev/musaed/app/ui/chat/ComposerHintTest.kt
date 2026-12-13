package dev.musaed.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** The line under the composer: the map's two sentences, and a count that stays true. */
class ComposerHintTest {

    @Test
    fun anEmptyComposerSaysWhereSkillsAndFilesComeFrom() {
        assertEquals("من زر الإضافة تختار مهارة أو ترفق ملف", ComposerHint.line(0, 0))
    }

    @Test
    fun oneSkillAndOneFileUseTheMapsOwnSentence() {
        assertEquals("مهارة واحدة وملف واحد — باثنين فوق", ComposerHint.line(1, 1))
    }

    @Test
    fun everyOtherCombinationCountsWhatIsReallyThere() {
        assertEquals("مهارة واحدة فوق", ComposerHint.line(1, 0))
        assertEquals("ملفين فوق", ComposerHint.line(0, 2))
        assertEquals("3 مهارات وملف واحد فوق", ComposerHint.line(3, 1))
        assertEquals("مهارتين و4 ملفات فوق", ComposerHint.line(2, 4))
        assertEquals("12 مهارة و11 ملف فوق", ComposerHint.line(12, 11))
    }
}
