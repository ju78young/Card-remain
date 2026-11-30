package com.nurungji.corpcard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BudgetBookTest {

    private val monday = LocalDate.of(2026, 11, 30) // 이번 주 월요일

    @Test
    fun `기본 예산은 12만원이고 하루 기준은 2만4천원이다`() {
        val book = BudgetBook()
        val s = book.summary(book.keyOf(monday), monday)
        assertEquals(120_000, s.budget)
        assertEquals(0, s.spent)
        assertEquals(120_000, s.remain)
        assertEquals(24_000, s.dailyBase)
        assertEquals(5, s.days.size)
        assertEquals(monday, s.days[0].date)
        assertEquals(monday.plusDays(4), s.days[4].date)
    }

    @Test
    fun `2만원을 쓰면 잔액 10만원 오늘 남은 금액 4천원`() {
        val book = BudgetBook()
        book.addEntry(monday, "뚱이한우국밥", 20_000, "08:32")
        val s = book.summary(book.keyOf(monday), monday)
        assertEquals(20_000, s.spent)
        assertEquals(100_000, s.remain)
        assertEquals(17, s.percent)
        assertEquals(20_000, s.todaySpent)
        assertEquals(4_000, s.todayRemain)
        assertEquals(20_000, s.perDayLeft)
        assertTrue(s.todayInWeek)
        assertEquals(1, s.days[0].entries.size)
        assertEquals("뚱이한우국밥", s.days[0].entries[0].place)
    }

    @Test
    fun `하루 여러 건을 요일별로 합산한다`() {
        val book = BudgetBook()
        book.addEntry(monday, "뚱이한우국밥", 20_000)
        book.addEntry(monday, "스타벅스 정관점", 8_500)
        book.addEntry(monday.plusDays(1), "이마트 정관점", 15_000)
        val s = book.summary(book.keyOf(monday), monday)
        assertEquals(28_500, s.days[0].spent)
        assertEquals(15_000, s.days[1].spent)
        assertEquals(43_500, s.spent)
        assertEquals(76_500, s.remain)
    }

    @Test
    fun `주가 다르면 기록도 예산도 따로다`() {
        val book = BudgetBook()
        book.addEntry(monday, "뚱이한우국밥", 20_000)
        val nextMonday = monday.plusWeeks(1)
        val thisWeek = book.summary(book.keyOf(monday), monday)
        val nextWeek = book.summary(book.keyOf(nextMonday), monday)
        assertEquals(20_000, thisWeek.spent)
        assertEquals(0, nextWeek.spent)
        assertEquals(120_000, nextWeek.remain)
        assertFalse(nextWeek.todayInWeek)
        assertEquals(5, nextWeek.daysLeft)
    }

    @Test
    fun `예산을 바꾸면 하루 기준도 같이 바뀐다`() {
        val book = BudgetBook()
        book.setBudget(book.keyOf(monday), 150_000)
        val s = book.summary(book.keyOf(monday), monday)
        assertEquals(150_000, s.budget)
        assertEquals(30_000, s.dailyBase)
        assertTrue(s.budgetIsCustom)
    }

    @Test
    fun `예산을 넘기면 음수 잔액과 초과 표시`() {
        val book = BudgetBook()
        book.addEntry(monday, "이마트 정관점", 130_000)
        val s = book.summary(book.keyOf(monday), monday)
        assertEquals(-10_000, s.remain)
        assertTrue(s.overspent)
        assertEquals(108, s.percent)
        assertEquals(-106_000, s.todayRemain) // 하루 기준 24,000 - 130,000
    }

    @Test
    fun `초기화하면 내역이 지워지고 예산이 기본값으로 돌아간다`() {
        val book = BudgetBook()
        book.setBudget(book.keyOf(monday), 150_000)
        book.addEntry(monday, "뚱이한우국밥", 20_000)
        book.resetWeek(book.keyOf(monday))
        val s = book.summary(book.keyOf(monday), monday)
        assertEquals(0, s.spent)
        assertEquals(120_000, s.budget)
        assertFalse(s.budgetIsCustom)
    }

    @Test
    fun `주말 결제는 그 주 금요일 칸에 붙고 합계에 들어간다`() {
        val book = BudgetBook()
        val saturday = monday.plusDays(5)
        book.addEntry(saturday, "주말식당", 30_000)
        val s = book.summary(book.keyOf(monday), monday)
        assertEquals(30_000, s.spent)
        assertEquals(30_000, s.days[4].spent)
        assertEquals(saturday, s.days[4].entries[0].date)
    }

    @Test
    fun `수정하면 날짜와 금액이 바뀌고 주가 다르면 옮겨간다`() {
        val book = BudgetBook()
        val e = book.addEntry(monday, "뚱이한우국밥", 20_000)
        book.updateEntry(e.id, monday.plusDays(1), "스타벅스 정관점", 8_500)
        val s = book.summary(book.keyOf(monday), monday)
        assertEquals(0, s.days[0].spent)
        assertEquals(8_500, s.days[1].spent)

        book.updateEntry(e.id, monday.plusWeeks(1), "이마트 정관점", 15_000)
        assertEquals(0, book.summary(book.keyOf(monday), monday).spent)
        assertEquals(15_000, book.summary(book.keyOf(monday.plusWeeks(1)), monday).spent)
    }

    @Test
    fun `삭제`() {
        val book = BudgetBook()
        val e = book.addEntry(monday, "뚱이한우국밥", 20_000)
        assertTrue(book.deleteEntry(e.id))
        assertEquals(0, book.summary(book.keyOf(monday), monday).spent)
        assertFalse(book.deleteEntry(e.id))
    }

    @Test
    fun `없는 내역 수정은 null`() {
        val book = BudgetBook()
        assertNull(book.updateEntry("nope", monday, "x", 1000))
    }

    @Test
    fun `저장하고 다시 읽으면 그대로다`() {
        val book = BudgetBook()
        book.setBudget(book.keyOf(monday), 150_000)
        book.addEntry(monday, "뚱이한우국밥", 20_000, "08:32")
        book.addEntry(monday.plusDays(2), "GS25\t정관점", 4_800)
        val restored = BudgetBook.parse(book.serialize())
        val a = book.summary(book.keyOf(monday), monday)
        val b = restored.summary(restored.keyOf(monday), monday)
        assertEquals(a.budget, b.budget)
        assertEquals(a.spent, b.spent)
        assertEquals(a.days[0].entries[0].place, b.days[0].entries[0].place)
        assertEquals("GS25\t정관점", b.days[2].entries[0].place)
        assertEquals("08:32", b.days[0].entries[0].time)
    }

    @Test
    fun `빈 저장값이나 깨진 값은 기본 상태로 시작한다`() {
        assertEquals(120_000, BudgetBook.parse(null).summary(BudgetBook().keyOf(monday), monday).budget)
        assertEquals(120_000, BudgetBook.parse("garbage").defaultBudget)
        assertEquals(0, BudgetBook.parse("garbage").summary("2026-11-30", monday).spent)
        assertNotNull(BudgetBook.parse("v1\n"))
    }

    @Test
    fun `문자 파싱 결과를 바로 등록한다`() {
        val book = BudgetBook()
        val r = CardSmsParser.parse("11/30 08:32 20,000원 일시불 뚱이한우국밥", monday)
        val e = book.addParsed(r)
        assertNotNull(e)
        assertEquals(20_000, book.summary(book.keyOf(monday), monday).spent)
    }

    @Test
    fun `금액이 0인 파싱 결과는 등록하지 않는다`() {
        val book = BudgetBook()
        val r = CardSmsParser.parse("11/30 승인 뚱이한우국밥", monday)
        assertNull(book.addParsed(r))
    }

    @Test
    fun `금요일에는 남은 평일이 하루뿐이다`() {
        val book = BudgetBook()
        val friday = monday.plusDays(4)
        val s = book.summary(book.keyOf(monday), friday)
        assertEquals(1, s.daysLeft)
        assertEquals(120_000, s.perDayLeft)
        assertEquals(5, s.days.size)
    }
}
