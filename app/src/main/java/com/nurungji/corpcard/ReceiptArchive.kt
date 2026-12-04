package com.nurungji.corpcard

import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 한 주의 영수증 파일만 모아 ZIP 하나로 만든다 — 경리에게 그대로 넘기는 파일.
 *
 * 압축 안의 이름은 `2026-12-01_화_스타벅스정관점_8500원_1.jpg` 처럼
 * 날짜·요일·사용처·금액·순번 순서라 폴더에서 바로 알아볼 수 있다.
 * 안드로이드 클래스에 기대지 않아 JVM 테스트에서 압축 내용까지 그대로 검증한다.
 */
object ReceiptArchive {

    data class PlanItem(
        val entryId: String,
        val date: LocalDate,
        val place: String,
        val amount: Int,
        val receipt: Receipt,
        val source: File,
        val entryName: String
    )

    data class Result(
        val file: File,
        val count: Int
    ) {
        val bytes: Long get() = file.length()
        val name: String get() = file.name
    }

    fun fileName(monday: LocalDate, friday: LocalDate): String =
        "법카영수증_${stamp(monday)}-${stamp(friday)}.zip"

    private fun stamp(date: LocalDate): String =
        "%04d%02d%02d".format(date.year, date.monthValue, date.dayOfMonth)

    /**
     * 압축에 넣을 파일 목록. 내역은 날짜→시간→사용처 순으로, 한 내역의 영수증은 붙인 순서대로.
     * 파일이 실제로 없는 영수증은 빼고, 이름이 겹치면 뒤에 번호를 더한다.
     */
    fun plan(book: BudgetBook, key: String, receiptsDir: File): List<PlanItem> {
        val record = book.weekOrNull(key) ?: return emptyList()
        val entries = record.entries
            .filter { it.receipts.isNotEmpty() }
            .sortedWith(compareBy({ it.date }, { if (it.time.isBlank()) "99:99" else it.time }, { it.place }))

        val used = HashSet<String>()
        val out = mutableListOf<PlanItem>()
        for (entry in entries) {
            var index = 0
            for (receipt in entry.receipts) {
                val source = File(receiptsDir, File(receipt.file).name)
                if (!source.exists() || source.length() <= 0L) continue
                index += 1
                val ext = source.extension.lowercase().ifBlank { if (receipt.isPdf) "pdf" else "jpg" }
                val base = baseName(entry, index)
                var name = "$base.$ext"
                var dup = 2
                while (!used.add(name)) {
                    name = "$base($dup).$ext"
                    dup += 1
                }
                out.add(PlanItem(entry.id, entry.date, entry.place, entry.amount, receipt, source, name))
            }
        }
        return out
    }

    /** 2026-12-01_화_스타벅스정관점_8500원_1 */
    fun baseName(entry: CardEntry, index: Int): String {
        val date = entry.date
        val weekday = CardSmsParser.weekdayKo(date)
        val place = sanitize(entry.place).ifBlank { "사용처" }
        return "${date}_${weekday}_${place}_${entry.amount}원_$index"
    }

    /** 파일 이름에 쓸 수 없는 글자를 걷어 낸다. */
    fun sanitize(text: String): String = text
        .trim()
        .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "")
        .replace(Regex("\\s+"), "")
        .take(24)

    fun create(out: File, book: BudgetBook, key: String, receiptsDir: File): Result? {
        val items = plan(book, key, receiptsDir)
        if (items.isEmpty()) return null

        out.parentFile?.mkdirs()
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            for (item in items) {
                zip.putNextEntry(ZipEntry(item.entryName))
                item.source.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        if (!out.exists() || out.length() <= 0L) return null
        return Result(out, items.size)
    }

    /** 샘플/테스트용 — 파일 없이 이름 규칙만 확인할 때. */
    fun plannedNames(book: BudgetBook, key: String, receiptsDir: File): List<String> =
        plan(book, key, receiptsDir).map { it.entryName }
}
