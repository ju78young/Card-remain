package com.nurungji.corpcard

import java.time.LocalDate
import java.util.UUID

/** 법카 결제 한 건. */
data class CardEntry(
    val id: String,
    val date: LocalDate,
    val place: String,
    val amount: Int,
    val time: String = ""
)

/** 한 주(월~금)의 예산과 결제 내역. key 는 그 주 월요일 날짜. */
class WeekRecord(val monday: LocalDate) {
    var budget: Int = BudgetBook.DEFAULT_BUDGET
    val entries: MutableList<CardEntry> = mutableListOf()
    val friday: LocalDate get() = monday.plusDays(4)
}

/** 화면에 그릴 하루(월~금). 주말 결제는 금요일 칸에 붙는다. */
data class DayCell(
    val index: Int,
    val date: LocalDate,
    val spent: Int,
    val isToday: Boolean,
    val entries: List<CardEntry>
)

data class WeekSummary(
    val key: String,
    val monday: LocalDate,
    val friday: LocalDate,
    val budget: Int,
    val spent: Int,
    val remain: Int,
    val percent: Int,
    val dailyBase: Int,
    val daysLeft: Int,
    val perDayLeft: Int,
    val todayInWeek: Boolean,
    val today: LocalDate,
    val todaySpent: Int,
    val todayBase: Int,
    val todayRemain: Int,
    val overspent: Boolean,
    val budgetIsCustom: Boolean,
    val days: List<DayCell>
)

/**
 * 주간 법카 예산 관리의 핵심 모델.
 *
 * - 주 단위는 월요일 시작, 금요일 끝. 주말 결제도 그 주 합계에는 포함한다.
 * - 저장은 탭 구분 텍스트(serialize/parse)로 해서 안드로이드 밖(JVM 테스트)에서도 그대로 검증한다.
 */
class BudgetBook(var defaultBudget: Int = DEFAULT_BUDGET) {

    private val weeks = LinkedHashMap<String, WeekRecord>()

    // ---------------------------------------------------------------- 주 선택

    fun mondayOf(date: LocalDate): LocalDate = mondayOfDate(date)

    fun keyOf(date: LocalDate): String = mondayOf(date).toString()

    fun weekKeys(): List<String> = weeks.keys.toList()

    fun weekOrCreate(key: String): WeekRecord {
        val monday = LocalDate.parse(key)
        return weeks.getOrPut(key) { WeekRecord(monday).also { it.budget = defaultBudget } }
    }

    fun weekOrNull(key: String): WeekRecord? = weeks[key]

    fun weekOf(date: LocalDate): WeekRecord = weekOrCreate(keyOf(date))

    // ---------------------------------------------------------------- 내역

    fun addEntry(date: LocalDate, place: String, amount: Int, time: String = ""): CardEntry {
        val record = weekOf(date)
        val entry = CardEntry(
            id = UUID.randomUUID().toString().replace("-", "").take(10),
            date = date,
            place = place.trim(),
            amount = amount,
            time = time
        )
        record.entries.add(entry)
        return entry
    }

    fun addParsed(parsed: ParsedSms): CardEntry? {
        val date = parsed.date ?: return null
        if (parsed.amount <= 0) return null
        return addEntry(date, parsed.place, parsed.amount, parsed.time)
    }

    fun findEntry(id: String): CardEntry? =
        weeks.values.asSequence().flatMap { it.entries.asSequence() }.firstOrNull { it.id == id }

    fun updateEntry(id: String, date: LocalDate, place: String, amount: Int, time: String = ""): CardEntry? {
        val old = findEntry(id) ?: return null
        // 날짜가 바뀌면 다른 주로 옮겨야 한다
        if (keyOf(old.date) != keyOf(date)) {
            weeks[keyOf(old.date)]?.entries?.remove(old)
        }
        val updated = old.copy(date = date, place = place.trim(), amount = amount, time = time)
        val record = weekOf(date)
        val idx = record.entries.indexOfFirst { it.id == id }
        if (idx >= 0) record.entries[idx] = updated else record.entries.add(updated)
        return updated
    }

    fun deleteEntry(id: String): Boolean {
        for (record in weeks.values) {
            if (record.entries.removeAll { it.id == id }) return true
        }
        return false
    }

    fun setBudget(key: String, amount: Int) {
        weekOrCreate(key).budget = amount.coerceAtLeast(0)
    }

    /** 해당 주 내역을 지우고 예산을 기본값으로 되돌린다. */
    fun resetWeek(key: String) {
        val record = weekOrCreate(key)
        record.entries.clear()
        record.budget = defaultBudget
    }

    fun changeDefaultBudget(amount: Int) {
        defaultBudget = amount.coerceAtLeast(0)
    }

    // ---------------------------------------------------------------- 계산

