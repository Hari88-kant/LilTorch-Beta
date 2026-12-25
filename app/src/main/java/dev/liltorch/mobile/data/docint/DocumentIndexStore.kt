package dev.liltorch.mobile.data.docint

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.liltorch.mobile.domain.docint.DocSourceType
import dev.liltorch.mobile.domain.docint.DocumentChunk
import dev.liltorch.mobile.domain.docint.RetrievedEvidence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Private local SQLite chunk & metadata index with adaptive FTS selection:
 * 1. Probes `PRAGMA compile_options` for `ENABLE_FTS5` and uses SQLite FTS5 + `bm25()`.
 * 2. Falls back to SQLite FTS4 virtual table + deterministic Kotlin BM25 re-ranking.
 * 3. Always falls back gracefully to `LocalBm25Retriever` if FTS queries fail or match nothing.
 */
class DocumentIndexStore(context: Context) :
    SQLiteOpenHelper(context, "liltorch_doc_index.db", null, 1) {

    @Volatile
    private var ftsMode: FtsMode = FtsMode.NONE

    enum class FtsMode(val label: String) {
        FTS5("SQLite FTS5/BM25"),
        FTS4("SQLite FTS4 + BM25"),
        NONE("Lexical BM25")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS doc_chunks (
                id TEXT PRIMARY KEY,
                document_id TEXT NOT NULL,
                document_name TEXT NOT NULL,
                source_type TEXT NOT NULL,
                chunk_index INTEGER NOT NULL,
                text TEXT NOT NULL,
                citation_label TEXT NOT NULL,
                page_number INTEGER,
                heading TEXT,
                paragraph_index INTEGER,
                sheet_name TEXT,
                cell_range TEXT,
                has_cached_formula INTEGER NOT NULL DEFAULT 0,
                ocr_confidence REAL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_doc_chunks_docid ON doc_chunks(document_id)")
        ensureFtsTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS doc_chunks")
        db.execSQL("DROP TABLE IF EXISTS doc_chunks_fts")
        onCreate(db)
    }

    private fun ensureFtsTable(db: SQLiteDatabase) {
        val hasFts5 = runCatching {
            db.rawQuery("PRAGMA compile_options", null).use { cursor ->
                var found = false
                while (cursor.moveToNext()) {
                    if (cursor.getString(0).equals("ENABLE_FTS5", ignoreCase = true)) {
                        found = true
                        break
                    }
                }
                found
            }
        }.getOrDefault(false)

        ftsMode = if (hasFts5) {
            runCatching {
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS doc_chunks_fts USING fts5(id UNINDEXED, document_id UNINDEXED, text, heading, citation_label)"
                )
                FtsMode.FTS5
            }.getOrElse { createFts4Fallback(db) }
        } else {
            createFts4Fallback(db)
        }
    }

    private fun createFts4Fallback(db: SQLiteDatabase): FtsMode = runCatching {
        db.execSQL(
            "CREATE VIRTUAL TABLE IF NOT EXISTS doc_chunks_fts USING fts4(id, document_id, text, heading, citation_label)"
        )
        FtsMode.FTS4
    }.getOrDefault(FtsMode.NONE)

    fun activeFtsLabel(): String {
        val db = readableDatabase
        if (ftsMode == FtsMode.NONE) ensureFtsTable(db)
        return ftsMode.label
    }

    suspend fun indexChunks(documentId: String, chunks: List<DocumentChunk>) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        if (ftsMode == FtsMode.NONE) ensureFtsTable(db)
        db.beginTransaction()
        try {
            db.delete("doc_chunks", "document_id = ?", arrayOf(documentId))
            if (ftsMode != FtsMode.NONE) {
                runCatching { db.delete("doc_chunks_fts", "document_id = ?", arrayOf(documentId)) }
            }
            chunks.forEach { c ->
                val cv = ContentValues().apply {
                    put("id", c.id)
                    put("document_id", c.documentId)
                    put("document_name", c.documentName)
                    put("source_type", c.sourceType.name)
                    put("chunk_index", c.chunkIndex)
                    put("text", c.text)
                    put("citation_label", c.citationLabel)
                    put("page_number", c.pageNumber)
                    put("heading", c.heading)
                    put("paragraph_index", c.paragraphIndex)
                    put("sheet_name", c.sheetName)
                    put("cell_range", c.cellRange)
                    put("has_cached_formula", if (c.hasCachedFormula) 1 else 0)
                    put("ocr_confidence", c.ocrConfidence)
                }
                db.insertWithOnConflict("doc_chunks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)

                if (ftsMode != FtsMode.NONE) {
                    val fts = ContentValues().apply {
                        put("id", c.id)
                        put("document_id", c.documentId)
                        put("text", c.text)
                        put("heading", c.heading.orEmpty())
                        put("citation_label", c.citationLabel)
                    }
                    runCatching { db.insert("doc_chunks_fts", null, fts) }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    suspend fun retrieve(
        query: String,
        documentIds: List<String>,
        tokenBudget: Int = 420,
        topK: Int = 4
    ): RetrievedEvidence = withContext(Dispatchers.IO) {
        if (documentIds.isEmpty()) {
            return@withContext RetrievedEvidence(emptyList(), "", emptyList(), true, activeFtsLabel())
        }
        val db = readableDatabase
        if (ftsMode == FtsMode.NONE) ensureFtsTable(db)

        val ftsTokens = LocalBm25Retriever.tokenize(query).take(8)
        var candidates: List<DocumentChunk> = emptyList()

        if (ftsMode != FtsMode.NONE && ftsTokens.isNotEmpty()) {
            val matchExpr = ftsTokens.joinToString(" OR ") { token ->
                val clean = token.filter { it.isLetterOrDigit() || it == '_' }
                '"' + clean + '"' + '*'
            }
            val placeholders = documentIds.joinToString(",") { "?" }
            val sql = if (ftsMode == FtsMode.FTS5) {
                """
                SELECT c.* FROM doc_chunks c
                JOIN doc_chunks_fts f ON c.id = f.id
                WHERE doc_chunks_fts MATCH ? AND c.document_id IN ($placeholders)
                ORDER BY bm25(doc_chunks_fts) ASC
                LIMIT 20
                """.trimIndent()
            } else {
                """
                SELECT c.* FROM doc_chunks c
                JOIN doc_chunks_fts f ON c.id = f.id
                WHERE doc_chunks_fts MATCH ? AND c.document_id IN ($placeholders)
                LIMIT 20
                """.trimIndent()
            }
            val args = arrayOf(matchExpr) + documentIds.toTypedArray()
            candidates = runCatching { queryChunks(db, sql, args) }.getOrDefault(emptyList())
        }

        if (candidates.isEmpty()) {
            // Deterministic lexical fallback over stored chunks for the scoped documents
            val placeholders = documentIds.joinToString(",") { "?" }
            candidates = queryChunks(
                db,
                "SELECT * FROM doc_chunks WHERE document_id IN ($placeholders) ORDER BY chunk_index ASC LIMIT 200",
                documentIds.toTypedArray()
            )
        }

        LocalBm25Retriever.retrieve(
            query = query,
            chunks = candidates,
            tokenBudget = tokenBudget,
            topK = topK,
            engineLabel = activeFtsLabel()
        )
    }

    suspend fun countChunksForDocument(documentId: String): Int = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM doc_chunks WHERE document_id = ?",
            arrayOf(documentId)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    suspend fun listIndexedDocumentSummaries(): List<IndexedDocSummary> = withContext(Dispatchers.IO) {
        val list = mutableListOf<IndexedDocSummary>()
        readableDatabase.rawQuery(
            "SELECT document_id, document_name, source_type, COUNT(*) FROM doc_chunks GROUP BY document_id ORDER BY document_name ASC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list += IndexedDocSummary(
                    documentId = cursor.getString(0),
                    documentName = cursor.getString(1),
                    sourceType = runCatching { DocSourceType.valueOf(cursor.getString(2)) }.getOrDefault(DocSourceType.TXT),
                    chunkCount = cursor.getInt(3)
                )
            }
        }
        list
    }

    suspend fun deleteDocument(documentId: String) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.delete("doc_chunks", "document_id = ?", arrayOf(documentId))
        if (ftsMode != FtsMode.NONE) {
            runCatching { db.delete("doc_chunks_fts", "document_id = ?", arrayOf(documentId)) }
        }
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.delete("doc_chunks", null, null)
        if (ftsMode != FtsMode.NONE) {
            runCatching { db.delete("doc_chunks_fts", null, null) }
        }
    }

    private fun queryChunks(db: SQLiteDatabase, sql: String, args: Array<String>): List<DocumentChunk> {
        val results = mutableListOf<DocumentChunk>()
        db.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                results += DocumentChunk(
                    id = c.getString(c.getColumnIndexOrThrow("id")),
                    documentId = c.getString(c.getColumnIndexOrThrow("document_id")),
                    documentName = c.getString(c.getColumnIndexOrThrow("document_name")),
                    sourceType = runCatching {
                        DocSourceType.valueOf(c.getString(c.getColumnIndexOrThrow("source_type")))
                    }.getOrDefault(DocSourceType.TXT),
                    chunkIndex = c.getInt(c.getColumnIndexOrThrow("chunk_index")),
                    text = c.getString(c.getColumnIndexOrThrow("text")),
                    citationLabel = c.getString(c.getColumnIndexOrThrow("citation_label")),
                    pageNumber = c.getIntOrNull("page_number"),
                    heading = c.getStringOrNull("heading"),
                    paragraphIndex = c.getIntOrNull("paragraph_index"),
                    sheetName = c.getStringOrNull("sheet_name"),
                    cellRange = c.getStringOrNull("cell_range"),
                    hasCachedFormula = c.getInt(c.getColumnIndexOrThrow("has_cached_formula")) == 1,
                    ocrConfidence = c.getFloatOrNull("ocr_confidence")
                )
            }
        }
        return results
    }

    private fun android.database.Cursor.getIntOrNull(col: String): Int? {
        val idx = getColumnIndex(col)
        return if (idx >= 0 && !isNull(idx)) getInt(idx) else null
    }

    private fun android.database.Cursor.getStringOrNull(col: String): String? {
        val idx = getColumnIndex(col)
        return if (idx >= 0 && !isNull(idx)) getString(idx) else null
    }

    private fun android.database.Cursor.getFloatOrNull(col: String): Float? {
        val idx = getColumnIndex(col)
        return if (idx >= 0 && !isNull(idx)) getFloat(idx) else null
    }
}

data class IndexedDocSummary(
    val documentId: String,
    val documentName: String,
    val sourceType: DocSourceType,
    val chunkCount: Int
)
