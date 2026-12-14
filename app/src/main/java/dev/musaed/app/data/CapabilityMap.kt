package dev.musaed.app.data

import dev.musaed.app.data.python.PythonTool
import dev.musaed.app.data.reconcile.ReconcileTool
import dev.musaed.app.data.scale.ScaleTools

/**
 * What this app can do, in the order to try it, and what to try when the first way does not work.
 *
 * A tool that fails and names no alternative leaves the model one thing to do with the failure:
 * report it. That is how a single unreadable PDF ends a turn that had two other ways to read the
 * same file. So every job shape here names the tools that can serve it in order, and a failure
 * comes back carrying the next call to make and the reason it is worth making.
 *
 * It lives in code and not in the prompt because the prompt is advice: the routes are what the app
 * can actually do, a test holds every name in them to a tool that exists, and the same failure
 * gives the same answer every time.
 *
 * Two rules the map keeps:
 *
 * - **No route lowers the bar.** A shape carries the floor its result has to clear, and a route
 *   says which floor it can meet. A workbook the user will read needs formulas, number formats and
 *   colours; write_rows draws a fixed set of styles and none of the rest, so it is never offered as
 *   the way out of a formatted job. run_python with openpyxl is, and it is the only one.
 * - **The end is stated.** Every shape ends with the reason there is nothing left, so an exhausted
 *   turn says what the wall is instead of going quiet.
 */
object CapabilityMap {

    /** What a job needs before it counts as done. A fallback may never drop below it. */
    enum class Floor {
        /** Any correct result will do: the numbers, the rows, the text. */
        ANY,

        /** A table the user will read: typed cells, the palette, widths, a freeze cell. */
        PRESENTABLE,

        /** A workbook that matches a design: formulas, number formats, colours, row heights. */
        FORMATTED
    }

    /**
     * One way to do a job. [meets] is the highest floor this route can clear, so a route is only
     * ever offered to a shape whose floor it reaches.
     */
    data class Route(val tool: String, val why: String, val meets: Floor = Floor.FORMATTED)

    /**
     * One kind of job: the routes in the order they should be tried, the bar the result has to
     * clear, and what to say when every route has been tried.
     */
    data class Shape(
        val name: String,
        val floor: Floor,
        val routes: List<Route>,
        val wall: String
    )

    private fun route(tool: String, why: String, meets: Floor = Floor.FORMATTED) =
        Route(tool, why, meets)

