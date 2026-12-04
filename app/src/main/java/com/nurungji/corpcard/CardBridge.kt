package com.nurungji.corpcard

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import java.io.File
import java.time.LocalDate

/**
 * 웹 화면(assets/www/app.js)이 부르는 다리.
 * 모든 함수는 JSON 문자열을 돌려주고, 웹은 그 JSON 하나로 화면을 다시 그린다.
 */
class CardBridge(
    private val activity: MainActivity,
    private val receipts: ReceiptStore
) {

    private val store = BudgetStore(activity)
    private val book: BudgetBook = store.load()
    private val pdfExporter by lazy { PdfExporter(activity, receipts) }
    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())
    private val mediaUrls = MediaUrls(
        file = { name -> receipts.fileUrl(name) },
        thumb = { name -> receipts.thumbUrl(name) }
    )

    @Volatile
    private var selectedWeek: String = BudgetBook.mondayOfDate(LocalDate.now()).toString()

    private fun saveAndState(): String {
        store.save(book)
        return state()
    }

    fun state(): String = StateJson.state(book, selectedWeek, LocalDate.now(), mediaUrls)

    @JavascriptInterface
    fun appReady(): String {
        main.post { activity.onPageReady() }
        return synchronized(lock) { state() }
    }

    @JavascriptInterface
    fun getState(): String = synchronized(lock) { state() }

    @JavascriptInterface
    fun selectWeek(key: String): String = synchronized(lock) {
        runCatching { LocalDate.parse(key) }.getOrNull()?.let {
            selectedWeek = BudgetBook.mondayOfDate(it).toString()
        }
        state()
    }

    @JavascriptInterface
    fun shiftWeek(weeks: Int): String = synchronized(lock) {
        selectedWeek = LocalDate.parse(selectedWeek).plusWeeks(weeks.toLong()).toString()
        state()
    }

    @JavascriptInterface
    fun goToday(): String = synchronized(lock) {
        selectedWeek = BudgetBook.mondayOfDate(LocalDate.now()).toString()
        state()
    }

    @JavascriptInterface
    fun setBudget(amount: Int): String = synchronized(lock) {
        book.setBudget(selectedWeek, amount)
        saveAndState()
    }

    @JavascriptInterface
    fun resetWeek(): String = synchronized(lock) {
        // 이번 주 영수증 파일도 함께 지운다(내역을 지우면 붙은 영수증도 쓸 데가 없다)
        book.receiptsOfWeek(selectedWeek).forEach { receipts.delete(it.file) }
        book.resetWeek(selectedWeek)
        saveAndState()
    }

    /** 이번 주를 보관해 지난 내역에 남긴다. 내역은 그대로 둔다. */
    @JavascriptInterface
    fun saveWeek(): String = synchronized(lock) {
        book.closeWeek(selectedWeek, LocalDate.now())
        saveAndState()
    }

    /** 이번 주를 보관하고 다음 주로 넘어간다. */
    @JavascriptInterface
    fun startNewWeek(): String = synchronized(lock) {
        selectedWeek = book.startNewWeek(selectedWeek, LocalDate.now())
        saveAndState()
    }

    @JavascriptInterface
    fun reopenWeek(): String = synchronized(lock) {
        book.reopenWeek(selectedWeek)
        saveAndState()
    }

    @JavascriptInterface
    fun addEntry(dateKey: String, place: String, amount: Int, time: String): String = synchronized(lock) {
        val date = runCatching { LocalDate.parse(dateKey) }.getOrNull()
        if (date != null && amount > 0) {
            book.addEntry(date, place, amount, time)
            selectedWeek = BudgetBook.mondayOfDate(date).toString()
        }
        saveAndState()
    }

    @JavascriptInterface
    fun updateEntry(id: String, dateKey: String, place: String, amount: Int, time: String): String = synchronized(lock) {
        val date = runCatching { LocalDate.parse(dateKey) }.getOrNull()
        if (date != null && amount > 0) {
            book.updateEntry(id, date, place, amount, time)
            selectedWeek = BudgetBook.mondayOfDate(date).toString()
        }
        saveAndState()
    }

    @JavascriptInterface
    fun deleteEntry(id: String): String = synchronized(lock) {
        book.receiptsOf(id).forEach { receipts.delete(it.file) }
        book.deleteEntry(id)
        saveAndState()
    }

    // ---------------------------------------------------------------- 영수증

    /** 영수증 촬영(카메라). 다리에서 바로 화면을 닫고 결과는 onState 로 돌아온다. */
    @JavascriptInterface
    fun captureReceipt(entryId: String) {
        main.post { activity.captureReceipt(entryId) }
    }

    /** 갤러리 사진·PDF 파일 고르기. */
    @JavascriptInterface
    fun pickReceipts(entryId: String) {
        main.post { activity.pickReceipts(entryId) }
    }

    /** 메인 스레드에서 파일을 저장한 뒤 내역에 붙인다. */
    fun attachReceipts(entryId: String, saved: List<Receipt>): String = synchronized(lock) {
        saved.forEach { receipt -> book.addReceipt(entryId, receipt) }
        book.findEntry(entryId)?.let { entry ->
            selectedWeek = BudgetBook.mondayOfDate(entry.date).toString()
        }
        saveAndState()
    }

    @JavascriptInterface
    fun removeReceipt(entryId: String, file: String): String = synchronized(lock) {
        val removed = book.removeReceipt(entryId, file)
        if (removed != null) receipts.delete(removed.file)
        saveAndState()
    }

    /** PDF 영수증을 기기의 PDF 앱으로 연다. 사진은 화면 안에서 크게 본다. */
    @JavascriptInterface
    fun openReceiptPdf(file: String) {
        main.post { activity.openReceipt(file) }
    }

    /**
     * 화면이 file:// 사진을 못 읽는 기기가 있을 때의 마지막 수단.
     * 사진 파일을 data URL 로 넘겨 목록·크게 보기에서 반드시 보이게 한다.
     */
    @JavascriptInterface
    fun imageData(name: String, thumb: Boolean): String {
        return try {
            val bytes = receipts.bytes(name, thumb) ?: return ""
            val mime = when (File(name).extension.lowercase()) {
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                else -> "image/jpeg"
            }
            "data:$mime;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        } catch (t: Throwable) {
            ""
        }
    }

    // ---------------------------------------------------------------- 내보내기

    /** 그 주의 영수증만 ZIP 하나로. */
    @JavascriptInterface
    fun createReceiptZip(key: String): String {
        val week = synchronized(lock) { runCatching { LocalDate.parse(key) }.getOrNull() } ?: return errorJson("주를 찾지 못했습니다")
        val monday = BudgetBook.mondayOfDate(week)
        val friday = monday.plusDays(4)
        return try {
            synchronized(lock) {
                val out = pdfExporter.outZip(ReceiptArchive.fileName(monday, friday))
                val result = ReceiptArchive.create(out, book, monday.toString(), receipts.receiptsDir)
                    ?: return "{\"ok\":false,\"message\":${StateJson.quote("이 주에는 붙인 영수증이 없습니다")}}"
                "{" +
                    "\"ok\":true," +
                    "\"name\":${StateJson.quote(result.name)}," +
                    "\"count\":${result.count}," +
                    "\"size\":${result.bytes}," +
                    "\"sizeLabel\":${StateJson.quote(sizeLabel(result.bytes))}" +
                    "}"
            }
        } catch (t: Throwable) {
            android.util.Log.w("CorpCard", "영수증 ZIP 실패", t)
            errorJson("영수증 ZIP 을 만들지 못했습니다")
        }
    }

    /** 그 주의 사용내역 PDF. includeReceipts=true 면 영수증 사진도 함께 넣는다. */
    @JavascriptInterface
    fun createWeekPdf(key: String, includeReceipts: Boolean): String {
        val week = synchronized(lock) { runCatching { LocalDate.parse(key) }.getOrNull() } ?: return errorJson("주를 찾지 못했습니다")
        return try {
            synchronized(lock) {
                val result = pdfExporter.export(book, BudgetBook.mondayOfDate(week).toString(), includeReceipts, LocalDate.now())
                    ?: return "{\"ok\":false,\"message\":${StateJson.quote("이 주에는 저장할 사용내역이 없습니다")}}"
                "{" +
                    "\"ok\":true," +
                    "\"name\":${StateJson.quote(result.file.name)}," +
                    "\"pages\":${result.pages}," +
                    "\"entries\":${result.entries}," +
                    "\"receipts\":${result.receipts}," +
                    "\"includeReceipts\":$includeReceipts," +
                    "\"size\":${result.file.length()}," +
                    "\"sizeLabel\":${StateJson.quote(sizeLabel(result.file.length()))}" +
                    "}"
            }
        } catch (t: Throwable) {
            android.util.Log.w("CorpCard", "PDF 내보내기 실패", t)
            errorJson("PDF 를 만들지 못했습니다")
        }
    }

    @JavascriptInterface
    fun saveExport(name: String, kind: String) {
        main.post { activity.saveExport(name, kind) }
    }

    @JavascriptInterface
    fun shareExport(name: String, kind: String) {
        main.post { activity.shareExport(name, kind) }
    }

    private fun errorJson(message: String): String =
        "{\"ok\":false,\"message\":${StateJson.quote(message)}}"

    private fun sizeLabel(bytes: Long): String = when {
        bytes <= 0L -> "0B"
        bytes < 1024 -> "${bytes}B"
        bytes < 1024 * 1024 -> "${bytes / 1024}KB"
        else -> String.format("%.1fMB", bytes / 1024.0 / 1024.0)
    }

    // ---------------------------------------------------------------- 문자

    @JavascriptInterface
    fun parseSms(text: String): String = synchronized(lock) {
        val parsed = CardSmsParser.parse(text, LocalDate.now())
        StateJson.parseResult(parsed, LocalDate.now())
    }

    /** 문자 내용을 한 번에 파싱해서 등록하고 새 화면 상태를 돌려준다. */
    @JavascriptInterface
    fun addParsedSms(text: String): String = synchronized(lock) {
        val parsed = CardSmsParser.parse(text, LocalDate.now())
        if (parsed.ok) {
            book.addParsed(parsed)?.let { entry ->
                selectedWeek = BudgetBook.mondayOfDate(entry.date).toString()
            }
        }
        saveAndState()
    }

    @JavascriptInterface
    fun setDefaultBudget(amount: Int): String = synchronized(lock) {
        book.changeDefaultBudget(amount)
        saveAndState()
    }

    /** 클립보드는 메인 스레드에서만 읽을 수 있어 읽은 뒤 자바스크립트로 되돌려 준다. */
    @JavascriptInterface
    fun requestClipboard() {
        main.post {
            val text = runCatching { activity.readClipboard() }.getOrElse { "" }
            val js = "(function(){try{window.CorpCardApp&&window.CorpCardApp.onClipboard(${StateJson.quote(text)});}catch(e){}})()"
            activity.webView.evaluateJavascript(js, null)
        }
    }
}
