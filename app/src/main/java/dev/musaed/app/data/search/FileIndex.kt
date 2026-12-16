package dev.musaed.app.data.search

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The search index: one row per file, its text, and a full-text table over that text.
 *
 * SQLite rather than another JSON file, because this is the one store that has to answer a
 * question ("where does this word appear?") instead of handing back everything it has. The JSON
 * index the app uses for chats and file records is read whole on every change; a search over it
 * would mean normalising and scanning every file's text on every keystroke.
 *
 * The full-text table is an FTS4 table, and the text in it is the *normalised* text (see
 * [ArabicSearchText]): storing one spelling of every word is what makes «فاتورة» find «فأتورة».
 * If the platform ever refuses to build the full-text table, search falls back to scanning the
 * same rows in Kotlin rather than failing: slower, same answers, and [ftsAvailable] says which
 * happened so a test can assert the fast path is the one the app uses.
 */
class FileIndex(private val file: File) {

    constructor(context: Context) : this(File(context.applicationContext.filesDir, FILE_NAME))

    /** One file's stored text, ready to be written. */
    data class Entry(
        val fileId: String,
        val source: String,
        val name: String,
        val mime: String,
        val state: String,
        val reason: String,
        val content: StoredContent,
        val updatedAt: Long = System.currentTimeMillis()
    )

    /** One result: enough to draw the row and to open the file it names. */
    data class Hit(
        val fileId: String,
        val source: String,
        val name: String,
        val mime: String,
        val state: String,
        /** Why the file has no text, when it has none. Empty when it was indexed. */
        val reason: String,
        /** The words around the match, or empty when the match was only in the name. */
        val snippet: String
    )

    /** What the screen says about the index as a whole. */
    data class Stats(val indexed: Int = 0, val noText: Int = 0, val failed: Int = 0) {
        val total: Int get() = indexed + noText + failed
    }

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private var db: SQLiteDatabase? = null
    private var fullText = true

    /** False once the platform has refused the full-text table and search is scanning instead. */
    val ftsAvailable: Boolean
        get() = synchronized(lock) {
            open()
            fullText
        }

    // ---- writing -----------------------------------------------------------------------------

