package com.koreader.anki

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.*
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Tạo file .apkg (Anki package).
 * .apkg = zip file chứa:
 *   - collection.anki2 (SQLite DB)
 *   - media (JSON mapping index → filename)
 *   - 0, 1, 2... (media files)
 */
class AnkiExporter(private val context: Context) {

    interface ProgressListener {
        fun onProgress(current: Int, total: Int, word: String, status: String)
    }

    private val CSS = """
        .card{font-family:Georgia,'Noto Serif',serif;font-size:20px;text-align:center;color:#333;background:#fff;padding:20px;line-height:1.6}
        .word{font-size:32px;font-weight:bold;color:#1a1a1a;margin-bottom:5px}
        .ipa{font-size:18px;color:#666;margin-bottom:10px}
        .pos{font-size:14px;color:#fff;background:#555;padding:2px 10px;border-radius:10px;display:inline-block;margin-bottom:10px}
        .definition{font-size:18px;color:#222;margin:10px 0;text-align:left}
        .context{font-size:17px;color:#555;font-style:italic;margin:12px 0;padding:10px;border-left:3px solid #ccc;text-align:left}
        .context .hl{font-weight:bold;color:#1a1a1a;text-decoration:underline}
        .example{font-size:16px;color:#666;margin:8px 0;text-align:left}
        .example::before{content:"💬 "}
        .book{font-size:13px;color:#999;margin-top:12px}
        .sep{border-top:1px solid #ddd;margin:12px 0}
        .audio{margin:8px 0}
    """.trimIndent()

    private val FRONT = """
        <div class="word">{{Word}}</div>
        {{#IPA}}<div class="ipa">{{IPA}}</div>{{/IPA}}
        {{#POS}}<div class="pos">{{POS}}</div>{{/POS}}
        {{#Audio}}<div class="audio">{{Audio}}</div>{{/Audio}}
        <div class="book">📖 {{Book}}</div>
    """.trimIndent()

    private val BACK = """
        <div class="word">{{Word}}</div>
        {{#IPA}}<div class="ipa">{{IPA}}</div>{{/IPA}}
        {{#POS}}<div class="pos">{{POS}}</div>{{/POS}}
        {{#Audio}}<div class="audio">{{Audio}}</div>{{/Audio}}
        <div class="sep"></div>
        {{#Definition}}<div class="definition">{{Definition}}</div>{{/Definition}}
        {{#Example}}<div class="example">{{Example}}</div>{{/Example}}
        {{#Context}}<div class="sep"></div><div class="context">{{Context}}</div>{{/Context}}
        <div class="book">📖 {{Book}}</div>
    """.trimIndent()

    fun export(
        words: List<VocabWord>,
        outputFile: File,
        deckName: String = "KOReader Vocabulary",
        listener: ProgressListener? = null
    ): File {
        val tempDir = File(context.cacheDir, "anki_build_${System.currentTimeMillis()}")
        tempDir.mkdirs()

        val mediaFiles = mutableMapOf<Int, File>()
        val mediaMapping = mutableMapOf<String, Int>() // filename → index

        // Build collection DB
        val dbFile = File(tempDir, "collection.anki2")
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)

        createAnkiSchema(db)

        val modelId = 1607392322L
        val deckId = deckName.hashCode().toLong().let { if (it < 0) -it else it }
        val now = System.currentTimeMillis() / 1000

        insertModel(db, modelId)
        insertDeck(db, deckId, deckName)

        var mediaIdx = 0

        for ((i, w) in words.withIndex()) {
            listener?.onProgress(i + 1, words.size, w.word, "Adding card...")

            val d = w.dict
            val context = buildContext(w)

            // Download audio
            var audioField = ""
            if (d.audioUrl.isNotBlank()) {
                try {
                    val ext = if (d.audioUrl.contains(".ogg")) "ogg" else "mp3"
                    val audioFile = File(tempDir, mediaIdx.toString())
                    downloadFile(d.audioUrl, audioFile)
                    val safeName = w.word.lowercase().replace(Regex("[^a-z0-9]"), "_")
                    val filename = "${safeName}_$mediaIdx.$ext"
                    mediaFiles[mediaIdx] = audioFile
                    audioField = "[sound:$filename]"
                    mediaMapping[filename] = mediaIdx
                    mediaIdx++
                    listener?.onProgress(i + 1, words.size, w.word, "Audio ✓")
                } catch (_: Exception) {
                    listener?.onProgress(i + 1, words.size, w.word, "Audio ✗")
                }
            }

            val fields = listOf(
                w.word, d.ipa, d.partOfSpeech, d.definition,
                context, d.example, w.bookTitle, audioField
            ).joinToString("\u001f")

            val guid = guidFor("${w.word}|${w.prevContext}|${w.nextContext}")
            val noteId = now * 1000 + i
            val cardId = noteId + 1

            val tags = "koreader book::${w.bookTitle.replace(" ", "_")}"

            db.execSQL(
                "INSERT INTO notes VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                arrayOf(noteId, guid, modelId, now, -1, tags, fields, w.word, 0, 0, "")
            )
            db.execSQL(
                "INSERT INTO cards VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                arrayOf(cardId, noteId, deckId, 0, now, -1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, "")
            )
        }

