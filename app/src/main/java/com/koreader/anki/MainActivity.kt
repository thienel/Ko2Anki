package com.koreader.anki

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private val DB_PATH = "/storage/emulated/0/koreader/settings/vocabulary_builder.sqlite3"

    private lateinit var prefs: SharedPreferences
    private lateinit var vocabReader: VocabReader
    private lateinit var dictApi: DictionaryApi
    private lateinit var exporter: AnkiExporter

    // Views
    private lateinit var tvDbStatus: TextView
    private lateinit var tvStats: TextView
    private lateinit var tvMwStatus: TextView
    private lateinit var etApiKey: EditText
    private lateinit var btnToggleKey: Button
    private lateinit var layoutKeyInput: LinearLayout
    private lateinit var btnSaveKey: Button
    private lateinit var spinnerBooks: Spinner
    private lateinit var btnExport: Button
    private lateinit var btnOpenAnki: Button
    private lateinit var btnClearCache: Button
    private lateinit var btnRefresh: Button
    private lateinit var layoutLogHeader: LinearLayout
    private lateinit var ivLogArrow: ImageView
    private lateinit var tvLogTitle: TextView
    private lateinit var tvLog: TextView

    private var lastExportFile: File? = null
    private var exportJob: Job? = null
    private var logExpanded = false
    private var keyInputVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences("koreader_anki", MODE_PRIVATE)
        vocabReader = VocabReader(DB_PATH)
        dictApi = DictionaryApi(this)
        exporter = AnkiExporter(this)

        bindViews()
        requestPermissions()
        refreshUI()
    }

    private fun bindViews() {
        tvDbStatus = findViewById(R.id.tvDbStatus)
        tvStats = findViewById(R.id.tvStats)
        tvMwStatus = findViewById(R.id.tvMwStatus)
        etApiKey = findViewById(R.id.etApiKey)
        btnToggleKey = findViewById(R.id.btnToggleKey)
        layoutKeyInput = findViewById(R.id.layoutKeyInput)
        btnSaveKey = findViewById(R.id.btnSaveKey)
        spinnerBooks = findViewById(R.id.spinnerBooks)
        btnExport = findViewById(R.id.btnExport)
        btnOpenAnki = findViewById(R.id.btnOpenAnki)
        btnClearCache = findViewById(R.id.btnClearCache)
        btnRefresh = findViewById(R.id.btnRefresh)
        layoutLogHeader = findViewById(R.id.layoutLogHeader)
        ivLogArrow = findViewById(R.id.ivLogArrow)
        tvLogTitle = findViewById(R.id.tvLogTitle)
        tvLog = findViewById(R.id.tvLog)

        btnToggleKey.setOnClickListener { toggleKeyInput() }
        btnSaveKey.setOnClickListener { saveApiKey() }
        btnExport.setOnClickListener { toggleExport() }
        btnOpenAnki.setOnClickListener { openInAnkiDroid() }
        btnClearCache.setOnClickListener { clearCache() }
        btnRefresh.setOnClickListener { refreshUI(); log("-- Refreshed --") }
        layoutLogHeader.setOnClickListener { toggleLog() }
    }

    private fun requestPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                try {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                    intent.data = Uri.parse("package:$packageName")
                    startActivity(intent)
                } catch (_: Exception) {
                    val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                    startActivity(intent)
                }
            }
        } else {
            if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                    arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 100)
            }
        }
    }

    // ── UI state toggles ──

    private fun toggleKeyInput() {
        keyInputVisible = !keyInputVisible
        layoutKeyInput.visibility = if (keyInputVisible) View.VISIBLE else View.GONE
        btnToggleKey.text = if (keyInputVisible) "An" else "Thay doi API Key"
    }

    private fun toggleLog() {
        logExpanded = !logExpanded
        tvLog.visibility = if (logExpanded) View.VISIBLE else View.GONE
        ivLogArrow.setImageResource(
            if (logExpanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down
        )
    }

    private fun expandLog() {
        if (!logExpanded) {
            logExpanded = true
            tvLog.visibility = View.VISIBLE
            ivLogArrow.setImageResource(R.drawable.ic_chevron_up)
        }
    }

    // ── Refresh ──

    private fun refreshUI() {
        // DB
        if (vocabReader.exists()) {
            tvDbStatus.text = "DB: OK"
        } else {
            tvDbStatus.text = "DB: Khong tim thay tai $DB_PATH"
        }

        // Stats
        val stats = vocabReader.getStats()
        if (stats != null) {
            tvStats.text = buildString {
                append("Tong tu: ${stats.totalWords}\n")
                append("Da review: ${stats.reviewedWords}\n")
                append("So sach: ${stats.bookCount}\n")
                append("Tu dau tien: ${stats.firstDate}\n")
                append("Tu moi nhat: ${stats.lastDate}\n")
                append("Cache tu dien: ${dictApi.cacheSize()} tu")
            }
        } else {
            tvStats.text = "Khong doc duoc DB"
        }

        // MW Key
        val key = prefs.getString("mw_key", "") ?: ""
        if (key.isNotBlank()) {
            tvMwStatus.text = "[OK] Key da luu (${key.take(8)}...)"
            etApiKey.setText(key)
        } else {
            tvMwStatus.text = "[!] Chua co key -- dung Free Dictionary API\nDang ky mien phi: dictionaryapi.com/register"
        }

        // Books
        val books = vocabReader.getBooks()
        val bookNames = mutableListOf("Tat ca")
        bookNames.addAll(books.map { "${it.name} (${it.wordCount})" })
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, bookNames)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinnerBooks.adapter = adapter

        // Cache button text
        btnClearCache.text = "Xoa cache (${dictApi.cacheSize()})"
    }

    // ── Actions ──

    private fun saveApiKey() {
        val key = etApiKey.text.toString().trim()
        if (key.isBlank()) {
            log("[!] Key trong")
            return
        }
        prefs.edit().putString("mw_key", key).apply()
        log("[OK] Da luu MW API key")
        toggleKeyInput()
        refreshUI()
    }

    private fun clearCache() {
        dictApi.clearCache()
        log("[OK] Da xoa cache tu dien")
        refreshUI()
    }

    private fun toggleExport() {
        if (exportJob?.isActive == true) {
            exportJob?.cancel()
            btnExport.text = "Export"
            btnExport.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_export, 0, 0, 0)
            log("[X] Da dung export")
            return
        }
        startExport()
    }

    private fun startExport() {
        btnExport.text = "Dung"
        btnExport.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_stop, 0, 0, 0)
        btnOpenAnki.visibility = View.INVISIBLE
        expandLog()

        val selectedBook = spinnerBooks.selectedItem?.toString() ?: "Tat ca"
        val bookFilter = if (selectedBook == "Tat ca") null else {
            selectedBook.replace(Regex("\\s*\\(\\d+\\)$"), "")
        }
        val mwKey = prefs.getString("mw_key", "") ?: ""

        exportJob = CoroutineScope(Dispatchers.IO).launch {
            try {
                uiLog("[>] Dang doc tu vung...")

                val words = vocabReader.getWords(bookFilter)
                if (words.isEmpty()) {
                    uiLog("[!] Khong co tu nao")
                    resetExportBtn()
                    return@launch
                }
                uiLog("[>] Tim thay ${words.size} tu")

                // Lookup
                uiLog("[>] Dang tra tu dien...")
                if (mwKey.isBlank()) {
                    uiLog("[i] Chua co MW key, dung Free Dictionary API")
                }

                for ((i, w) in words.withIndex()) {
                    if (!isActive) break
                    uiLog("  [${i + 1}/${words.size}] ${w.word}")
                    w.dict = dictApi.lookup(w.word, mwKey)
                    if (i % 10 == 0) dictApi.saveCache()
                    if (i % 3 == 0) delay(300)
                }
                dictApi.saveCache()

                if (!isActive) { resetExportBtn(); return@launch }

                // Export
                uiLog("[>] Dang tao file .apkg...")

                val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val outputDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val outputFile = File(outputDir, "koreader_vocab_$timestamp.apkg")

                exporter.export(words, outputFile, listener = object : AnkiExporter.ProgressListener {
                    override fun onProgress(current: Int, total: Int, word: String, status: String) {
                        runOnUiThread { log("  [$current/$total] $word -- $status") }
                    }
                })

                lastExportFile = outputFile

                withContext(Dispatchers.Main) {
                    log("[OK] Da tao: ${outputFile.name}")
                    log("[>] Luu tai: ${outputFile.absolutePath}")
                    log("[>] ${words.size} card, ${outputFile.length() / 1024} KB")
                    btnOpenAnki.visibility = View.VISIBLE
                    resetExportBtn()
                    refreshUI()
                }

            } catch (e: CancellationException) {
                uiLog("[X] Export da dung")
                resetExportBtn()
            } catch (e: Exception) {
                uiLog("[!] Loi: ${e.message}")
                resetExportBtn()
            }
        }
    }

    private fun resetExportBtn() {
        runOnUiThread {
            btnExport.text = "Export"
            btnExport.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_export, 0, 0, 0)
        }
    }

    private fun openInAnkiDroid() {
        val file = lastExportFile ?: return
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/apkg")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            intent.setPackage("com.ichi2.anki")
            try {
                startActivity(intent)
            } catch (_: Exception) {
                intent.setPackage(null)
                startActivity(Intent.createChooser(intent, "Mo bang..."))
            }
        } catch (e: Exception) {
            log("[!] Khong mo duoc AnkiDroid: ${e.message}")
        }
    }

    // ── Log ──

    private val logLines = mutableListOf<String>()

    private fun log(msg: String) {
        logLines.add(msg)
        if (logLines.size > 100) logLines.removeAt(0)
        tvLog.text = logLines.joinToString("\n")
        tvLogTitle.text = "Log (${logLines.size})"

        // Auto scroll
        val scrollView = findViewById<ScrollView>(R.id.scrollView)
        scrollView?.post { scrollView.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private suspend fun uiLog(msg: String) {
        withContext(Dispatchers.Main) { log(msg) }
    }
}
