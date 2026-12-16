package dev.musaed.app.data

/**
 * The app's own last line when the model cannot give one.
 *
 * What happened on the paired benchmark: the round cap ended a turn with «وقفت عند حد 40 جولة
 * أدوات» and nothing else. The model is already asked once more with no tools offered, which is
 * right, but when that closing call failed or came back empty the turn ended on a status line, and
 * a person watching got a stopped spinner with no idea that three files were sitting in Files.
 *
 * So the app says it itself, from what it knows for certain: why the turn stopped, which files this
 * turn actually wrote into this conversation, and how many steps ran. It never claims a result it
 * does not have: with nothing written and no steps, it says exactly that.
 */
object TurnCloseout {

    fun text(reason: String, files: List<String>, steps: Int): String {
        val head = reason.trim().trimEnd('.', '،').ifBlank { "الدور وقف" }
        val written = files.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        return buildString {
            append(head).append('.')
            when {
                written.isEmpty() && steps <= 0 ->
                    append(" مفيش ملف اتكتب ولا خطوة اتسجلت قبل الوقفة، فمفيش حاجة أقدر أوريهالك من الدور ده.")

                written.isEmpty() ->
                    append(" اتسجلت ${ArabicCount.steps(steps)} قبل الوقفة، ومفيش ملف اتكتب.")

                else -> {
                    append(" اللي اتكتب في الملفات: ")
                    append(written.joinToString("، "))
                    append('.')
                    if (steps > 0) append(" واتسجلت ${ArabicCount.steps(steps)} في الشريط.")
                }
            }
            append(" قولي أكمل منين وأنا أكمل من اللي اتعمل.")
        }
    }
}
