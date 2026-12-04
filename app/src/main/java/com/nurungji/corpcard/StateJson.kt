package com.nurungji.corpcard

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** 영수증 파일의 화면 주소(file:// …). 안드로이드 밖(테스트)에서는 빈 문자열. */
class MediaUrls(
    val file: (String) -> String = { "" },
    val thumb: (String) -> String = { "" }
)

/**
 * 웹 화면(assets/www)이 그대로 읽는 JSON을 만든다.
 * 안드로이드 클래스에 기대지 않으므로 JVM 단위 테스트에서도 같은 JSON을 검증/생성할 수 있다.
 */
object StateJson {

    private val MM_DD = DateTimeFormatter.ofPattern("M/d")

    fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    private fun badgeFor(diffWeeks: Long): String = when (diffWeeks) {
        0L -> "이번 주"
        -1L -> "지난 주"
        1L -> "다음 주"
        else -> if (diffWeeks < 0) "${-diffWeeks}주 전" else "${diffWeeks}주 후"
    }

    fun state(
        book: BudgetBook,
        selectedWeek: String,
        today: LocalDate,
        media: MediaUrls = MediaUrls()
    ): String {
        val s = book.summary(selectedWeek, today)
        val todayMonday = book.mondayOf(today)
        val diff = ChronoUnit.WEEKS.between(todayMonday, s.monday)
        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"ok\":true,")
        sb.append("\"today\":").append(quote(today.toString())).append(',')
        sb.append("\"todayLabel\":").append(quote(label(today))).append(',')
        sb.append("\"todayWeek\":").append(quote(todayMonday.toString())).append(',')
        sb.append("\"selected\":").append(quote(s.key)).append(',')
        sb.append("\"defaultBudget\":").append(book.defaultBudget).append(',')
        sb.append("\"appVersion\":").append(quote(BuildInfo.VERSION_NAME)).append(',')
        sb.append("\"week\":{")
        sb.append("\"key\":").append(quote(s.key)).append(',')
        sb.append("\"monday\":").append(quote(s.monday.toString())).append(',')
        sb.append("\"friday\":").append(quote(s.friday.toString())).append(',')
        sb.append("\"range\":").append(quote(rangeLabel(s.monday, s.friday))).append(',')
        sb.append("\"badge\":").append(quote(badgeFor(diff))).append(',')
        sb.append("\"relation\":").append(quote(if (diff == 0L) "current" else if (diff < 0) "past" else "future")).append(',')
        sb.append("\"budget\":").append(s.budget).append(',')
        sb.append("\"spent\":").append(s.spent).append(',')
        sb.append("\"remain\":").append(s.remain).append(',')
        sb.append("\"percent\":").append(s.percent).append(',')
        sb.append("\"dailyBase\":").append(s.dailyBase).append(',')
        sb.append("\"daysLeft\":").append(s.daysLeft).append(',')
        sb.append("\"perDayLeft\":").append(s.perDayLeft).append(',')
        sb.append("\"todayInWeek\":").append(s.todayInWeek).append(',')
        sb.append("\"todaySpent\":").append(s.todaySpent).append(',')
        sb.append("\"todayBase\":").append(s.todayBase).append(',')
        sb.append("\"todayRemain\":").append(s.todayRemain).append(',')
        sb.append("\"overspent\":").append(s.overspent).append(',')
        sb.append("\"budgetIsCustom\":").append(s.budgetIsCustom).append(',')
        sb.append("\"closed\":").append(s.closed).append(',')
        sb.append("\"savedAt\":").append(quote(s.savedAt)).append(',')
        sb.append("\"entryCount\":").append(s.entryCount).append(',')
        sb.append("\"receiptCount\":").append(s.receiptCount).append(',')

        sb.append("\"days\":[")
        s.days.forEachIndexed { i, d ->
            if (i > 0) sb.append(',')
            sb.append('{')
            sb.append("\"index\":").append(d.index).append(',')
            sb.append("\"date\":").append(quote(d.date.toString())).append(',')
            sb.append("\"mmdd\":").append(quote(d.date.format(MM_DD))).append(',')
            sb.append("\"weekday\":").append(quote(CardSmsParser.weekdayKo(d.date))).append(',')
            sb.append("\"isToday\":").append(d.isToday).append(',')
            sb.append("\"spent\":").append(d.spent).append(',')
            sb.append("\"receiptCount\":").append(d.entries.sumOf { it.receipts.size }).append(',')
            sb.append("\"entries\":[")
            d.entries.forEachIndexed { j, e ->
                if (j > 0) sb.append(',')
                sb.append('{')
                sb.append("\"id\":").append(quote(e.id)).append(',')
                sb.append("\"date\":").append(quote(e.date.toString())).append(',')
                sb.append("\"place\":").append(quote(e.place)).append(',')
                sb.append("\"amount\":").append(e.amount).append(',')
                sb.append("\"time\":").append(quote(e.time)).append(',')
                sb.append("\"mmdd\":").append(quote(e.date.format(MM_DD))).append(',')
                sb.append("\"weekend\":").append(e.date.dayOfWeek.value >= 6).append(',')
                sb.append("\"weekday\":").append(quote(CardSmsParser.weekdayKo(e.date))).append(',')
                sb.append("\"receipts\":[")
                e.receipts.forEachIndexed { k, r ->
                    if (k > 0) sb.append(',')
                    sb.append('{')
                    sb.append("\"file\":").append(quote(r.file)).append(',')
                    sb.append("\"name\":").append(quote(r.name)).append(',')
                    sb.append("\"kind\":").append(quote(r.kind)).append(',')
                    sb.append("\"url\":").append(quote(media.file(r.file))).append(',')
                    sb.append("\"thumb\":").append(quote(media.thumb(r.file))).append(',')
                    sb.append("\"label\":").append(quote(receiptLabel(r)))
                    sb.append('}')
                }
                sb.append(']')
                sb.append('}')
            }
            sb.append("]}")
        }
        sb.append("],")
        sb.append("\"weeksWithData\":[")
        val withData = book.weekKeys().filter { k -> (book.weekOrNull(k)?.entries?.isNotEmpty() == true) }
        withData.forEachIndexed { i, k ->
            if (i > 0) sb.append(',')
            sb.append(quote(k))
        }
        sb.append("]")
        sb.append('}')  // week

        // 지난 내역
        sb.append(",\"history\":[")
        book.history(today).forEachIndexed { i, h ->
            if (i > 0) sb.append(',')
            val hDiff = ChronoUnit.WEEKS.between(todayMonday, h.monday)
            sb.append('{')
            sb.append("\"key\":").append(quote(h.key)).append(',')
            sb.append("\"monday\":").append(quote(h.monday.toString())).append(',')
            sb.append("\"friday\":").append(quote(h.friday.toString())).append(',')
            sb.append("\"range\":").append(quote(rangeLabel(h.monday, h.friday))).append(',')
            sb.append("\"yearLabel\":").append(quote("${h.monday.year}년")).append(',')
            sb.append("\"badge\":").append(quote(badgeFor(hDiff))).append(',')
            sb.append("\"budget\":").append(h.budget).append(',')
            sb.append("\"spent\":").append(h.spent).append(',')
            sb.append("\"remain\":").append(h.remain).append(',')
            sb.append("\"count\":").append(h.count).append(',')
            sb.append("\"receiptCount\":").append(h.receiptCount).append(',')
            sb.append("\"closed\":").append(h.closed).append(',')
            sb.append("\"savedAt\":").append(quote(h.savedAt))
            sb.append('}')
        }
        sb.append(']')
        sb.append('}')  // root
        return sb.toString()
    }

    /** 영수증 목록에 보여 줄 이름. */
    fun receiptLabel(r: Receipt): String = when {
        r.name.isNotBlank() -> r.name
        r.isPdf -> "영수증.pdf"
        else -> "영수증 사진"
    }

    fun parseResult(p: ParsedSms, today: LocalDate): String {
        val date = p.date
        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"ok\":").append(p.ok).append(',')
        sb.append("\"cancelled\":").append(p.cancelled).append(',')
        sb.append("\"amount\":").append(p.amount).append(',')
        sb.append("\"date\":").append(if (date == null) "null" else quote(date.toString())).append(',')
        sb.append("\"mmdd\":").append(if (date == null) "\"\"" else quote(date.format(MM_DD))).append(',')
        sb.append("\"weekday\":").append(if (date == null) "\"\"" else quote(CardSmsParser.weekdayKo(date))).append(',')
        sb.append("\"weekend\":").append(date != null && date.dayOfWeek.value >= 6).append(',')
        sb.append("\"weekKey\":").append(if (date == null) "\"\"" else quote(BudgetBook.mondayOfDate(date).toString())).append(',')
        sb.append("\"place\":").append(quote(p.place)).append(',')
        sb.append("\"time\":").append(quote(p.time)).append(',')
        sb.append("\"warning\":").append(quote(p.warning)).append(',')
        sb.append("\"today\":").append(quote(today.toString()))
        sb.append('}')
        return sb.toString()
    }

    private fun label(date: LocalDate): String =
        "${date.monthValue}월 ${date.dayOfMonth}일 ${CardSmsParser.weekdayKo(date)}요일"

    private fun rangeLabel(monday: LocalDate, friday: LocalDate): String {
        val left = "${monday.monthValue}.${monday.dayOfMonth}(${CardSmsParser.weekdayKo(monday)})"
        val right = if (monday.monthValue == friday.monthValue)
            "${friday.dayOfMonth}(${CardSmsParser.weekdayKo(friday)})"
        else "${friday.monthValue}.${friday.dayOfMonth}(${CardSmsParser.weekdayKo(friday)})"
        return "$left ~ $right"
    }
}

/** 화면에 표시할 앱 버전 (build.gradle.kts 의 versionName 과 맞춘다). */
object BuildInfo {
    const val VERSION_NAME = "1.1.0"
}
