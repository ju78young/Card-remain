package com.nurungji.corpcard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 사용내역 PDF 배치 검사 — 쪽 나눔, 표가 종이 밖으로 나가지 않는지,
 * 영수증 페이지가 가로 3장·(긴 영수증) 2줄·(짧은 영수증) 3줄로 나뉘는지.
 */
class PdfWeekLayoutTest {

    private val monday = LocalDate.of(2026, 11, 30)
    private val today = monday

    private fun bookWithEntries(count: Int, receiptsPerEntry: Int = 0): Pair<BudgetBook, String> {
        val book = BudgetBook()
        for (i in 0 until count) {
            val day = monday.plusDays((i % 5).toLong())
            val entry = book.addEntry(day, "가맹점 $i", 1_000 + i, "%02d:00".format(8 + (i % 10)))
            repeat(receiptsPerEntry) { r ->
                book.addReceipt(entry.id, Receipt("r$i-$r.jpg"))
            }
        }
        return book to book.keyOf(monday)
    }

    private fun content(book: BudgetBook, key: String, includeReceipts: Boolean = false, sizer: ReceiptSizer = DefaultReceiptSizer()) =
        PdfWeekContent.of(book, key, includeReceipts, today)!!

    private fun build(book: BudgetBook, key: String, includeReceipts: Boolean = false, sizer: ReceiptSizer = DefaultReceiptSizer()) =
        PdfWeekLayout(sizer = sizer).build(content(book, key, includeReceipts))

    private fun assertInside(doc: PdfDocument) {
        doc.pages.forEachIndexed { p, ops ->
            for (op in ops) {
                when (op) {
                    is PdfOp.TextOp -> {
                        assertTrue("${p + 1}쪽 글자가 위로 넘침 ${op.text}", op.y >= op.size * 0.5f)
                        assertTrue("${p + 1}쪽 글자가 아래로 넘침 ${op.text}", op.y <= doc.height)
                        assertTrue("${p + 1}쪽 글자가 오른쪽으로 넘침 ${op.text}", op.x <= doc.width)
                        assertTrue("${p + 1}쪽 글자가 왼쪽으로 넘침 ${op.text}", op.x >= 0f)
                    }
                    is PdfOp.LineOp -> {
                        assertTrue(op.y1 >= 0f && op.y1 <= doc.height && op.y2 >= 0f && op.y2 <= doc.height)
                        assertTrue(op.x1 >= 0f && op.x1 <= doc.width && op.x2 >= 0f && op.x2 <= doc.width)
                    }
                    is PdfOp.RectOp -> {
                        assertTrue(op.x >= 0f && op.y >= 0f)
                        assertTrue(op.x + op.w <= doc.width + 0.5f)
                        assertTrue(op.y + op.h <= doc.height + 0.5f)
                    }
                    is PdfOp.ImageOp -> {
                        assertTrue(op.x >= 0f && op.y >= 0f)
                        assertTrue(op.x + op.w <= doc.width + 0.5f)
                        assertTrue(op.y + op.h <= doc.height + 0.5f)
                    }
                }
            }
        }
    }

    @Test
    fun `파일 이름은 법카사용내역_기간_pdf`() {
        val book = BudgetBook()
        book.addEntry(monday, "뚱이한우국밥", 20_000)
        assertEquals("법카사용내역_20261130-20261204.pdf", PdfText.fileName(monday, monday.plusDays(4)))
    }

    @Test
    fun `내역이 없으면 PDF 를 만들지 않는다`() {
        val book = BudgetBook()
        assertNull(PdfWeekContent.of(book, book.keyOf(monday), false, today))
    }

    @Test
    fun `정산표 한 장에 요일별 내역과 금액이 들어간다`() {
        val book = BudgetBook()
        book.addEntry(monday, "뚱이한우국밥", 20_000, "08:32")
        book.addEntry(monday.plusDays(1), "스타벅스 정관점", 9_000, "15:22")
        val key = book.keyOf(monday)

        val doc = build(book, key)
        assertEquals(1, doc.pages.size)
        val texts = doc.pages[0].filterIsInstance<PdfOp.TextOp>().map { it.text }
        assertTrue(texts.contains("법카 사용내역"))
        assertTrue(texts.any { it == "뚱이한우국밥" })
        assertTrue(texts.any { it == "20,000원" })
        assertTrue(texts.any { it.contains("주간 합계 (2건)") })
        assertTrue(texts.contains("남은 잔액"))
        assertTrue(doc.pages[0].none { it is PdfOp.ImageOp })
        assertInside(doc)
    }

    @Test
    fun `내역이 많으면 표가 여러 쪽으로 나뉘고 잘리지 않는다`() {
        val (book, key) = bookWithEntries(40, receiptsPerEntry = 1)
        val doc = build(book, key)
        assertTrue(doc.pages.size >= 2)
        assertInside(doc)
        // 모든 사용처가 어딘가에는 그려졌다
        val all = doc.pages.flatMap { it.filterIsInstance<PdfOp.TextOp>() }.map { it.text }.toSet()
        for (i in 0 until 40) assertTrue("가맹점 $i 이 PDF 에 없다", all.contains("가맹점 $i"))
    }