    /** Writes one file's text, replacing whatever was there for the same id. */
    fun put(entry: Entry) {
        synchronized(lock) {
            val db = open()
            val normalised = ArabicSearchText.indexText(entry.content.searchableText())
            val normalisedName = ArabicSearchText.indexText(entry.name)
            val payload = json.encodeToString(StoredContent.serializer(), entry.content)
            db.beginTransaction()
            try {
                val existing = rowIdOf(db, entry.fileId)
                if (existing == null) {
                    db.execSQL(
                        "INSERT INTO documents(file_id, source, name, mime, state, reason, content, " +
                            "normalised, updated_at) VALUES(?,?,?,?,?,?,?,?,?)",
                        arrayOf<Any?>(
                            entry.fileId, entry.source, entry.name, entry.mime, entry.state,
                            entry.reason, payload, normalised, entry.updatedAt
                        )
                    )
                } else {
                    db.execSQL(
                        "UPDATE documents SET source=?, name=?, mime=?, state=?, reason=?, " +
                            "content=?, normalised=?, updated_at=? WHERE file_id=?",
                        arrayOf<Any?>(
                            entry.source, entry.name, entry.mime, entry.state, entry.reason,
                            payload, normalised, entry.updatedAt, entry.fileId
                        )
                    )
                }
                val rowId = rowIdOf(db, entry.fileId)
                if (fullText && rowId != null) {
                    db.execSQL("DELETE FROM documents_fts WHERE docid = ?", arrayOf<Any?>(rowId))
                    db.execSQL(
                        "INSERT INTO documents_fts(docid, name, body) VALUES(?,?,?)",
                        arrayOf<Any?>(rowId, normalisedName, normalised)
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    /** The file is gone: its row and its text go with it. */
    fun forget(fileId: String) {
        synchronized(lock) {
            val db = open()
            db.beginTransaction()
            try {
                val rowId = rowIdOf(db, fileId)
                db.execSQL("DELETE FROM documents WHERE file_id = ?", arrayOf<Any?>(fileId))
                if (fullText && rowId != null) {
                    db.execSQL("DELETE FROM documents_fts WHERE docid = ?", arrayOf<Any?>(rowId))
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    // ---- reading -----------------------------------------------------------------------------

    /** The stored text of one file, or null when it has not been read yet. */
    fun content(fileId: String): StoredContent? = synchronized(lock) {
        rows("SELECT $COLUMNS FROM documents WHERE file_id = ?", arrayOf(fileId))
            .firstOrNull()?.content
    }

    /** Whether this file has already been read, so it is not queued twice. */
    fun has(fileId: String): Boolean = synchronized(lock) {
        rowIdOf(open(), fileId) != null
    }

    /** Every id the index knows, for the pass that finds files that arrived before it existed. */
    fun knownIds(): Set<String> = synchronized(lock) {
        query("SELECT file_id FROM documents", null) { it.getString(0) ?: "" }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    /** One file's state: indexed, no text, or failed. */
    fun stateOf(fileId: String): String? = synchronized(lock) {
        query("SELECT state FROM documents WHERE file_id = ?", arrayOf(fileId)) { it.getString(0) }
            .firstOrNull()
    }

    /** Every file's state in one read, for the line under each row on the Files screen. */
    fun states(): Map<String, String> = synchronized(lock) {
        query("SELECT file_id, state FROM documents", null) {
            (it.getString(0) ?: "") to (it.getString(1) ?: STATE_FAILED)
        }.toMap()
    }

    fun stats(): Stats = synchronized(lock) {
        val counts = query("SELECT state, COUNT(*) FROM documents GROUP BY state", null) {
            it.getString(0) to it.getInt(1)
        }.toMap()
        Stats(
            indexed = counts[STATE_INDEXED] ?: 0,
            noText = counts[STATE_NO_TEXT] ?: 0,
            failed = counts[STATE_FAILED] ?: 0
        )
    }

    /**
     * The files whose text holds every word of [query], newest first.
     *
     * A file with no text is still a result when the words are in its *name*: the user named the
     * file so they could find it.
     */
    fun search(query: String, limit: Int = 50): List<Hit> {
        val tokens = ArabicSearchText.tokens(query)
        if (tokens.isEmpty()) return emptyList()
        synchronized(lock) {
            open()
            if (fullText) {
                val matched = runCatching { fullTextHits(tokens, limit) }.getOrNull()
                if (matched != null) return matched
                // The full-text table answered with an error, not with no results. Stop trusting
                // it for the rest of the session and answer from the rows instead.
                fullText = false
            }
            return scanHits(tokens, limit)
        }
    }

    private fun fullTextHits(tokens: List<String>, limit: Int): List<Hit> {
        val match = ArabicSearchText.matchExpression(tokens)
        val ids = query(
            "SELECT docid FROM documents_fts WHERE documents_fts MATCH ? LIMIT $limit",
            arrayOf(match)
        ) { it.getLong(0) }
        if (ids.isEmpty()) return emptyList()
        val rows = ids.mapNotNull { rowId -> rowAt(rowId) }
        return rows.sortedByDescending { it.updatedAt }.map { it.toHit(tokens) }
    }

    /**
     * The same answer without the full-text table: every row, matched on its text and on its
     * name. Slower, and used only when the platform refused to build the table.
     */
    private fun scanHits(tokens: List<String>, limit: Int): List<Hit> {
        val rows = query("SELECT $COLUMNS FROM documents ORDER BY updated_at DESC", null) { readRow(it) }
            .filter {
                ArabicSearchText.matches(it.normalised, tokens) ||
                    ArabicSearchText.matches(ArabicSearchText.indexText(it.name), tokens)
            }
        return rows.take(limit).map { it.toHit(tokens) }
    }

    // ---- the database ------------------------------------------------------------------------

    private fun open(): SQLiteDatabase {
        db?.let { return it }
        val opened = runCatching {
            openFile().also { it.execSQL(CREATE_DOCUMENTS) }
        }.getOrElse {
            // Everything in this file is derived from the user's files, which are still on disk,
            // so a damaged index is thrown away and rebuilt instead of failing every search for
            // ever. A file that is not a database opens without complaint and only fails on the
            // first statement, which is why the schema is created inside the same attempt.
            runCatching { file.delete() }
            openFile().also { it.execSQL(CREATE_DOCUMENTS) }
        }
        fullText = runCatching { opened.execSQL(CREATE_FULL_TEXT) }.isSuccess
        db = opened
        return opened
    }

    private fun openFile(): SQLiteDatabase {
        file.parentFile?.mkdirs()
        return SQLiteDatabase.openOrCreateDatabase(file, null)
    }

    private fun rowIdOf(db: SQLiteDatabase, fileId: String): Long? = query(
        "SELECT row_id FROM documents WHERE file_id = ?",
        arrayOf(fileId)
    ) { it.getLong(0) }.firstOrNull()

    private fun rowAt(rowId: Long): Row? = query(
        "SELECT $COLUMNS FROM documents WHERE row_id = ?",
        arrayOf(rowId.toString())
    ) { readRow(it) }.firstOrNull()

    private fun rows(sql: String, args: Array<String>?): List<Row> =
        query(sql, args) { readRow(it) }

    private fun readRow(cursor: Cursor): Row = Row(
        rowId = cursor.getLong(0),
        fileId = cursor.getString(1) ?: "",
        source = cursor.getString(2) ?: SOURCE_FILE,
        name = cursor.getString(3) ?: "",
        mime = cursor.getString(4) ?: "",
        state = cursor.getString(5) ?: STATE_FAILED,
        reason = cursor.getString(6) ?: "",
        content = decode(cursor.getString(7)),
        normalised = cursor.getString(8) ?: "",
        updatedAt = cursor.getLong(9)
    )

    private fun decode(payload: String?): StoredContent {
        if (payload.isNullOrBlank()) return StoredContent.empty()
        return runCatching {
            json.decodeFromString(StoredContent.serializer(), payload)
        }.getOrElse { StoredContent.empty() }
    }

    private inline fun <T> query(sql: String, args: Array<String>?, read: (Cursor) -> T): List<T> {
        val out = ArrayList<T>()
        open().rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) out.add(read(cursor))
        }
        return out
    }

    private data class Row(
        val rowId: Long,
        val fileId: String,
        val source: String,
        val name: String,
        val mime: String,
        val state: String,
        val reason: String,
        val content: StoredContent,
        val normalised: String,
        val updatedAt: Long
    ) {
        fun toHit(tokens: List<String>): Hit {
            val text = content.searchableText()
            return Hit(
                fileId = fileId,
                source = source,
                name = name,
                mime = mime,
                state = state,
                reason = if (state == STATE_INDEXED) "" else reason.ifBlank { content.why },
                snippet = if (text.isBlank()) "" else ArabicSearchText.snippet(text, tokens)
            )
        }
    }

    companion object {
        const val FILE_NAME = "file-index.db"

        const val SOURCE_FILE = "file"
        const val SOURCE_ARTIFACT = "artifact"

        const val STATE_INDEXED = "indexed"
        const val STATE_NO_TEXT = "no-text"
        const val STATE_FAILED = "failed"

        private const val COLUMNS =
            "row_id, file_id, source, name, mime, state, reason, content, normalised, updated_at"

        private const val CREATE_DOCUMENTS = """
            CREATE TABLE IF NOT EXISTS documents(
                row_id INTEGER PRIMARY KEY AUTOINCREMENT,
                file_id TEXT NOT NULL UNIQUE,
                source TEXT NOT NULL,
                name TEXT NOT NULL,
                mime TEXT NOT NULL DEFAULT '',
                state TEXT NOT NULL,
                reason TEXT NOT NULL DEFAULT '',
                content TEXT NOT NULL DEFAULT '',
                normalised TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL DEFAULT 0
            )
        """

        /**
         * `unicode61` and not the default `simple` tokenizer: `simple` only treats ASCII letters
         * and digits as part of a word, so every Arabic word would be a separator and the table
         * would be empty.
         */
        private const val CREATE_FULL_TEXT = """
            CREATE VIRTUAL TABLE IF NOT EXISTS documents_fts
            USING fts4(name, body, tokenize=unicode61)
        """
    }
}
