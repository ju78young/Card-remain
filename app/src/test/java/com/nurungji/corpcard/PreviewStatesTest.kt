package com.nurungji.corpcard

import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.LinkedHashMap

/**
 * 화면이 여러 상황(빈 주·초과 사용·주말 결제·지난 주·영수증·지난 내역)에서도
 * 깨지지 않는지 미리보기 도구가 확인할 수 있도록 상태 JSON 묶음을 만든다.
 */
class PreviewStatesTest {

    private val today = LocalDate.of(2026, 11, 30) // 월요일

    private val media = MediaUrls(
        file = { name -> "img/$name" },
        thumb = { name -> "img/$name" }
    )

    private fun stateOf(book: BudgetBook, selected: String): String =
        StateJson.state(book, selected, today, media)

    private fun addReceipts(book: BudgetBook, entryId: String, files: List<Pair<String, String>>) {
        files.forEach { (file, name) ->
            book.addReceipt(
                entryId,
                Receipt(file, name, if (file.endsWith(".pdf")) Receipt.KIND_PDF else Receipt.KIND_IMAGE)
            )
        }
    }

    @Test
    fun `여러 상황의 미리보기 상태를 만든다`() {
        val states = LinkedHashMap<String, String>()

        // 1) 기준 화면: 영수증을 붙인 사용내역
        val main = BudgetBook()
        val lunch = main.addEntry(today, "뚱이한우국밥", 20_000, "08:32")
        addReceipts(main, lunch.id, listOf(
            "sample_receipt_1.jpg" to "",
            "sample_receipt_2.pdf" to "한우국밥_영수증.pdf"
        ))
        val coffee = main.addEntry(today.plusDays(1), "스타벅스 정관점", 9_000, "15:22")
        addReceipts(main, coffee.id, listOf("sample_receipt_2.jpg" to ""))
        main.addEntry(today.plusDays(2), "이마트 정관점", 32_500, "19:40")
        states["main"] = stateOf(main, main.keyOf(today))

        // 2) 한 건도 없는 주
        val empty = BudgetBook()
        states["empty"] = stateOf(empty, empty.keyOf(today))

        // 3) 예산 초과
        val over = BudgetBook()
        over.addEntry(today, "이마트 정관점", 85_000, "10:12")
        over.addEntry(today.plusDays(1), "스타벅스 정관점", 12_000, "09:05")
        over.addEntry(today.plusDays(2), "GS25 정관점", 4_800, "21:05")
        over.addEntry(today.plusDays(3), "뚱이한우국밥", 20_000, "12:30")
        over.addEntry(today.plusDays(4), "하이마트", 45_000, "19:40")
        states["over"] = stateOf(over, over.keyOf(today))

        // 4) 주말 결제가 금요일 칸에 붙는 경우
        val weekend = BudgetBook()
        weekend.addEntry(today.plusDays(5), "주말식당", 30_000, "13:00")
        weekend.addEntry(today.plusDays(6), "일요일카페", 7_500, "15:20")
        states["weekend"] = stateOf(weekend, weekend.keyOf(today))

        // 5) 지난 주를 보고 있는 경우(보관됨)
        val prev = BudgetBook()
        val prevEntry = prev.addEntry(today.minusWeeks(1), "지난주식당", 33_000, "18:00")
        addReceipts(prev, prevEntry.id, listOf("sample_receipt_3.jpg" to ""))
        prev.setBudget(prev.keyOf(today.minusWeeks(1)), 150_000)
        prev.closeWeek(prev.keyOf(today.minusWeeks(1)), today.minusWeeks(1).plusDays(4))
        states["prev"] = stateOf(prev, prev.keyOf(today.minusWeeks(1)))

        // 6) 긴 사용처 이름 / 여러 건
        val longName = BudgetBook()
        longName.addEntry(today, "부산광역시 기장군 정관읍 대형마트 문화센터 식당", 12_300, "12:01")
        longName.addEntry(today, "스타벅스", 5_600, "15:22")
        longName.addEntry(today, "GS25", 2_100, "22:10")
        states["long"] = stateOf(longName, longName.keyOf(today))

        // 7) 지난 내역이 여러 주 쌓인 화면
        val hist = BudgetBook()
        hist.addEntry(today, "이번주식당", 8_000, "12:00")
        for (weeks in 1..4) {
            val day = today.minusWeeks(weeks.toLong())
            val e = hist.addEntry(day, "지난주식당 $weeks", 20_000 + weeks * 1_000, "18:00")
            if (weeks <= 2) addReceipts(hist, e.id, listOf("sample_receipt_1.jpg" to ""))
            hist.closeWeek(hist.keyOf(day), day.plusDays(4))
        }
        states["history"] = stateOf(hist, hist.keyOf(today))

        val sb = StringBuilder("{")
        states.entries.forEachIndexed { i, (k, v) ->
            if (i > 0) sb.append(',')
            sb.append(StateJson.quote(k)).append(':').append(v)
        }
        sb.append('}')

        val dir = System.getProperty("corpcard.projectDir")?.let { File(it) }
        if (dir != null) {
            File(dir, "preview_states.json").writeText(sb.toString(), Charsets.UTF_8)
        }
    }

    @Test
    fun `문자 파싱 결과 고정본을 만든다`() {
        val sms = "[Web발신]\nMY COMPANY 1234 승인\n홍*동님\n11/30 08:32\n20,000원 일시불\n뚱이한우국밥"
        val parsed = CardSmsParser.parse(sms, today)
        val dir = System.getProperty("corpcard.projectDir")?.let { File(it) } ?: return
        File(dir, "preview_parsed.json").writeText(StateJson.parseResult(parsed, today), Charsets.UTF_8)
    }
}
