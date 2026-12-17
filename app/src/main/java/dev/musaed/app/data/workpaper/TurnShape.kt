package dev.musaed.app.data.workpaper

/**
 * What the request said about the workbook, read once at the top of the turn and carried down to
 * every route that can write a file.
 *
 * It is passed as an argument rather than held in a field on purpose. A declared shape is a fact
 * about one turn: held in a field, a second turn would inherit the first one's shape and have a
 * correct workbook refused over words nobody said in it, and the refusal would name a sheet the
 * user never asked for.
 *
 * [declared] is the shape the request named in its own words, or null when it named none.
 * [allowCsv] is true only when the request itself allows a CSV: changing the format to escape a
 * refused workbook is the walk-around the gate exists to stop.
 */
data class TurnShape(
    val declared: DeclaredShape? = null,
    val allowCsv: Boolean = false
) {
    companion object {
        /** Reads both facts out of the request's own words. */
        fun from(request: String): TurnShape = TurnShape(
            declared = DeclaredShape.from(request),
            allowCsv = request.contains("csv", ignoreCase = true) ||
                request.contains("سي إس في")
        )
    }
}
