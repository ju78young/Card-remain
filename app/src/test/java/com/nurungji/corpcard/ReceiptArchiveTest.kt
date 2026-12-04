package com.nurungji.corpcard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipFile

/** 경리에게 넘길 영수증 ZIP — 이름 규칙·정렬·원본 그대로 담기 검사. */
class ReceiptArchiveTest {

    private val monday = LocalDate.of(2026, 11, 30)
    private val dir: File = File(System.getProperty("java.io.tmpdir"), "corpcard-zip-test-" + System.nanoTime())

    private fun receiptsDir(): File {
        val receipts = File(dir, "receipts").apply { mkdirs() }
        return receipts
    }

    private fun write(name: String, bytes: ByteArray): File {
        val file = File(receiptsDir(), name)
        file.writeBytes(bytes)
        return file
    }

    @Test
    fun `압축 이름은 날짜_요일_사용처_금액_순번 순서다`() {
        val book = BudgetBook()
        val tue = book.addEntry(monday.plusDays(1), "스타벅스 정관점", 9_000, "15:22")
        book.addReceipt(tue.id, Receipt("a.jpg"))
        book.addReceipt(tue.id, Receipt("b.jpg"))
        write("a.jpg", byteArrayOf(1, 2, 3))
        write("b.jpg", byteArrayOf(4, 5))

        val names = ReceiptArchive.plannedNames(book, book.keyOf(monday), receiptsDir())
        assertEquals(listOf("2026-12-01_화_스타벅스정관점_9000원_1.jpg", "2026-12-01_화_스타벅스정관점_9000원_2.jpg"), names)
    }

    @Test
    fun `날짜와 시간 순서로 정렬한다`() {
        val book = BudgetBook()
        val late = book.addEntry(monday, "저녁식당", 20_000, "19:40")
        val early = book.addEntry(monday, "아침식당", 8_000, "08:32")
        val next = book.addEntry(monday.plusDays(1), "점심식당", 12_000, "12:00")
        book.addReceipt(late.id, Receipt("c.jpg"))
        book.addReceipt(early.id, Receipt("a.jpg"))
        book.addReceipt(next.id, Receipt("b.jpg"))
        write("a.jpg", byteArrayOf(1))
        write("b.jpg", byteArrayOf(2))
        write("c.jpg", byteArrayOf(3))

        val names = ReceiptArchive.plannedNames(book, book.keyOf(monday), receiptsDir())
        assertEquals(3, names.size)
        assertTrue(names[0].startsWith("2026-11-30_월_아침식당_8000원_1"))
        assertTrue(names[1].startsWith("2026-11-30_월_저녁식당_20000원_1"))
        assertTrue(names[2].startsWith("2026-12-01_화_점심식당_12000원_1"))
    }

    @Test
    fun `이름에 쓸 수 없는 글자는 걷어 낸다`() {
        assertEquals("ABC", ReceiptArchive.sanitize("A/B:C*?\"<>|"))
        assertEquals("부산광역시기장군정관읍대형마트", ReceiptArchive.sanitize("부산광역시 기장군 정관읍 대형마트"))
        assertEquals(24, ReceiptArchive.sanitize("가".repeat(50)).length)
    }

    @Test
    fun `사용처가 비면 사용처로 적고 같은 이름은 번호를 더한다`() {
        val book = BudgetBook()
        val first = book.addEntry(monday, "", 5_000, "09:00")
        val second = book.addEntry(monday, "", 5_000, "09:00")
        book.addReceipt(first.id, Receipt("a.jpg"))
        book.addReceipt(second.id, Receipt("b.jpg"))
        write("a.jpg", byteArrayOf(1))
        write("b.jpg", byteArrayOf(2))

        val names = ReceiptArchive.plannedNames(book, book.keyOf(monday), receiptsDir())
        assertEquals(listOf("2026-11-30_월_사용처_5000원_1.jpg", "2026-11-30_월_사용처_5000원_1(2).jpg"), names)
    }

    @Test
    fun `파일이 없는 영수증은 빼고 원본 바이트 그대로 압축한다`() {
        val book = BudgetBook()
        val entry = book.addEntry(monday, "뚱이한우국밥", 20_000, "08:32")
        book.addReceipt(entry.id, Receipt("missing.jpg"))
        book.addReceipt(entry.id, Receipt("real.pdf", "영수증.pdf", Receipt.KIND_PDF))

        val original = ByteArray(2048) { (it % 251).toByte() }
        File(receiptsDir(), "real.pdf").writeBytes(original)

        val out = File(dir, "out.zip")
        val result = ReceiptArchive.create(out, book, book.keyOf(monday), receiptsDir())
        assertEquals(1, result!!.count)
        assertEquals("법카영수증_20261130-20261204.zip", ReceiptArchive.fileName(monday, monday.plusDays(4)))

        ZipFile(out).use { zip ->
            val entries = zip.entries().toList()
            assertEquals(1, entries.size)
            assertEquals("2026-11-30_월_뚱이한우국밥_20000원_1.pdf", entries[0].name)
            val bytes = zip.getInputStream(entries[0]).use { it.readBytes() }
            assertTrue(bytes.contentEquals(original))
        }
    }

    @Test
    fun `영수증이 없는 주는 압축을 만들지 않는다`() {
        val book = BudgetBook()
        book.addEntry(monday, "뚱이한우국밥", 20_000)
        val out = File(dir, "empty.zip")
        assertNull(ReceiptArchive.create(out, book, book.keyOf(monday), receiptsDir()))
        assertTrue(ReceiptArchive.plan(book, book.keyOf(monday), receiptsDir()).isEmpty())
    }

    @Test
    fun `보관한 지난 주도 그대로 내보낼 수 있다`() {
        val book = BudgetBook()
        val lastWeek = monday.minusWeeks(1)
        val entry = book.addEntry(lastWeek.plusDays(3), "지난주식당", 33_000, "18:00")
        book.addReceipt(entry.id, Receipt("old.jpg"))
        write("old.jpg", byteArrayOf(9, 9, 9))
        book.closeWeek(book.keyOf(lastWeek), monday)

        val out = File(dir, "last.zip")
        val result = ReceiptArchive.create(out, book, book.keyOf(lastWeek), receiptsDir())
        assertEquals(1, result!!.count)
        ZipFile(out).use { zip ->
            assertEquals("2026-11-26_목_지난주식당_33000원_1.jpg", zip.entries().toList()[0].name)
        }
    }
}
