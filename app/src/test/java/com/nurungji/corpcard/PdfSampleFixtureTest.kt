package com.nurungji.corpcard

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/**
 * 미리보기 도구(tools/pdf_preview.py)가 종이에 그려 볼 수 있도록
 * 앱과 똑같은 배치(PdfWeekLayout) 결과를 JSON 으로 뽑아 둔다.
 * 그래서 견본의 쪽 나눔·표 줄·영수증 격자는 실제 앱이 만드는 PDF 와 같다.
 */
class PdfSampleFixtureTest {

    private val monday = LocalDate.of(2026, 11, 30)
    private val today = LocalDate.of(2026, 12, 4)

    private fun sampleBook(): BudgetBook {
        val book = BudgetBook()
        fun entry(day: Int, place: String, amount: Int, time: String, shots: List<String>, pdf: String? = null): CardEntry {
            val e = book.addEntry(monday.plusDays(day.toLong()), place, amount, time)
            shots.forEach { book.addReceipt(e.id, Receipt(it)) }
            if (pdf != null) book.addReceipt(e.id, Receipt(pdf, "이마트_영수증.pdf", Receipt.KIND_PDF))
            return e
        }
        entry(0, "뚱이한우국밥", 20_000, "08:32", listOf("sample_receipt_1.jpg", "sample_receipt_2.jpg"))
        entry(0, "정관커피", 4_500, "10:05", listOf("sample_receipt_3.jpg"))
        entry(1, "스타벅스 정관점", 9_000, "15:22", listOf("sample_receipt_2.jpg", "sample_receipt_1.jpg"))
        entry(2, "이마트 정관점", 32_500, "19:40", listOf("sample_receipt_3.jpg"), pdf = "receipt.pdf")
        entry(3, "GS25 정관점", 4_800, "21:05", listOf("sample_receipt_1.jpg"))
        entry(4, "하이마트", 45_000, "19:40", listOf("sample_receipt_2.jpg", "sample_receipt_3.jpg"))
        book.setBudget(book.keyOf(monday), 150_000)
        book.closeWeek(book.keyOf(monday), today)
        return book
    }

    private fun color(rgb: Int): String = "#%06X".format(rgb and 0xFFFFFF)

    private fun opJson(op: PdfOp): String = when (op) {
        is PdfOp.TextOp ->
            "{\"t\":\"text\",\"x\":${op.x},\"y\":${op.y},\"text\":${StateJson.quote(op.text)}," +
                "\"size\":${op.size},\"bold\":${op.bold},\"color\":\"${color(op.color)}\"}"
        is PdfOp.LineOp ->
            "{\"t\":\"line\",\"x1\":${op.x1},\"y1\":${op.y1},\"x2\":${op.x2},\"y2\":${op.y2}," +
                "\"color\":\"${color(op.color)}\",\"w\":${op.width}}"
        is PdfOp.RectOp ->
            "{\"t\":\"rect\",\"x\":${op.x},\"y\":${op.y},\"w\":${op.w},\"h\":${op.h}," +
                "\"fill\":\"${color(op.fill)}\",\"stroke\":${op.stroke?.let { "\"${color(it)}\"" } ?: "null"}," +
                "\"radius\":${op.radius}}"
        is PdfOp.ImageOp ->
            "{\"t\":\"image\",\"name\":${StateJson.quote(op.name)},\"x\":${op.x},\"y\":${op.y}," +
                "\"w\":${op.w},\"h\":${op.h}}"
    }

    private fun write(doc: PdfDocument, name: String) {
        val sb = StringBuilder()
        sb.append("{\"width\":").append(doc.width).append(",\"height\":").append(doc.height).append(",\"pages\":[")
        doc.pages.forEachIndexed { i, ops ->
            if (i > 0) sb.append(',')
            sb.append('[')
            ops.forEachIndexed { j, op ->
                if (j > 0) sb.append(',')
                sb.append(opJson(op))
            }
            sb.append(']')
        }
        sb.append("]}")
        val dir = System.getProperty("corpcard.projectDir")?.let { File(it) } ?: return
        File(dir, name).writeText(sb.toString(), Charsets.UTF_8)
    }

    @Test
    fun `견본 PDF 배치를 만든다`() {
        val book = sampleBook()
        val key = book.keyOf(monday)

        val table = PdfWeekContent.of(book, key, false, today)!!
        val tableDoc = PdfWeekLayout().build(table)
        write(tableDoc, "pdf_sample_table.json")
        assertTrue(tableDoc.pages.isNotEmpty())

        val all = PdfWeekContent.of(book, key, true, today)!!
        val allDoc = PdfWeekLayout().build(all)
        write(allDoc, "pdf_sample_receipts.json")
        assertTrue(allDoc.pages.size >= 2)
        assertTrue(allDoc.pages.drop(1).any { page -> page.any { it is PdfOp.ImageOp } })
    }
}
