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
    private lateinit var layoutExportRow: LinearLayout
    private lateinit var btnExport: Button
    private lateinit var layoutProgress: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var tvProgress: TextView
    private lateinit var btnOpenAnki: Button
    private lateinit var btnNewExport: Button
    private lateinit var btnClearCache: Button
    private lateinit var btnRefresh: Button
    private lateinit var layoutLogHeader: LinearLayout
    private lateinit var ivLogArrow: ImageView
    private lateinit var tvLogTitle: TextView
    private lateinit var btnClearLog: Button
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
        layoutExportRow = findViewById(R.id.layoutExportRow)
        btnExport = findViewById(R.id.btnExport)
        layoutProgress = findViewById(R.id.layoutProgress)
        progressBar = findViewById(R.id.progressBar)
        tvProgress = findViewById(R.id.tvProgress)
        btnOpenAnki = findViewById(R.id.btnOpenAnki)
        btnNewExport = findViewById(R.id.btnNewExport)
        btnClearCache = findViewById(R.id.btnClearCache)
        btnRefresh = findViewById(R.id.btnRefresh)
        layoutLogHeader = findViewById(R.id.layoutLogHeader)
        ivLogArrow = findViewById(R.id.ivLogArrow)
        tvLogTitle = findViewById(R.id.tvLogTitle)
        btnClearLog = findViewById(R.id.btnClearLog)
        tvLog = findViewById(R.id.tvLog)

        btnToggleKey.setOnClickListener { toggleKeyInput() }
        btnSaveKey.setOnClickListener { saveApiKey() }
        btnExport.setOnClickListener { toggleExport() }
        btnOpenAnki.setOnClickListener { openInAnkiDroid() }
        btnNewExport.setOnClickListener { resetToExportState(); startExport() }
        btnClearCache.setOnClickListener { clearCache() }
        btnRefresh.setOnClickListener { refreshUI(); log("-- Đã làm mới --") }
        layoutLogHeader.setOnClickListener { toggleLog() }
        btnClearLog.setOnClickListener { clearLog() }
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
        btnToggleKey.text = if (keyInputVisible) "Ẩn" else "Thay đổi API Key"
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
            tvDbStatus.text = "Cơ sở dữ liệu: Đã kết nối"
        } else {
            tvDbStatus.text = "Cơ sở dữ liệu: Không tìm thấy tại $DB_PATH"
        }

        // Stats
        val stats = vocabReader.getStats()
        if (stats != null) {
            tvStats.text = buildString {
                append("Tổng từ: ${stats.totalWords}\n")
                append("Đã ôn tập: ${stats.reviewedWords}\n")
                append("Số sách: ${stats.bookCount}\n")
                append("Từ đầu tiên: ${stats.firstDate}\n")
                append("Từ mới nhất: ${stats.lastDate}\n")
                append("Bộ nhớ đệm từ điển: ${dictApi.cacheSize()} từ")
            }
        } else {
            tvStats.text = "Không đọc được cơ sở dữ liệu"
        }

        // MW Key
        val key = prefs.getString("mw_key", "") ?: ""
        if (key.isNotBlank()) {
            tvMwStatus.text = buildString {
                append("Trạng thái: ✓ Đã lưu\n")
                append("Key: ${key.take(8)}...\n")
                append("Nguồn: Merriam-Webster\n")
                append("Dự phòng: Free Dictionary")
            }
            etApiKey.setText(key)
        } else {
            tvMwStatus.text = buildString {
                append("Trạng thái: ⚠ Chưa có key\n")
                append("Nguồn: Free Dictionary API\n")
                append("Đăng ký miễn phí tại:\n")
                append("dictionaryapi.com/register")
            }
        }

        // Books
        val books = vocabReader.getBooks()
        val bookNames = mutableListOf("Tất cả")
        bookNames.addAll(books.map { "${it.name} (${it.wordCount})" })
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, bookNames)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinnerBooks.adapter = adapter

        // Cache button text
        btnClearCache.text = "Xoá bộ nhớ đệm (${dictApi.cacheSize()})"
    }

    // ── Actions ──

    private fun saveApiKey() {
        val key = etApiKey.text.toString().trim()
        if (key.isBlank()) {
            log("⚠ Key trống")
            return
        }
        prefs.edit().putString("mw_key", key).apply()
        log("✓ Đã lưu MW API key")
        toggleKeyInput()
        refreshUI()
    }

    private fun clearCache() {
        dictApi.clearCache()
        log("✓ Đã xoá bộ nhớ đệm từ điển")
        refreshUI()
    }

    private fun resetToExportState() {
        btnOpenAnki.visibility = View.GONE
        btnNewExport.visibility = View.GONE
        layoutExportRow.visibility = View.VISIBLE
        btnExport.text = "Xuất từ vựng"
        btnExport.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_export, 0, 0, 0)
        layoutProgress.visibility = View.GONE
        progressBar.progress = 0
        tvProgress.text = "0%"
    }

    private fun toggleExport() {
        if (exportJob?.isActive == true) {
            exportJob?.cancel()
            btnExport.text = "Xuất từ vựng"
            btnExport.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_export, 0, 0, 0)
            log("✕ Đã dừng xuất")
            return
        }
        startExport()
    }

    private fun startExport() {
        // Toggle export button to "Dừng"
        btnExport.text = "Dừng xuất"
        btnExport.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_stop, 0, 0, 0)
        btnOpenAnki.visibility = View.GONE
        btnNewExport.visibility = View.GONE
        layoutProgress.visibility = View.VISIBLE
        progressBar.progress = 0
        tvProgress.text = "0%"

        val selectedBook = spinnerBooks.selectedItem?.toString() ?: "Tất cả"
        val bookFilter = if (selectedBook == "Tất cả") null else {
            selectedBook.replace(Regex("\\s*\\(\\d+\\)$"), "")
        }
        val mwKey = prefs.getString("mw_key", "") ?: ""

        exportJob = CoroutineScope(Dispatchers.IO).launch {
            try {
                uiLog("▶ Đang đọc từ vựng...")

                val words = vocabReader.getWords(bookFilter)
                if (words.isEmpty()) {
                    uiLog("⚠ Không có từ nào")
                    resetExportBtn()
                    return@launch
                }
                uiLog("▶ Tìm thấy ${words.size} từ")

                // Lookup
                uiLog("▶ Đang tra từ điển...")
                if (mwKey.isBlank()) {
                    uiLog("ℹ Chưa có MW key, đang dùng Free Dictionary API")
                } else {
                    uiLog("ℹ Dùng Merriam-Webster API (key: ${mwKey.take(8)}...)")
                }

                for ((i, w) in words.withIndex()) {
                    if (!isActive) break
                    w.dict = dictApi.lookup(w.word, mwKey)
                    val d = w.dict
                    val audioTag = if (d.audioUrl.isNotBlank()) "[audio ✓]" else "[audio ✗]"
                    uiLog("  [${i + 1}/${words.size}] ${w.word} — ${d.source} $audioTag")
                    if (dictApi.lastError.isNotBlank() && i < 3) {
                        uiLog("    ⚠ ${dictApi.lastError}")
                    }
                    if (i % 10 == 0) dictApi.saveCache()
                    if (i % 3 == 0) delay(300)

                    // Update progress
                    val percent = ((i + 1) * 50) / words.size // 0-50% for lookup
                    withContext(Dispatchers.Main) {
                        progressBar.progress = percent
                        tvProgress.text = "$percent% — Tra từ điển: ${w.word}"
                    }
                }
                dictApi.saveCache()

                if (!isActive) { resetExportBtn(); return@launch }

                // Export
                uiLog("▶ Đang tạo file .apkg...")
                withContext(Dispatchers.Main) {
                    tvProgress.text = "50% — Đang tạo file..."
                }

                val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val outputDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val outputFile = File(outputDir, "koreader_vocab_$timestamp.apkg")

                exporter.export(words, outputFile, listener = object : AnkiExporter.ProgressListener {
                    override fun onProgress(current: Int, total: Int, word: String, status: String) {
                        val percent = 50 + (current * 50) / total // 50-100% for export
                        runOnUiThread {
                            log("  [$current/$total] $word — $status")
                            progressBar.progress = percent
                            tvProgress.text = "$percent% — Xuất: $word"
                        }
                    }
                })

                lastExportFile = outputFile

                withContext(Dispatchers.Main) {
                    progressBar.progress = 100
                    tvProgress.text = "100% — Hoàn tất!"
                    log("✓ Đã tạo: ${outputFile.name}")
                    log("▶ Lưu tại: ${outputFile.absolutePath}")
                    log("▶ ${words.size} thẻ, ${outputFile.length() / 1024} KB")

                    // Hide export row, show Anki + re-export buttons
                    layoutExportRow.visibility = View.GONE
                    btnOpenAnki.visibility = View.VISIBLE
                    btnNewExport.visibility = View.VISIBLE

                    refreshUI()
                }

            } catch (e: CancellationException) {
                uiLog("✕ Đã dừng xuất")
                resetExportBtn()
            } catch (e: Exception) {
                uiLog("⚠ Lỗi: ${e.message}")
                resetExportBtn()
            }
        }
    }

    private fun resetExportBtn() {
        runOnUiThread {
            btnExport.text = "Xuất từ vựng"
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
                startActivity(Intent.createChooser(intent, "Mở bằng..."))
            }
        } catch (e: Exception) {
            log("⚠ Không mở được AnkiDroid: ${e.message}")
        }
    }

    // ── Log ──

    private val logLines = mutableListOf<String>()

    private fun clearLog() {
        logLines.clear()
        tvLog.text = ""
        tvLogTitle.text = "Log"
    }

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