    val shapes: List<Shape> = listOf(
        Shape(
            name = "read a PDF",
            floor = Floor.ANY,
            routes = listOf(
                route(ScaleTools.PDF_PAGES, "reads a page range of the PDF directly and says what is on it"),
                route(PythonTool.TOOL, "opens the same PDF with pdfplumber, page by page, when the page reader cannot")
            ),
            wall = "a PDF with no text layer - a scan or a photograph of a page - has nothing to read, " +
                "and no OCR ships with this app."
        ),
        Shape(
            name = "read a workbook",
            floor = Floor.ANY,
            routes = listOf(
                route(ScaleTools.PROFILE, "describes the sheets and columns, which is enough to see whether the file opened at all"),
                route(ScaleTools.READ_ROWS, "reads a page of rows out of the workbook"),
                route(PythonTool.TOOL, "opens the same workbook with openpyxl when the row reader cannot")
            ),
            wall = "openpyxl reads .xlsx and .xlsm only: an older .xls, or an encrypted workbook " +
                "without its password, has no route here."
        ),
        Shape(
            name = "read a table",
            floor = Floor.ANY,
            routes = listOf(
                route(ScaleTools.PROFILE, "names the columns and shows example values"),
                route(ScaleTools.READ_ROWS, "reads a page of rows"),
                route(PythonTool.TOOL, "reads the same file with pandas when the row reader cannot")
            ),
            wall = "a text file with no delimiter this app recognises, or one in an encoding it " +
                "cannot decode, has nothing left to try."
        ),
        Shape(
            name = "find rows",
            floor = Floor.ANY,
            routes = listOf(
                route(ScaleTools.QUERY_ROWS, "filters and pages the rows in code"),
                route(ScaleTools.AGGREGATE, "counts or sums the same filter instead of listing it"),
                route(PythonTool.TOOL, "does the same with pandas when both readers refuse the file")
            ),
            wall = "the filter is the limit here, not the tool: what is left is a different filter."
        ),
        Shape(
            name = "match two files",
            floor = Floor.ANY,
            routes = listOf(
                route(ReconcileTool.TOOL, "matches the two files in code and writes the workbook itself"),
                route(ScaleTools.JOIN, "joins the two files on a key column and reports what matched"),
                route(PythonTool.TOOL, "does the same with pandas.merge when neither of the others can read the files")
            ),
            wall = "two files that share no key column cannot be matched by any tool: the keys have " +
                "to be worked out first."
        ),
        Shape(
            name = "write a table",
            floor = Floor.PRESENTABLE,
            routes = listOf(
                route(ScaleTools.WRITE_QUERY, "writes the rows straight out of the source file, without passing through the model", Floor.PRESENTABLE),
                route(ScaleTools.WRITE_ROWS, "writes rows the model worked out, with typed cells and the app's palette", Floor.PRESENTABLE),
                route(PythonTool.TOOL, "builds the same file with openpyxl when the writers refuse it")
            ),
            wall = "the rows themselves are the limit: nothing here invents the figures."
        ),
        Shape(
            name = "write a workbook to a design",
            floor = Floor.FORMATTED,
            routes = listOf(
                route(PythonTool.TOOL, "builds the workbook with openpyxl: formulas, number formats, " +
                    "fills, row heights, merged cells, any layout asked for")
            ),
            wall = "a workbook that has to match a design exactly is openpyxl's job, and run_python " +
                "is the only route to it."
        ),
        Shape(
            name = "write text",
            floor = Floor.ANY,
            routes = listOf(
                route(ArtifactWriter.TOOL, "writes plain text rows to a .csv or a one-sheet .xlsx", Floor.ANY),
                route(ScaleTools.WRITE_ROWS, "writes the same rows as a real workbook", Floor.PRESENTABLE),
                route(PythonTool.TOOL, "writes the file in code when both writers refuse it")
            ),
            wall = "the content is the limit: an empty result is not a file."
        )
    )

    /**
     * The call to make after [tool] came back with [kind].
     *
     * Nothing matched is not the same as nothing worked: an empty filter result sends the model
     * back to the file's own columns, not to a second tool that would filter the same wrong name.
     * Null means this app has no other route, and the caller says so in the result.
     */
    fun next(tool: String, kind: McpFailureKind? = null): Route? {
        if (kind == McpFailureKind.EMPTY && tool in SEARCHING) {
            return Route(
                ScaleTools.PROFILE,
                "the filter matched nothing, so the column or the value in it is probably not the one in the file - " +
                    "profile_file lists the real columns and example values",
                Floor.ANY
            )
        }
        val shape = shapeOf(tool) ?: return null
        val index = shape.routes.indexOfFirst { it.tool == tool }
        if (index < 0) return null
        return shape.routes.drop(index + 1).firstOrNull { it.meets >= shape.floor }
    }

    /** The shape a tool belongs to, first in the list when a tool serves more than one. */
    fun shapeOf(tool: String): Shape? = shapes.firstOrNull { shape -> shape.routes.any { it.tool == tool } }

    /** What to say when [tool] has no route left, so a dead end is a sentence and not a silence. */
    fun wall(tool: String): String = when {
        tool == PythonTool.TOOL -> "run_python is the last route this app has: it is the code path, " +
            "and there is nothing behind it."
        else -> shapeOf(tool)?.wall ?: "this is the last route this app has for that job."
    }

    /** The tools whose empty result is a filter problem rather than a tool problem. */
    private val SEARCHING = setOf(
        ScaleTools.QUERY_ROWS,
        ScaleTools.AGGREGATE,
        ScaleTools.JOIN,
        ScaleTools.READ_ROWS,
        ScaleTools.WRITE_QUERY
    )
}
