package com.nurungji.corpcard

import java.time.LocalDate
import java.util.UUID

/** 사용내역에 붙인 영수증 한 장. file 은 앱 저장소(receipts) 안의 파일 이름. */
data class Receipt(
    val file: String,
    /** 파일 선택기에서 보여 준 원래 이름(사진은 비어 있을 수 있다). */
    val name: String = "",
    /** image | pdf */
    val kind: String = KIND_IMAGE
) {
    val isPdf: Boolean get() = kind == KIND_PDF || file.endsWith(".pdf", ignoreCase = true)

    companion object {
        const val KIND_IMAGE = "image"
        const val KIND_PDF = "pdf"
    }
}

/** 법카 결제 한 건. */
data class CardEntry(
    val id: String,
    val date: LocalDate,
    val place: String,
    val amount: Int,
    val time: String = "",
    val receipts: List<Receipt> = emptyList()
)

/** 한 주(월~금)의 예산과 결제 내역. key 는 그 주 월요일 날짜. */
class WeekRecord(val monday: LocalDate) {
    var budget: Int = BudgetBook.DEFAULT_BUDGET
    /** 사용자가 '이번 주 보관'을 눌러 마감한 주. 지난 내역에 그대로 남는다. */
    var closed: Boolean = false
    /** 보관한 날 (yyyy-MM-dd). */
    var savedAt: String = ""
    val entries: MutableList<CardEntry> = mutableListOf()
    val friday: LocalDate get() = monday.plusDays(4)
    val receiptCount: Int get() = entries.sumOf { it.receipts.size }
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
    val closed: Boolean,
    val savedAt: String,
    val receiptCount: Int,
    val entryCount: Int,
    val days: List<DayCell>
)

/** 지난 내역 한 줄. */
data class WeekHistoryItem(
    val key: String,
    val monday: LocalDate,
    val friday: LocalDate,
    val budget: Int,
    val spent: Int,
    val remain: Int,
    val count: Int,
    val receiptCount: Int,
    val closed: Boolean,
    val savedAt: String
)

