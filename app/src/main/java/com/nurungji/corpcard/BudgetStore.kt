package com.nurungji.corpcard

import android.content.Context

/** 앱 상태 저장. 예전 상태가 깨져 있으면 빈 장부로 안전하게 시작한다. */
class BudgetStore(context: Context) {
    private val prefs = context.getSharedPreferences("corp_card_calc", Context.MODE_PRIVATE)

    fun load(): BudgetBook = try {
        BudgetBook.parse(prefs.getString(KEY, null))
    } catch (t: Throwable) {
        BudgetBook()
    }

    fun save(book: BudgetBook) {
        prefs.edit().putString(KEY, book.serialize()).apply()
    }

    companion object {
        private const val KEY = "state_v1"
    }
}
