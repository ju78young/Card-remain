package com.nurungji.corpcard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 영수증 붙이기·보관·지난 내역·저장 형식(예전 버전 호환) 검사. */
class ReceiptModelTest {

    private val monday = LocalDate.of(2026, 11, 30)

    @Test
    fun `내역에 영수증을 붙이고 지울 수 있다`() {
        val book = BudgetBook()
        val entry = book.addEntry(monday, "뚱이한우국밥", 20_000, "08:32")

        book.addReceipt(entry.id, Receipt("a1.jpg", "", Receipt.KIND_IMAGE))
        book.addReceipt(entry.id, Receipt("b2.pdf", "영수증_11월.pdf", Receipt.KIND_PDF))

        assertEquals(2, book.receiptsOf(entry.id).size)
        assertEquals(2, book.summary(book.keyOf(monday), monday).receiptCount)
        assertEquals(2, book.weekOrNull(book.keyOf(monday))!!.receiptCount)

        val removed = book.removeReceipt(entry.id, "a1.jpg")
        assertEquals("a1.jpg", removed?.file)
        assertEquals(1, book.receiptsOf(entry.id).size)
        assertNull(book.removeReceipt(entry.id, "없는파일.jpg"))
    }

    @Test
    fun `같은 영수증을 두 번 붙이지 않는다`() {
        val book = BudgetBook()
        val entry = book.addEntry(monday, "스타벅스", 5_600)
        book.addReceipt(entry.id, Receipt("same.jpg"))
        book.addReceipt(entry.id, Receipt("same.jpg"))
        assertEquals(1, book.receiptsOf(entry.id).size)
    }

    @Test
    fun `영수증과 보관 표시가 저장하고 다시 읽어도 그대로다`() {
        val book = BudgetBook()
        val entry = book.addEntry(monday, "뚱이한우국밥", 20_000, "08:32")
        book.addReceipt(entry.id, Receipt("a1.jpg", "영수증;1.jpg", Receipt.KIND_IMAGE))
        book.addReceipt(entry.id, Receipt("b2.pdf", "11월~12월.pdf", Receipt.KIND_PDF))
        book.closeWeek(book.keyOf(monday), monday)

        val again = BudgetBook.parse(book.serialize())
        val loaded = again.findEntry(entry.id)!!
        assertEquals(2, loaded.receipts.size)
        assertEquals("영수증;1.jpg", loaded.receipts[0].name)
        assertEquals("11월~12월.pdf", loaded.receipts[1].name)
        assertEquals(Receipt.KIND_PDF, loaded.receipts[1].kind)
        assertTrue(again.weekOrNull(book.keyOf(monday))!!.closed)
        assertEquals(monday.toString(), again.weekOrNull(book.keyOf(monday))!!.savedAt)
    }

    @Test
    fun `v1_0_1 저장 형식도 그대로 읽는다`() {
        // 예전 앱이 저장한 모양: w 는 3칸, e 는 7칸(영수증 없음)
        val old = """
            v1
            d	120000
            w	2026-11-30	150000
            e	2026-11-30	abc123	2026-11-30	20000	08:32	뚱이한우국밥
            e	2026-11-30	def456	2026-12-01	8500	12:10	스타벅스 정관점
        """.trimIndent() + "\n"

        val book = BudgetBook.parse(old)
        val summary = book.summary("2026-11-30", monday)
        assertEquals(150_000, summary.budget)
        assertEquals(28_500, summary.spent)
        assertEquals(0, summary.receiptCount)
        assertFalse(summary.closed)
        assertEquals("스타벅스 정관점", book.findEntry("def456")!!.place)
    }

    @Test
    fun `주가 바뀌어도 내역은 지워지지 않고 지난 내역에 쌓인다`() {
        val book = BudgetBook()
        book.addEntry(monday, "뚱이한우국밥", 20_000)
        val lastWeek = monday.minusWeeks(1)
        book.addEntry(lastWeek, "지난주식당", 33_000)

        // 초기화하지 않고 다음 주를 봐도 지난 주 내역이 그대로 있다
        val nextWeek = book.summary(book.keyOf(monday.plusWeeks(1)), monday)
        assertEquals(0, nextWeek.spent)
        val history = book.history(monday)
        assertEquals(1, history.size)
        assertEquals(lastWeek.toString(), history[0].key)
        assertEquals(33_000, history[0].spent)
        assertEquals(1, history[0].count)
    }

    @Test
    fun `지난 내역은 최신 주부터이고 이번 주는 빠진다`() {
        val book = BudgetBook()
        book.addEntry(monday, "이번주", 1_000)
        book.addEntry(monday.minusWeeks(1), "지난주", 2_000)
        book.addEntry(monday.minusWeeks(3), "3주전", 3_000)
        book.closeWeek(book.keyOf(monday.minusWeeks(2)), monday) // 내역 없이 보관만 한 주

        val history = book.history(monday)
        assertEquals(3, history.size)
        assertEquals(monday.minusWeeks(1).toString(), history[0].key)
        assertEquals(monday.minusWeeks(2).toString(), history[1].key)
        assertEquals(monday.minusWeeks(3).toString(), history[2].key)
        assertTrue(history[1].closed)
        assertEquals(0, history[1].count)
    }

    @Test
    fun `이번 주라도 보관했으면 지난 내역에서 볼 수 있다`() {
        val book = BudgetBook()
        book.addEntry(monday, "뚱이한우국밥", 20_000)
        assertEquals(0, book.history(monday).size)

        book.closeWeek(book.keyOf(monday), monday)
        val history = book.history(monday)
        assertEquals(1, history.size)
        assertEquals(monday.toString(), history[0].key)
        assertTrue(history[0].closed)
        assertEquals(20_000, history[0].spent)
    }

    @Test
    fun `새 주 시작은 이번 주를 보관하고 다음 주로 넘어간다`() {
        val book = BudgetBook()
        book.addEntry(monday, "뚱이한우국밥", 20_000)
        val key = book.keyOf(monday)

        val next = book.startNewWeek(key, monday)

        assertEquals(monday.plusWeeks(1).toString(), next)
        assertTrue(book.weekOrNull(key)!!.closed)
        assertEquals(0, book.summary(next, monday).spent)
        assertEquals(120_000, book.summary(next, monday).budget)
        assertEquals(20_000, book.summary(key, monday).spent)
    }

    @Test
    fun `초기화하면 보관 표시도 풀린다`() {
        val book = BudgetBook()
        book.addEntry(monday, "뚱이한우국밥", 20_000)
        val key = book.keyOf(monday)
        book.closeWeek(key, monday)
        book.resetWeek(key)
        assertFalse(book.weekOrNull(key)!!.closed)
        assertEquals(0, book.summary(key, monday).spent)
    }

    @Test
    fun `날짜를 옮겨도 영수증은 따라간다`() {
        val book = BudgetBook()
        val entry = book.addEntry(monday, "뚱이한우국밥", 20_000)
        book.addReceipt(entry.id, Receipt("a1.jpg"))
        book.updateEntry(entry.id, monday.plusDays(2), "뚱이한우국밥", 21_000)
        assertEquals(1, book.receiptsOf(entry.id).size)
        assertEquals(21_000, book.summary(book.keyOf(monday), monday).spent)
    }
}
