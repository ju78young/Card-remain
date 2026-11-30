package com.nurungji.corpcard

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import java.time.LocalDate

/**
 * 웹 화면(assets/www/app.js)이 부르는 다리.
 * 모든 함수는 JSON 문자열을 돌려주고, 웹은 그 JSON 하나로 화면을 다시 그린다.
 */
class CardBridge(private val activity: MainActivity) {

    private val store = BudgetStore(activity)
    private val book: BudgetBook = store.load()
    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var selectedWeek: String = BudgetBook.mondayOfDate(LocalDate.now()).toString()

    private fun saveAndState(): String {
        store.save(book)
        return state()
    }

    fun state(): String = StateJson.state(book, selectedWeek, LocalDate.now())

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
        book.resetWeek(selectedWeek)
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
        book.deleteEntry(id)
        saveAndState()
    }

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
