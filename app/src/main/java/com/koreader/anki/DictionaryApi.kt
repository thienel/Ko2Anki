package com.koreader.anki

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class DictResult(
    val definition: String = "",
    val ipa: String = "",
    val partOfSpeech: String = "",
    val example: String = "",
    val audioUrl: String = "",
    val source: String = ""
)

class DictionaryApi(private val context: Context) {

    private val gson = Gson()
    private val cacheFile get() = File(context.filesDir, "dict_cache.json")

    private var cache: MutableMap<String, DictResult> = mutableMapOf()

    init {
        loadCache()
    }

    private fun loadCache() {
        try {
            if (cacheFile.exists()) {
                val type = object : TypeToken<MutableMap<String, DictResult>>() {}.type
                cache = gson.fromJson(cacheFile.readText(), type) ?: mutableMapOf()
            }
        } catch (_: Exception) {
            cache = mutableMapOf()
        }
    }

    fun saveCache() {
        try {
            cacheFile.writeText(gson.toJson(cache))
        } catch (_: Exception) {}
    }

    fun clearCache() {
        cache.clear()
        cacheFile.delete()
    }

    fun cacheSize(): Int = cache.size
    var lastError: String = ""
        private set

    fun lookup(word: String, mwKey: String): DictResult {
        val key = word.lowercase().trim()
        cache[key]?.let { return it.copy(source = "cache") }

        var result: DictResult? = null
        var source = "none"
        lastError = ""

        // 1. Merriam-Webster
        if (mwKey.isNotBlank()) {
            try {
                result = lookupMW(key, mwKey)
                if (result != null && result.definition.isNotBlank()) {
                    source = "MW"
                } else {
                    lastError = "MW: no definition found"
                }
            } catch (e: Exception) {
                lastError = "MW error: ${e.message}"
            }
        }

        // 2. Fallback: Free Dictionary
        if (result == null || result.definition.isBlank()) {
            try {
                val fdResult = lookupFreeDict(key)
                if (fdResult != null && fdResult.definition.isNotBlank()) {
                    result = fdResult
                    source = if (lastError.isNotBlank()) "FreeDict (MW failed)" else "FreeDict"
                }
            } catch (e: Exception) {
                if (lastError.isBlank()) lastError = "FreeDict error: ${e.message}"
            }
        }

        val final = (result ?: DictResult()).copy(source = source)
        cache[key] = final
        return final
    }

