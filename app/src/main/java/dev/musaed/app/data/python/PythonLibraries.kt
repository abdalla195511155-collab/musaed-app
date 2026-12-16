package dev.musaed.app.data.python

import android.content.Context

/**
 * What the model is told it can import, generated from the build's own package list.
 *
 * Nothing told it before: it guessed an import, the guess failed, and a failed import costs a round
 * out of forty. The list of names and versions is written by the build (`writePythonManifest` in
 * app/build.gradle.kts, from the same list the pip installs use), so a package cannot ship without
 * being named here, and a package cannot be named here without shipping. The one-line purpose for
 * each name lives in this file, and a unit test fails if a shipped name has no line.
 */
object PythonLibraries {

    private const val ASSET = "python-libraries.txt"

    /**
     * One line per shipped package: what it is for, and - where it matters - what it is not for.
     * A model that knows `pdfminer.six` is pdfplumber's engine does not try to drive it directly.
     */
    internal val purposes: Map<String, String> = mapOf(
        "openpyxl" to "read and write .xlsx workbooks cell by cell, keeping number formats and formulas",
        "et_xmlfile" to "openpyxl's XML writer; openpyxl uses it, you do not",
        "pdfplumber" to "read text, tables and words out of a PDF page",
        "pdfminer.six" to "pdfplumber's engine; use pdfplumber instead",
        "Pillow" to "open, crop and resize images as PIL; there is no OCR in this app",
        "pandas" to "tables: read, filter, group, join and aggregate rows",
        "numpy" to "arrays and maths, underneath pandas",
        "python-dateutil" to "flexible date parsing (dateutil.parser)",
        "pytz" to "time zones pandas needs",
        "tzdata" to "the time zone database pandas needs",
        "charset-normalizer" to "detect the encoding of a text file that is not UTF-8",
        "cryptography" to "hashing and encryption, only if a file needs it",
        "cffi" to "native bindings cryptography uses",
        "pycparser" to "a parser cffi needs",
        "six" to "a compatibility shim dateutil imports; you will not call it",
        "lxml" to "fast XML and HTML parsing",
        "pypdfium2" to "renders a PDF page as an image; in the phone build only, not the emulator"
    )

    /** The shipped packages, name to version, read from the manifest the build wrote. */
    fun shipped(context: Context): List<Pair<String, String>> = runCatching {
        context.assets.open(ASSET).bufferedReader().useLines { lines ->
            lines.map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { line ->
                    line.substringBefore("==") to line.substringAfter("==", "")
                }
                .toList()
        }
    }.getOrDefault(emptyList())

    fun purpose(name: String): String? = purposes[name]

    /** The block the model reads: what is installed, what it is for, and what is not here at all. */
    fun manifest(context: Context): String = render(shipped(context))

    /** The same block from a list already read, so the words can be tested without a device. */
    fun render(shipped: List<Pair<String, String>>): String {
        if (shipped.isEmpty()) return ""
        return buildString {
            appendLine(
                "Python libraries already on this phone - import them directly; there is no pip " +
                    "and no network, so an import that is not in this list will fail:"
            )
            shipped.forEach { (name, version) ->
                val purpose = purposes[name] ?: "installed"
                appendLine(if (version.isBlank()) "- $name: $purpose" else "- $name $version: $purpose")
            }
            appendLine(
                "- Not available: network access, pip, OCR (text out of a picture), and pypdfium2 " +
                    "on the emulator build."
            )
        }.trimEnd()
    }
}
