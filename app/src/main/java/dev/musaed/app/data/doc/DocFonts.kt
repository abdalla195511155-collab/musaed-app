package dev.musaed.app.data.doc

/**
 * The fonts a document is written in, carried inside the app rather than asked of the phone.
 *
 * A PDF that names a font without embedding it renders in whatever the reader substitutes, and for
 * Arabic that substitution is usually a font with no Arabic at all: the page comes out as boxes, or
 * as disconnected letters. Amiri is bundled for exactly that reason - it is an Open Font License
 * Naskh face with the full Arabic Presentation Forms-B block, so the shaped glyphs this app writes
 * exist in the file that is embedded with them.
 *
 * They live in the app's Java resources, not its assets, so the same bytes load in the app and in
 * the JVM tests that check the shaping without a phone.
 */
internal class DocFonts(val regular: ByteArray, val bold: ByteArray) {

    companion object {
        const val REGULAR_RESOURCE = "fonts/Amiri-Regular.ttf"
        const val BOLD_RESOURCE = "fonts/Amiri-Bold.ttf"

        /** Loaded once: the files are half a megabyte each and never change while the app runs. */
        val bundled: DocFonts by lazy { load() }

        private fun load(): DocFonts {
            val loader = DocFonts::class.java.classLoader
                ?: error("no class loader, so the document fonts cannot be read")
            val regular = loader.getResourceAsStream(REGULAR_RESOURCE)?.use { it.readBytes() }
                ?: error("the document font $REGULAR_RESOURCE is missing from the app")
            val bold = loader.getResourceAsStream(BOLD_RESOURCE)?.use { it.readBytes() }
                ?: error("the document font $BOLD_RESOURCE is missing from the app")
            return DocFonts(regular, bold)
        }
    }
}
