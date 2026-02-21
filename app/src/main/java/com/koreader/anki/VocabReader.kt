package com.koreader.anki

import android.database.sqlite.SQLiteDatabase
import java.io.File

data class VocabWord(
    val word: String,
    val prevContext: String,
    val nextContext: String,
    val createTime: Long,
    val reviewCount: Int,
    val bookTitle: String,
    val highlight: String,
    var dict: DictResult = DictResult()
)

data class BookInfo(val name: String, val wordCount: Int)

data class VocabStats(
    val totalWords: Int,
    val reviewedWords: Int,
    val bookCount: Int,
    val firstDate: String,
    val lastDate: String
)

class VocabReader(private val dbPath: String) {

    fun exists(): Boolean = File(dbPath).exists()

    fun getStats(): VocabStats? {
        if (!exists()) return null
        val db = openDb() ?: return null
        return try {
            val total = queryInt(db, "SELECT COUNT(*) FROM vocabulary")
            val reviewed = queryInt(db, "SELECT COUNT(*) FROM vocabulary WHERE review_count > 0")
            val books = queryInt(db, "SELECT COUNT(DISTINCT title_id) FROM vocabulary")
            val oldest = queryLong(db, "SELECT MIN(create_time) FROM vocabulary")
            val newest = queryLong(db, "SELECT MAX(create_time) FROM vocabulary")

            VocabStats(
                totalWords = total,
                reviewedWords = reviewed,
                bookCount = books,
                firstDate = if (oldest > 0) formatDate(oldest) else "—",
                lastDate = if (newest > 0) formatDate(newest) else "—"
            )
        } finally {
            db.close()
        }
    }

    fun getBooks(): List<BookInfo> {
        if (!exists()) return emptyList()
        val db = openDb() ?: return emptyList()
        return try {
            val books = mutableListOf<BookInfo>()
            val cursor = db.rawQuery(
                """SELECT t.name, COUNT(v.word) as word_count
                   FROM vocabulary v LEFT JOIN title t ON v.title_id = t.id
                   GROUP BY t.name ORDER BY word_count DESC""", null
            )
            while (cursor.moveToNext()) {
                books.add(BookInfo(
                    name = cursor.getString(0) ?: "Unknown",
                    wordCount = cursor.getInt(1)
                ))
            }
            cursor.close()
            books
        } finally {
            db.close()
        }
    }

    fun getWords(bookFilter: String? = null): List<VocabWord> {
        if (!exists()) return emptyList()
        val db = openDb() ?: return emptyList()
        return try {
            val hasTitle = tableExists(db, "title")
            val hasHighlight = columnExists(db, "vocabulary", "highlight")

            val cols = mutableListOf("v.word", "v.prev_context", "v.next_context", "v.create_time", "v.review_count")
            if (hasHighlight) cols.add("v.highlight")
            if (hasTitle) {
                cols.add("COALESCE(t.name, 'Unknown') as book_title")
            } else {
                cols.add("'Unknown' as book_title")
            }

            val from = if (hasTitle) "FROM vocabulary v LEFT JOIN title t ON v.title_id = t.id" else "FROM vocabulary v"

            var where = ""
            val args = mutableListOf<String>()
            if (!bookFilter.isNullOrBlank() && bookFilter != "Tất cả" && hasTitle) {
                where = "WHERE t.name = ?"
                args.add(bookFilter)
            }

            val query = "SELECT ${cols.joinToString(",")} $from $where ORDER BY v.create_time DESC"
            val cursor = db.rawQuery(query, args.toTypedArray())

            val words = mutableListOf<VocabWord>()
            while (cursor.moveToNext()) {
                var idx = 0
                val word = cursor.getString(idx++) ?: ""
                val prev = cursor.getString(idx++) ?: ""
                val next = cursor.getString(idx++) ?: ""
                val time = cursor.getLong(idx++)
                val review = cursor.getInt(idx++)
                val highlight = if (hasHighlight) (cursor.getString(idx++) ?: word) else word
                val title = cursor.getString(idx++) ?: "Unknown"

                words.add(VocabWord(word, prev, next, time, review, title, highlight))
            }
            cursor.close()
            words
        } finally {
            db.close()
        }
    }

    private fun openDb(): SQLiteDatabase? {
        return try {
            SQLiteDatabase.openDatabase(dbPath, null, SQLiteDatabase.OPEN_READONLY)
        } catch (_: Exception) {
            null
        }
    }

    private fun tableExists(db: SQLiteDatabase, name: String): Boolean {
        val c = db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name))
        val exists = c.moveToFirst()
        c.close()
        return exists
    }

    private fun columnExists(db: SQLiteDatabase, table: String, column: String): Boolean {
        val c = db.rawQuery("PRAGMA table_info($table)", null)
        while (c.moveToNext()) {
            if (c.getString(1) == column) { c.close(); return true }
        }
        c.close()
        return false
    }

    private fun queryInt(db: SQLiteDatabase, sql: String): Int {
        val c = db.rawQuery(sql, null)
        val v = if (c.moveToFirst()) c.getInt(0) else 0
        c.close()
        return v
    }

    private fun queryLong(db: SQLiteDatabase, sql: String): Long {
        val c = db.rawQuery(sql, null)
        val v = if (c.moveToFirst()) c.getLong(0) else 0L
        c.close()
        return v
    }

    private fun formatDate(epoch: Long): String {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        return sdf.format(java.util.Date(epoch * 1000))
    }
}