    fun summary(key: String, today: LocalDate): WeekSummary {
        val record = weekOrNull(key) ?: WeekRecord(LocalDate.parse(key)).also { it.budget = defaultBudget }
        val monday = record.monday
        val friday = record.friday

        val spent = record.entries.sumOf { it.amount }
        val remain = record.budget - spent
        val dailyBase = Math.round(record.budget / 5.0).toInt()
        val percent = if (record.budget <= 0) 0 else Math.round(spent * 100.0 / record.budget).toInt()

        val todayInWeek = !today.isBefore(monday) && !today.isAfter(friday)
        val todayIndex = if (todayInWeek) today.dayOfWeek.value - 1 else -1
        val daysLeft = when {
            todayInWeek -> 5 - todayIndex
            today.isBefore(monday) -> 5
            else -> 0
        }
        val perDayLeft = if (remain > 0 && daysLeft > 0) remain / daysLeft else 0

        val days = (0..4).map { i ->
            val date = monday.plusDays(i.toLong())
            val cellEntries = record.entries
                .filter { entry ->
                    val idx = entry.date.dayOfWeek.value - 1
                    if (idx >= 5) i == 4 else idx == i
                }
                .sortedWith(compareBy({ it.date }, { it.time }))
            DayCell(
                index = i,
                date = date,
                spent = cellEntries.sumOf { it.amount },
                isToday = date == today,
                entries = cellEntries
            )
        }

        val todaySpent = record.entries.filter { it.date == today }.sumOf { it.amount }

        return WeekSummary(
            key = key,
            monday = monday,
            friday = friday,
            budget = record.budget,
            spent = spent,
            remain = remain,
            percent = percent,
            dailyBase = dailyBase,
            daysLeft = daysLeft,
            perDayLeft = perDayLeft,
            todayInWeek = todayInWeek,
            today = today,
            todaySpent = todaySpent,
            todayBase = dailyBase,
            todayRemain = dailyBase - todaySpent,
            overspent = spent > record.budget,
            budgetIsCustom = record.budget != defaultBudget,
            days = days
        )
    }

    // ---------------------------------------------------------------- 저장

    fun serialize(): String {
        val sb = StringBuilder()
        sb.append("v1\n")
        sb.append("d\t").append(defaultBudget).append('\n')
        for (record in weeks.values) {
            if (record.entries.isEmpty() && record.budget == defaultBudget) continue
            sb.append("w\t").append(record.monday).append('\t').append(record.budget).append('\n')
            for (e in record.entries) {
                sb.append("e\t").append(record.monday).append('\t')
                    .append(e.id).append('\t').append(e.date).append('\t')
                    .append(e.amount).append('\t').append(e.time).append('\t')
                    .append(escape(e.place)).append('\n')
            }
        }
        return sb.toString()
    }

    companion object {
        const val DEFAULT_BUDGET = 120_000

        fun mondayOfDate(date: LocalDate): LocalDate =
            date.minusDays((date.dayOfWeek.value - 1).toLong())

        private fun escape(s: String): String = s
            .replace("\\", "\\\\")
            .replace("\t", "\\t")
            .replace("\n", "\\n")

        private fun unescape(s: String): String {
            val out = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        't' -> { out.append('\t'); i += 2; continue }
                        'n' -> { out.append('\n'); i += 2; continue }
                        '\\' -> { out.append('\\'); i += 2; continue }
                    }
                }
                out.append(c)
                i++
            }
            return out.toString()
        }

        fun parse(text: String?): BudgetBook {
            val book = BudgetBook()
            if (text.isNullOrBlank()) return book
            val lines = text.split('\n')
            if (lines.firstOrNull()?.trim() != "v1") return book
            for (line in lines.drop(1)) {
                if (line.isBlank()) continue
                val parts = line.split('\t')
                when (parts[0]) {
                    "d" -> parts.getOrNull(1)?.toIntOrNull()?.let { book.defaultBudget = it }
                    "w" -> {
                        val key = parts.getOrNull(1) ?: continue
                        val budget = parts.getOrNull(2)?.toIntOrNull() ?: book.defaultBudget
                        runCatching { book.weekOrCreate(key).budget = budget }
                    }
                    "e" -> {
                        val key = parts.getOrNull(1) ?: continue
                        val id = parts.getOrNull(2) ?: continue
                        val date = runCatching { LocalDate.parse(parts.getOrNull(3) ?: "") }.getOrNull() ?: continue
                        val amount = parts.getOrNull(4)?.toIntOrNull() ?: continue
                        val time = parts.getOrNull(5) ?: ""
                        val place = unescape(parts.getOrNull(6) ?: "")
                        runCatching {
                            book.weekOrCreate(key).entries.add(CardEntry(id, date, place, amount, time))
                        }
                    }
                }
            }
            return book
        }
    }
}