        db.close()

        // Write media JSON
        val mediaJson = File(tempDir, "media")
        val mapping = mutableMapOf<String, String>()
        for ((filename, idx) in mediaMapping) {
            mapping[idx.toString()] = filename
        }
        mediaJson.writeText(com.google.gson.Gson().toJson(mapping))

        // Package as zip
        val zos = ZipOutputStream(FileOutputStream(outputFile))

        // Add collection.anki2
        zos.putNextEntry(ZipEntry("collection.anki2"))
        dbFile.inputStream().copyTo(zos)
        zos.closeEntry()

        // Add media mapping
        zos.putNextEntry(ZipEntry("media"))
        mediaJson.inputStream().copyTo(zos)
        zos.closeEntry()

        // Add media files
        for ((idx, file) in mediaFiles) {
            zos.putNextEntry(ZipEntry(idx.toString()))
            file.inputStream().copyTo(zos)
            zos.closeEntry()
        }

        zos.close()

        // Cleanup
        tempDir.deleteRecursively()

        return outputFile
    }

    private fun createAnkiSchema(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS col (id INTEGER PRIMARY KEY, crt INTEGER, mod INTEGER, scm INTEGER, ver INTEGER, dty INTEGER, usn INTEGER, ls INTEGER, conf TEXT, models TEXT, decks TEXT, dconf TEXT, tags TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY, guid TEXT, mid INTEGER, mod INTEGER, usn INTEGER, tags TEXT, flds TEXT, sfld TEXT, csum INTEGER, flags INTEGER, data TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS cards (id INTEGER PRIMARY KEY, nid INTEGER, did INTEGER, ord INTEGER, mod INTEGER, usn INTEGER, type INTEGER, queue INTEGER, due INTEGER, ivl INTEGER, factor INTEGER, reps INTEGER, lapses INTEGER, left INTEGER, odue INTEGER, odid INTEGER, flags INTEGER, data TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS revlog (id INTEGER PRIMARY KEY, cid INTEGER, usn INTEGER, ease INTEGER, ivl INTEGER, lastIvl INTEGER, factor INTEGER, time INTEGER, type INTEGER)")
        db.execSQL("CREATE TABLE IF NOT EXISTS graves (usn INTEGER, oid INTEGER, type INTEGER)")
    }

    private fun insertModel(db: SQLiteDatabase, modelId: Long) {
    val now = System.currentTimeMillis() / 1000
    val gson = com.google.gson.Gson()

    val fields = """[
        {"name":"Word","ord":0,"sticky":false,"rtl":false,"font":"Arial","size":20,"media":[],"description":"","plainText":false,"collapsed":false,"excludeFromSearch":false,"tag":null,"preventDeletion":false},
        {"name":"IPA","ord":1,"sticky":false,"rtl":false,"font":"Arial","size":20,"media":[],"description":"","plainText":false,"collapsed":false,"excludeFromSearch":false,"tag":null,"preventDeletion":false},
        {"name":"POS","ord":2,"sticky":false,"rtl":false,"font":"Arial","size":20,"media":[],"description":"","plainText":false,"collapsed":false,"excludeFromSearch":false,"tag":null,"preventDeletion":false},
        {"name":"Definition","ord":3,"sticky":false,"rtl":false,"font":"Arial","size":20,"media":[],"description":"","plainText":false,"collapsed":false,"excludeFromSearch":false,"tag":null,"preventDeletion":false},
        {"name":"Context","ord":4,"sticky":false,"rtl":false,"font":"Arial","size":20,"media":[],"description":"","plainText":false,"collapsed":false,"excludeFromSearch":false,"tag":null,"preventDeletion":false},
        {"name":"Example","ord":5,"sticky":false,"rtl":false,"font":"Arial","size":20,"media":[],"description":"","plainText":false,"collapsed":false,"excludeFromSearch":false,"tag":null,"preventDeletion":false},
        {"name":"Book","ord":6,"sticky":false,"rtl":false,"font":"Arial","size":20,"media":[],"description":"","plainText":false,"collapsed":false,"excludeFromSearch":false,"tag":null,"preventDeletion":false},
        {"name":"Audio","ord":7,"sticky":false,"rtl":false,"font":"Arial","size":20,"media":[],"description":"","plainText":false,"collapsed":false,"excludeFromSearch":false,"tag":null,"preventDeletion":false}
    ]""".trimIndent()

    val templates = """[{
        "name":"Word → Definition + Context",
        "qfmt":${gson.toJson(FRONT)},
        "afmt":${gson.toJson(BACK)},
        "bqfmt":"",
        "bafmt":"",
        "did":null,
        "ord":0
    }]""".trimIndent()

    val models = """{
        "$modelId":{
            "id":$modelId,
            "name":"KOReader Vocab",
            "type":0,
            "mod":$now,
            "usn":-1,
            "sortf":0,
            "did":1,
            "flds":$fields,
            "tmpls":$templates,
            "css":${gson.toJson(CSS)},
            "latexPre":"\\documentclass[12pt]{article}\n\\special{papersize=3in,5in}\n\\usepackage{amssymb,amsmath}\n\\pagestyle{empty}\n\\setlength{\\parindent}{0in}\n\\begin{document}\n",
            "latexPost":"\\end{document}",
            "latexsvg":false,
            "req":[[0,"any",[0]]]
        }
    }""".trimIndent()

    db.execSQL(
        "INSERT OR REPLACE INTO col VALUES(1,?,?,?,11,0,-1,0,'{}',?,'{}','{}','{}')",
        arrayOf(now, now, now * 1000, models)
    )
}

private fun insertDeck(db: SQLiteDatabase, deckId: Long, deckName: String) {
    val now = System.currentTimeMillis() / 1000

    val decks = """{
        "1":{
            "id":1,
            "name":"Default",
            "mod":$now,
            "usn":-1,
            "lrnToday":[0,0],
            "revToday":[0,0],
            "newToday":[0,0],
            "timeToday":[0,0],
            "collapsed":false,
            "browserCollapsed":false,
            "desc":"",
            "dyn":0,
            "conf":1,
            "extendNew":0,
            "extendRev":0
        },
        "$deckId":{
            "id":$deckId,
            "name":"$deckName",
            "mod":$now,
            "usn":-1,
            "lrnToday":[0,0],
            "revToday":[0,0],
            "newToday":[0,0],
            "timeToday":[0,0],
            "collapsed":false,
            "browserCollapsed":false,
            "desc":"",
            "dyn":0,
            "conf":1,
            "extendNew":0,
            "extendRev":0
        }
    }""".trimIndent()

    val dconf = """{
        "1":{
            "id":1,
            "name":"Default",
            "mod":$now,
            "usn":-1,
            "maxTaken":60,
            "autoplay":true,
            "replayq":true,
            "timer":0,
            "new":{
                "delays":[1,10],
                "ints":[1,4,0],
                "initialFactor":2500,
                "order":1,
                "perDay":20,
                "bury":false
            },
            "rev":{
                "perDay":200,
                "ease4":1.3,
                "ivlFct":1.0,
                "maxIvl":36500,
                "bury":false,
                "hardFactor":1.2
            },
            "lapse":{
                "delays":[10],
                "mult":0,
                "minInt":1,
                "leechFails":8,
                "leechAction":0
            }
        }
    }""".trimIndent()

    db.execSQL("UPDATE col SET decks=?, dconf=? WHERE id=1", arrayOf(decks, dconf))
}

    private fun buildContext(w: VocabWord): String {
        val word = w.highlight.ifBlank { w.word }
        val prev = w.prevContext.trim()
        val next = w.nextContext.trim()
        if (prev.isBlank() && next.isBlank()) return ""

        val hl = """<span class="hl">$word</span>"""
        val parts = mutableListOf<String>()
        if (prev.isNotBlank()) {
            if (prev[0].isLowerCase()) parts.add("...")
            parts.add(prev)
        }
        parts.add(hl)
        if (next.isNotBlank()) {
            parts.add(next)
            if (!next.endsWith('.') && !next.endsWith('!') && !next.endsWith('?')) parts.add("...")
        }
        return parts.joinToString(" ")
    }

    private fun guidFor(source: String): String {
        val md5 = MessageDigest.getInstance("MD5").digest(source.toByteArray())
        // Anki uses base91 but base64 first 10 chars works for uniqueness
        return android.util.Base64.encodeToString(md5, android.util.Base64.NO_WRAP).take(10)
    }

    private fun downloadFile(urlStr: String, dest: File) {
        val conn = URL(urlStr).openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        conn.instanceFollowRedirects = true

        val code = conn.responseCode
        if (code != 200) {
            conn.disconnect()
            throw IOException("HTTP $code for $urlStr")
        }

        conn.inputStream.use { input ->
            FileOutputStream(dest).use { output ->
                input.copyTo(output)
            }
        }
        conn.disconnect()

        // Verify file is not empty
        if (dest.length() == 0L) {
            dest.delete()
            throw IOException("Empty audio file for $urlStr")
        }
    }
}