/**
 * 주간 법카 예산 관리의 핵심 모델.
 *
 * - 주 단위는 월요일 시작, 금요일 끝. 주말 결제도 그 주 합계에는 포함한다.
 * - 주가 바뀌어도 내역은 주별로 그대로 남는다(자동 저장). '보관'은 그 주를 마감해
 *   지난 내역에 확실히 남기는 표시일 뿐, 내역을 지우지 않는다.
 * - 저장은 탭 구분 텍스트(serialize/parse)로 해서 안드로이드 밖(JVM 테스트)에서도 그대로 검증한다.
 *   v1.0.1 의 저장 형식(v1)을 그대로 읽고, 영수증·보관 정보만 뒤에 덧붙인다.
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

    /** 내역이 있는 주. */
    fun weekOfEntry(id: String): WeekRecord? =
        weeks.values.firstOrNull { record -> record.entries.any { it.id == id } }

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
        record.closed = false
        record.savedAt = ""
    }

    fun changeDefaultBudget(amount: Int) {
        defaultBudget = amount.coerceAtLeast(0)
    }

    // ---------------------------------------------------------------- 영수증

    fun addReceipt(entryId: String, receipt: Receipt): CardEntry? {
        val old = findEntry(entryId) ?: return null
        if (old.receipts.any { it.file == receipt.file }) return old
        val record = weekOf(old.date)
        val idx = record.entries.indexOfFirst { it.id == entryId }
        if (idx < 0) return null
        val updated = old.copy(receipts = old.receipts + receipt)
        record.entries[idx] = updated
        return updated
    }

    fun removeReceipt(entryId: String, file: String): Receipt? {
        val old = findEntry(entryId) ?: return null
        val target = old.receipts.firstOrNull { it.file == file } ?: return null
        val record = weekOf(old.date)
        val idx = record.entries.indexOfFirst { it.id == entryId }
        if (idx < 0) return null
        record.entries[idx] = old.copy(receipts = old.receipts.filterNot { it.file == file })
        return target
    }

    fun receiptsOf(entryId: String): List<Receipt> = findEntry(entryId)?.receipts ?: emptyList()

    fun receiptsOfWeek(key: String): List<Receipt> = weekOrNull(key)?.entries?.flatMap { it.receipts } ?: emptyList()

    // ---------------------------------------------------------------- 보관

    /**
     * 그 주를 마감해 지난 내역에 남긴다.
     * 보관은 '표시'일 뿐이라 내역을 지우지 않는다 — 다시 열어 고쳐도 된다.
     */
    fun closeWeek(key: String, today: LocalDate = LocalDate.now()) {
        val record = weekOrCreate(key)
        record.closed = true
        record.savedAt = today.toString()
    }

    fun reopenWeek(key: String) {
        val record = weekOrNull(key) ?: return
        record.closed = false
        record.savedAt = ""
    }

    /**
     * 이번 주를 보관하고 다음 주로 넘어간다.
     * 다음 주는 기본 예산으로 새로 시작한다(이미 내역이 있으면 그대로 둔다).
     */
    fun startNewWeek(fromKey: String, today: LocalDate = LocalDate.now()): String {
        closeWeek(fromKey, today)
        val next = LocalDate.parse(fromKey).plusWeeks(1).toString()
        weekOrCreate(next)
        return next
    }

    /** 이번 주 이전(월요일 기준)의 주들. 이번 주라도 '보관'했으면 지난 내역에 들어간다. */
    fun history(today: LocalDate): List<WeekHistoryItem> {
        val thisMonday = mondayOf(today)
        return weeks.values
            .filter { it.monday.isBefore(thisMonday) || (it.closed && it.monday == thisMonday) }
            .filter { it.entries.isNotEmpty() || it.closed }
            .sortedByDescending { it.monday }
            .map { record ->
                val spent = record.entries.sumOf { it.amount }
                WeekHistoryItem(
                    key = record.monday.toString(),
                    monday = record.monday,
                    friday = record.friday,
                    budget = record.budget,
                    spent = spent,
                    remain = record.budget - spent,
                    count = record.entries.size,
                    receiptCount = record.receiptCount,
                    closed = record.closed,
                    savedAt = record.savedAt
                )
            }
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
            closed = record.closed,
            savedAt = record.savedAt,
            receiptCount = record.receiptCount,
            entryCount = record.entries.size,
            days = days
        )
    }

    // ---------------------------------------------------------------- 저장

    fun serialize(): String {
        val sb = StringBuilder()
        sb.append("v1\n")
        sb.append("d\t").append(defaultBudget).append('\n')
        for (record in weeks.values) {
            if (record.entries.isEmpty() && record.budget == defaultBudget && !record.closed) continue
            sb.append("w\t").append(record.monday).append('\t').append(record.budget)
                .append('\t').append(if (record.closed) "1" else "0")
                .append('\t').append(escape(record.savedAt)).append('\n')
            for (e in record.entries) {
                sb.append("e\t").append(record.monday).append('\t')
                    .append(e.id).append('\t').append(e.date).append('\t')
                    .append(e.amount).append('\t').append(e.time).append('\t')
                    .append(escape(e.place)).append('\t')
                    .append(encodeReceipts(e.receipts)).append('\n')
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

        // 영수증 한 줄 표기: file~name~kind 를 ; 로 잇는다. 값 안의 구분자는 % 인코딩.
        private fun encPart(s: String): String = s
            .replace("%", "%25")
            .replace(";", "%3B")
            .replace("~", "%7E")

        private fun decPart(s: String): String = s
            .replace("%7E", "~")
            .replace("%3B", ";")
            .replace("%25", "%")

        private fun encodeReceipts(list: List<Receipt>): String =
            list.joinToString(";") { r -> "${encPart(r.file)}~${encPart(r.name)}~${encPart(r.kind)}" }

        private fun decodeReceipts(text: String): List<Receipt> {
            if (text.isBlank()) return emptyList()
            return text.split(';').mapNotNull { part ->
                val bits = part.split('~')
                val file = decPart(bits.getOrNull(0) ?: "").trim()
                if (file.isEmpty() || file.contains('/') || file.contains('\\')) return@mapNotNull null
                val name = decPart(bits.getOrNull(1) ?: "")
                val kind = decPart(bits.getOrNull(2) ?: "").ifBlank {
                    if (file.endsWith(".pdf", ignoreCase = true)) Receipt.KIND_PDF else Receipt.KIND_IMAGE
                }
                Receipt(file, name, kind)
            }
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
                        runCatching {
                            val record = book.weekOrCreate(key)
                            record.budget = budget
                            record.closed = parts.getOrNull(3) == "1"
                            record.savedAt = unescape(parts.getOrNull(4) ?: "")
                        }
                    }
                    "e" -> {
                        val key = parts.getOrNull(1) ?: continue
                        val id = parts.getOrNull(2) ?: continue
                        val date = runCatching { LocalDate.parse(parts.getOrNull(3) ?: "") }.getOrNull() ?: continue
                        val amount = parts.getOrNull(4)?.toIntOrNull() ?: continue
                        val time = parts.getOrNull(5) ?: ""
                        val place = unescape(parts.getOrNull(6) ?: "")
                        val receipts = decodeReceipts(parts.getOrNull(7) ?: "")
                        runCatching {
                            book.weekOrCreate(key).entries.add(CardEntry(id, date, place, amount, time, receipts))
                        }
                    }
                }
            }
            return book
        }
    }
}