    private fun lookupMW(word: String, apiKey: String): DictResult? {
        val url = "https://www.dictionaryapi.com/api/v3/references/learners/json/$word?key=$apiKey"
        val json = httpGet(url) ?: return null
        val trimmed = json.trim()

        // MW returns plain text if key is invalid
        if (!trimmed.startsWith("[") && !trimmed.startsWith("{")) {
            throw Exception("MW: $trimmed")
        }

        val element = gson.fromJson(trimmed, com.google.gson.JsonElement::class.java)
        if (!element.isJsonArray) {
            throw Exception("MW: phản hồi không hợp lệ")
        }
        val array = element.asJsonArray

        if (array.size() == 0) return null
        // MW returns strings (suggestions) if not found
        if (array[0].isJsonPrimitive) return null

        val entry = array[0].asJsonObject

        // Part of speech
        val fl = entry.get("fl")?.asString ?: ""

        // IPA + Audio
        var ipa = ""
        var audioUrl = ""
        val hwi = entry.getAsJsonObject("hwi")
        val prs = hwi?.getAsJsonArray("prs")
        if (prs != null && prs.size() > 0) {
            val pr = prs[0].asJsonObject
            ipa = pr.get("ipa")?.asString?.let { "/$it/" } ?: ""
            val sound = pr.getAsJsonObject("sound")
            val audioFile = sound?.get("audio")?.asString ?: ""
            if (audioFile.isNotBlank()) {
                val subdir = when {
                    audioFile.startsWith("bix") -> "bix"
                    audioFile.startsWith("gg") -> "gg"
                    audioFile[0].isDigit() || audioFile[0] == '_' -> "number"
                    else -> audioFile[0].toString()
                }
                audioUrl = "https://media.merriam-webster.com/audio/prons/en/us/mp3/$subdir/$audioFile.mp3"
            }
        }

        // Definitions + examples
        val definitions = mutableListOf<String>()
        val examples = mutableListOf<String>()

        val defs = entry.getAsJsonArray("def")
        if (defs != null) {
            for (defGroup in defs) {
                val sseq = defGroup.asJsonObject.getAsJsonArray("sseq") ?: continue
                for (senseList in sseq) {
                    for (senseItem in senseList.asJsonArray) {
                        if (!senseItem.isJsonArray) continue
                        val arr = senseItem.asJsonArray
                        if (arr.size() < 2 || !arr[1].isJsonObject) continue
                        val sense = arr[1].asJsonObject
                        val dt = sense.getAsJsonArray("dt") ?: continue
                        for (dtItem in dt) {
                            if (!dtItem.isJsonArray) continue
                            val dtArr = dtItem.asJsonArray
                            val tag = dtArr[0].asString
                            if (tag == "text" && definitions.size < 3) {
                                var defText = dtArr[1].asString
                                defText = defText.replace("{bc}", "").trim()
                                defText = defText.replace(Regex("\\{[a-z_]+\\|([^|]*)\\|[^\\}]*\\}"), "$1")
                                defText = defText.replace(Regex("\\{/?[a-z_]+\\}"), "")
                                if (defText.isNotBlank()) definitions.add(defText)
                            } else if (tag == "vis") {
                                val visList = dtArr[1].asJsonArray
                                for (vis in visList) {
                                    var ex = vis.asJsonObject.get("t")?.asString ?: ""
                                    ex = ex.replace(Regex("\\{/?[a-z_]+\\}"), "")
                                    if (ex.isNotBlank()) examples.add(ex)
                                }
                            }
                        }
                        if (definitions.size >= 3) break
                    }
                    if (definitions.size >= 3) break
                }
            }
        }

        // Collect all POS from multiple entries
        val posList = mutableListOf<String>()
        for (e in array) {
            if (e.isJsonObject) {
                val f = e.asJsonObject.get("fl")?.asString
                if (f != null && f !in posList) posList.add(f)
            }
        }

        val defStr = definitions.take(3).joinToString(" | ") {
            if (fl.isNotBlank()) "($fl) $it" else it
        }

        return DictResult(
            definition = defStr,
            ipa = ipa,
            partOfSpeech = posList.joinToString(", "),
            example = examples.firstOrNull() ?: "",
            audioUrl = audioUrl
        )
    }

    private fun lookupFreeDict(word: String): DictResult? {
        val url = "https://api.dictionaryapi.dev/api/v2/entries/en/$word"
        val json = httpGet(url) ?: return null
        val array = gson.fromJson(json, JsonArray::class.java) ?: return null

        if (array.size() == 0) return null
        val entry = array[0].asJsonObject

        var ipa = entry.get("phonetic")?.asString ?: ""
        var audioUrl = ""

        val phonetics = entry.getAsJsonArray("phonetics")
        if (phonetics != null) {
            for (p in phonetics) {
                val obj = p.asJsonObject
                if (ipa.isBlank()) ipa = obj.get("text")?.asString ?: ""
                if (audioUrl.isBlank()) {
                    var au = obj.get("audio")?.asString ?: ""
                    if (au.startsWith("//")) au = "https:$au"
                    if (au.isNotBlank()) audioUrl = au
                }
            }
        }

        val definitions = mutableListOf<String>()
        val examples = mutableListOf<String>()
        val posList = mutableListOf<String>()

        val meanings = entry.getAsJsonArray("meanings")
        if (meanings != null) {
            for (meaning in meanings) {
                val obj = meaning.asJsonObject
                val pos = obj.get("partOfSpeech")?.asString ?: ""
                if (pos.isNotBlank() && pos !in posList) posList.add(pos)

                val defs = obj.getAsJsonArray("definitions") ?: continue
                for (defn in defs) {
                    val d = defn.asJsonObject.get("definition")?.asString ?: ""
                    if (d.isNotBlank()) definitions.add(if (pos.isNotBlank()) "($pos) $d" else d)
                    val ex = defn.asJsonObject.get("example")?.asString ?: ""
                    if (ex.isNotBlank()) examples.add(ex)
                    if (definitions.size >= 3) break
                }
                if (definitions.size >= 3) break
            }
        }

        return DictResult(
            definition = definitions.take(3).joinToString(" | "),
            ipa = ipa,
            partOfSpeech = posList.joinToString(", "),
            example = examples.firstOrNull() ?: "",
            audioUrl = audioUrl
        )
    }

    private fun httpGet(urlStr: String): String? {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "Ko2Anki/1.0")
        conn.connectTimeout = 10000
        conn.readTimeout = 10000

        return try {
            if (conn.responseCode == 200) {
                conn.inputStream.bufferedReader().readText()
            } else null
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }
}
