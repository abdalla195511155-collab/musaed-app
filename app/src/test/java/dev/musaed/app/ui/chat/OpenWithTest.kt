package dev.musaed.app.ui.chat

import dev.musaed.app.data.Artifact
import dev.musaed.app.data.ArtifactKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the open-with sheet lists and in what order, without a phone. */
class OpenWithTest {

    private fun viewer(packageName: String, label: String) = Viewer(packageName, label)

    @Test
    fun theDesignsFourComeFirstInTheDesignsOrder() {
        val ranked = OpenWith.rank(
            listOf(
                viewer("com.google.android.apps.docs", "Drive"),
                viewer("com.example.viewer", "Any Viewer"),
                viewer("cn.wps.moffice_eng", "WPS Office"),
                viewer("com.google.android.apps.docs.editors.sheets", "Google Sheets"),
                viewer("com.microsoft.office.excel", "Microsoft Excel")
            )
        )
        assertEquals(
            listOf(
                "com.microsoft.office.excel",
                "com.google.android.apps.docs.editors.sheets",
                "cn.wps.moffice_eng",
                "com.google.android.apps.docs",
                "com.example.viewer"
            ),
            ranked.map { it.packageName }
        )
    }

    @Test
    fun aPhoneWithOneOfThemListsThatOneAndNothingElse() {
        val only = listOf(viewer("com.microsoft.office.excel", "Excel"))
        assertEquals(1, OpenWith.rank(only).size)
        assertEquals("com.microsoft.office.excel", OpenWith.best(only))
    }

    @Test
    fun theBrandsOwnNameIsUsedWhenThePackageIsOneOfTheFour() {
        assertEquals("Microsoft Excel", OpenWith.labelOf(viewer("com.microsoft.office.excel", "Excel (ar)")))
        // Anything else keeps the name the device gave it.
        assertEquals("Any Viewer", OpenWith.labelOf(viewer("com.example.viewer", "Any Viewer")))
    }

    @Test
    fun aPhoneWithNothingThatCanOpenItHasNoBest() {
        assertNull(OpenWith.best(emptyList()))
        assertEquals(emptyList<Viewer>(), OpenWith.rank(emptyList()))
    }

    @Test
    fun theLineUnderTheTitleNamesTheFileAndItsFormat() {
        val artifact = Artifact(
            id = "a1",
            name = "تقرير المطابقة يناير 2026.xlsx",
            kind = ArtifactKind.DOCUMENT,
            mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            sizeBytes = 24_576
        )
        assertEquals("تقرير المطابقة يناير 2026.xlsx · XLSX", OpenWith.subtitle(artifact))
    }

    @Test
    fun aFileWithNoFormatIsJustItsName() {
        val artifact = Artifact(id = "a2", name = "receipt", kind = ArtifactKind.DOCUMENT, mime = "text/plain")
        assertEquals("receipt", OpenWith.subtitle(artifact))
    }
}
