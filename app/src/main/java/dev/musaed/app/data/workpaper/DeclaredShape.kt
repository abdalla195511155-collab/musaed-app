package dev.musaed.app.data.workpaper

/**
 * The shape a request asked for in its own words, when it asked for one.
 *
 * «اعمل ملف Excel فيه ورقة اسمها «المطابقة» ... وورقة «ملخص» ... وورقة «شهري»» is a person
 * specifying the workbook, and a gate that answers it with the skill's default four sheets would
 * refuse exactly the file he asked for. When a request states the shape, the request wins; when it
 * says nothing, the skill's default applies. What does not move either way is the arithmetic:
 * population, totals, statement integrity and the balance chain are about the figures, not the
 * arrangement, so a request that omits a sheet cannot be a way to escape them.
 */
data class DeclaredShape(val sheets: List<DeclaredSheet>) {

    /** One sheet the request named, and the columns it named for it. */
    data class DeclaredSheet(val name: String, val columns: List<String> = emptyList())

    val isEmpty: Boolean get() = sheets.isEmpty()

    companion object {

        /** The words that introduce a sheet, in the two languages the app is used in. */
        private val SHEET_LEADS = listOf(
            "ورقة اسمها", "ورقة اسمه", "ورقة باسم", "ورقة", "صفحة اسمها", "صفحة",
            "sheet named", "sheet called", "sheet", "tab named", "tab"
        )

        /** The words that introduce a column. */
        private val COLUMN_LEADS = listOf(
            "بعمود", "عمود", "بعمود اسمه", "column", "field"
        )

        /**
         * What the request declared, or null when it declared nothing.
         *
         * Only a quoted name counts: an unquoted mention of a sheet is prose, and reading prose as
         * a specification would turn a passing remark into a refusal.
         */
        fun from(request: String): DeclaredShape? {
            if (request.isBlank()) return null
            val found = ArrayList<DeclaredSheet>()
            val pattern = Regex("«([^»]{1,60})»|\"([^\"]{1,60})\"")
            for (match in pattern.findAll(request)) {
                val name = (match.groupValues[1].ifBlank { match.groupValues[2] }).trim()
                if (name.isEmpty()) continue
                val before = request.substring(maxOf(0, match.range.first - 24), match.range.first)
                    .lowercase()
                    .trim()
                val isColumn = COLUMN_LEADS.any { before.endsWith(it) || before.contains("$it ") }
                when {
                    isColumn -> {
                        val target = found.lastOrNull()
                        if (target != null) {
                            found[found.lastIndex] =
                                target.copy(columns = target.columns + name)
                        }
                    }
                    SHEET_LEADS.any { before.endsWith(it) || before.contains("$it ") } ->
                        found += DeclaredSheet(name)
                    // A quoted name with no lead word is the sheet a following «وورقة» belongs to,
                    // which is how the second and third sheets in a list are written.
                    found.isNotEmpty() -> Unit
                }
            }
            val sheets = found.distinctBy { normalise(it.name) }
            return if (sheets.isEmpty()) null else DeclaredShape(sheets)
        }

        /**
         * A name with its article and its plural taken off, so «المطابقة» and «مطابقة» are the
         * same intent. The picker uses the same idea, and a request that names a sheet in a
         * slightly different form must not be refused over the article on the front.
         */
        fun normalise(name: String): String {
            var text = name.trim().lowercase()
            if (text.length > 3 && text.startsWith("ال")) text = text.substring(2)
            for (suffix in listOf("ين", "ون", "ات", "ها", "هم", "ية", "ة", "s")) {
                if (text.length > suffix.length + 1 && text.endsWith(suffix)) {
                    text = text.dropLast(suffix.length)
                    break
                }
            }
            return text
        }
    }
}