    @Test
    fun `영수증은 새 쪽에서 가로 3장씩, 긴 영수증은 2줄 6장까지 들어간다`() {
        val (book, key) = bookWithEntries(9, receiptsPerEntry = 1)
        val doc = build(book, key, includeReceipts = true)

        // 표 1쪽 + 영수증 2쪽(6장 + 3장)
        assertEquals(3, doc.pages.size)
        val receiptPage = doc.pages[1]
        val images = receiptPage.filterIsInstance<PdfOp.ImageOp>()
        assertEquals(6, images.size)
        // 가로 3열: x 좌표가 3가지
        assertEquals(3, images.map { Math.round(it.x) }.distinct().size)
        assertEquals(2, images.map { Math.round(it.y) }.distinct().size)
        assertTrue(receiptPage.filterIsInstance<PdfOp.TextOp>().any { it.text == "첨부 영수증" })
        assertInside(doc)
    }

    @Test
    fun `남은 영수증은 다음 쪽으로 이어진다`() {
        val (book, key) = bookWithEntries(9, receiptsPerEntry = 1)
        val doc = build(book, key, includeReceipts = true)
        assertEquals(6, doc.pages[1].filterIsInstance<PdfOp.ImageOp>().size)
        assertEquals(3, doc.pages[2].filterIsInstance<PdfOp.ImageOp>().size)

        val (book2, key2) = bookWithEntries(9, receiptsPerEntry = 2)
        val doc2 = build(book2, key2, includeReceipts = true)
        assertEquals(18, doc2.pages.drop(1).sumOf { page -> page.filterIsInstance<PdfOp.ImageOp>().size })
        assertInside(doc2)
    }

    @Test
    fun `짧은 영수증은 3줄 9장까지 한 쪽에 들어간다`() {
        val (book, key) = bookWithEntries(9, receiptsPerEntry = 1)
        val shortSizer = DefaultReceiptSizer(0.85f) // 가로로 넓은 영수증
        val doc = PdfWeekLayout(sizer = shortSizer).build(content(book, key, includeReceipts = true, sizer = shortSizer))

        assertEquals(2, doc.pages.size)
        val images = doc.pages[1].filterIsInstance<PdfOp.ImageOp>()
        assertEquals(9, images.size)
        assertEquals(3, images.map { Math.round(it.x) }.distinct().size)
        assertEquals(3, images.map { Math.round(it.y) }.distinct().size)
        assertInside(doc)
    }

    @Test
    fun `영수증마다 날짜·사용처·금액 설명이 붙는다`() {
        val (book, key) = bookWithEntries(3, receiptsPerEntry = 1)
        val doc = build(book, key, includeReceipts = true)
        val page = doc.pages[1]
        val texts = page.filterIsInstance<PdfOp.TextOp>().map { it.text }
        for (i in 0 until 3) {
            assertTrue("가맹점 $i 설명이 없다", texts.contains("가맹점 $i"))
            assertTrue(texts.any { it.contains("(${CardSmsParser.weekdayKo(monday.plusDays(i.toLong()))})") })
        }
        // 금액 설명은 '11.30 (월) · 1,000원' 꼴
        assertTrue(texts.any { it.contains("1,000원") })
    }

    @Test
    fun `영수증 없이 만들면 표만 나온다`() {
        val (book, key) = bookWithEntries(5, receiptsPerEntry = 2)
        val withOut = build(book, key, includeReceipts = false)
        val withAll = build(book, key, includeReceipts = true)
        assertEquals(1, withOut.pages.size)
        assertTrue(withAll.pages.size >= 2)
        assertTrue(withOut.pages[0].none { it is PdfOp.ImageOp })
    }

    @Test
    fun `PDF 영수증은 사진이 아니라 파일 목록으로 적는다`() {
        val book = BudgetBook()
        val entry = book.addEntry(monday, "이마트 정관점", 32_500, "19:40")
        book.addReceipt(entry.id, Receipt("a.jpg"))
        book.addReceipt(entry.id, Receipt("b.pdf", "이마트_영수증.pdf", Receipt.KIND_PDF))
        val doc = build(book, book.keyOf(monday), includeReceipts = true)
        val texts = doc.pages.flatMap { it.filterIsInstance<PdfOp.TextOp>() }.map { it.text }
        assertTrue(texts.any { it == "PDF 영수증 1개" })
        assertTrue(texts.any { it.contains("이마트_영수증.pdf") })
    }

    @Test
    fun `쪽 번호가 꼬리말에 들어간다`() {
        val (book, key) = bookWithEntries(40, receiptsPerEntry = 1)
        val doc = build(book, key, includeReceipts = true)
        val footer = doc.pages.last().filterIsInstance<PdfOp.TextOp>().map { it.text }
        assertTrue(footer.any { it.endsWith("${doc.pages.size}쪽") })
    }
}
