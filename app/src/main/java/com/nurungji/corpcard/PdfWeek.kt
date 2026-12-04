package com.nurungji.corpcard

import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * 법카 사용내역 PDF 의 배치 계산.
 *
 * 이 파일은 안드로이드 클래스를 하나도 쓰지 않는다. 그래서 JVM 단위 테스트에서
 * 쪽 나눔·표 줄 높이·여백·영수증 칸 배치를 실제 앱과 똑같이 검사할 수 있고,
 * 미리보기 도구(tools/pdf_preview.py)가 같은 그리기 명령을 종이에 옮겨 그려 볼 수 있다.
 * 안드로이드 쪽(PdfExporter)은 여기서 나온 명령(PdfOp)을 Canvas 에 그대로 옮겨 그린다.
 *
 * A4 세로(595 x 842 pt). 좌표·글자 크기 단위는 모두 pt.
 */

enum class PdfAlign { LEFT, CENTER, RIGHT }

sealed class PdfOp {
    data class TextOp(
        val x: Float,
        val y: Float,
        val text: String,
        val size: Float,
        val bold: Boolean = false,
        val color: Int = PdfColors.INK
    ) : PdfOp()

    data class LineOp(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val color: Int,
        val width: Float = 0.7f
    ) : PdfOp()

    data class RectOp(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val fill: Int,
        val stroke: Int? = null,
        val radius: Float = 0f
    ) : PdfOp()

    /** name 은 앱 저장소(filesDir/receipts) 안의 사진 파일 이름. */
    data class ImageOp(val name: String, val x: Float, val y: Float, val w: Float, val h: Float) : PdfOp()
}

object PdfColors {
    const val INK = 0x1F2A3A
    const val MUTED = 0x6B7A90
    const val LINE = 0xD8E1EE
    const val BAND = 0xE8EFF9
    const val SOFT = 0xF5F8FD
    const val ACCENT = 0x0B3C82
    const val RED = 0xC4322A
    const val WHITE = 0xFFFFFF
}

/**
 * 영수증 사진의 세로/가로 비율(높이÷너비).
 * 앱에서는 사진 크기(BitmapFactory)로 재고, 테스트에서는 기본값을 쓴다.
 * 긴 영수증이면 한 쪽에 2줄, 짧은 영수증이면 3줄로 배치하는 데 쓴다.
 */
interface ReceiptSizer {
    fun aspect(file: String): Float
}

/** 사진 크기를 모를 때 쓰는 기본 비율 — 보통 영수증(세로로 긴 사진). */
class DefaultReceiptSizer(private val ratio: Float = 2.0f) : ReceiptSizer {
    override fun aspect(file: String): Float = ratio
}

/** 글자 폭을 재는 방법. 앱에서는 Paint, 테스트에서는 근사 계산을 쓴다. */
interface PdfMeasure {
    fun width(text: String, size: Float, bold: Boolean): Float
}

/** 글꼴 파일 없이 쓰는 근사 폭 계산 — 한글은 정사각(1em), 그 밖의 글자는 절반 폭으로 본다. */
class ApproxPdfMeasure : PdfMeasure {
    override fun width(text: String, size: Float, bold: Boolean): Float {
        var w = 0f
        for (ch in text) {
            w += when {
                ch.code >= 0x2E80 -> size
                ch == ' ' -> size * 0.28f
                ch in "il.,:'|![]()" -> size * 0.28f
                ch in "mwMW@" -> size * 0.85f
                ch.isDigit() -> size * 0.55f
                ch in 'A'..'Z' -> size * 0.66f
                else -> size * 0.55f
            }
        }
        return if (bold) w * 1.03f else w
    }
}

/** PDF 표의 한 줄. */
data class PdfRow(
    val time: String,
    val place: String,
    val amount: Int,
    val receipts: List<Receipt>
)

data class PdfDay(
    val date: LocalDate,
    val rows: List<PdfRow>
) {
    val spent: Int get() = rows.sumOf { it.amount }
    val receiptCount: Int get() = rows.sumOf { it.receipts.size }
}

/** PDF 로 내보낼 그 주. */
data class PdfWeekContent(
    val monday: LocalDate,
    val friday: LocalDate,
    val budget: Int,
    val spent: Int,
    val remain: Int,
    val percent: Int,
    val count: Int,
    val receiptCount: Int,
    val days: List<PdfDay>,
    val includeReceipts: Boolean,
    val exportedOn: LocalDate,
    val closed: Boolean,
    val savedAt: String
) {
    companion object {
        fun of(book: BudgetBook, key: String, includeReceipts: Boolean, today: LocalDate): PdfWeekContent? {
            val record = book.weekOrNull(key) ?: return null
            val summary = book.summary(key, today)
            if (record.entries.isEmpty()) return null
            val days = (0..4).mapNotNull { i ->
                val date = record.monday.plusDays(i.toLong())
                val rows = record.entries
                    .filter { e ->
                        val idx = e.date.dayOfWeek.value - 1
                        if (idx >= 5) i == 4 else idx == i
                    }
                    .sortedWith(compareBy({ it.date }, { if (it.time.isBlank()) "99:99" else it.time }, { it.place }))
                    .map { PdfRow(it.time, it.place, it.amount, it.receipts) }
                if (rows.isEmpty()) null else PdfDay(date, rows)
            }
            return PdfWeekContent(
                monday = record.monday,
                friday = record.friday,
                budget = record.budget,
                spent = summary.spent,
                remain = summary.remain,
                percent = summary.percent,
                count = record.entries.size,
                receiptCount = record.receiptCount,
                days = days,
                includeReceipts = includeReceipts,
                exportedOn = today,
                closed = record.closed,
                savedAt = record.savedAt
            )
        }
    }

    val allReceipts: List<Triple<LocalDate, PdfRow, Receipt>>
        get() = days.flatMap { d -> d.rows.flatMap { r -> r.receipts.map { Triple(d.date, r, it) } } }

    val imageReceipts: List<Triple<LocalDate, PdfRow, Receipt>>
        get() = allReceipts.filterNot { it.third.isPdf }

    val pdfReceipts: List<Triple<LocalDate, PdfRow, Receipt>>
        get() = allReceipts.filter { it.third.isPdf }
}

data class PdfDocument(
    val pages: List<List<PdfOp>>,
    val width: Float,
    val height: Float,
    val stats: PdfStats
)

data class PdfStats(
    val pageCount: Int,
    val entryCount: Int,
    val receiptCount: Int,
    val imageCount: Int
)

/** PDF 안에서 쓰는 글자 표현 — 화면(JS)과 같은 규칙으로 맞춘다. */
object PdfText {
    fun money(amount: Int): String = group(amount) + "원"

    fun group(amount: Int): String {
        val negative = amount < 0
        val digits = Math.abs(amount.toLong()).toString()
        val sb = StringBuilder()
        for ((i, ch) in digits.withIndex()) {
            if (i > 0 && (digits.length - i) % 3 == 0) sb.append(',')
            sb.append(ch)
        }
        return (if (negative) "-" else "") + sb
    }

    fun md(date: LocalDate): String = "${date.monthValue}.${date.dayOfMonth.toString().padStart(2, '0')}"

    fun ymd(date: LocalDate): String =
        "${date.year}.${date.monthValue.toString().padStart(2, '0')}.${date.dayOfMonth.toString().padStart(2, '0')}"

    fun mdWeek(date: LocalDate): String = "${md(date)} (${CardSmsParser.weekdayKo(date)})"

    fun koreanDate(date: LocalDate): String =
        "${date.year}년 ${date.monthValue}월 ${date.dayOfMonth}일 (${CardSmsParser.weekdayKo(date)})"

    fun period(monday: LocalDate, friday: LocalDate): String =
        "${ymd(monday)} (${CardSmsParser.weekdayKo(monday)}) ~ " +
            "${md(friday)} (${CardSmsParser.weekdayKo(friday)})"

    fun fileName(monday: LocalDate, friday: LocalDate): String =
        "법카사용내역_${compact(monday)}-${compact(friday)}.pdf"

    private fun compact(date: LocalDate): String =
        "%04d%02d%02d".format(date.year, date.monthValue, date.dayOfMonth)
}

/** PDF 에 넣는 영수증 사진 크기 — 원본을 그대로 넣지 않고 줄여 넣는다. */
object ImagePlan {
    const val MAX_SIDE = 520
    const val QUALITY = 74
    const val LIGHT_QUALITY = 62
    const val MAX_BYTES = 180_000

    fun fitOriented(srcWidth: Int, srcHeight: Int, rotated: Boolean, maxSide: Int = MAX_SIDE): Pair<Int, Int> {
        val (w, h) = fit(srcWidth, srcHeight, maxSide)
        return if (rotated) h to w else w to h
    }

    fun fit(srcWidth: Int, srcHeight: Int, maxSide: Int = MAX_SIDE): Pair<Int, Int> {
        if (srcWidth <= 0 || srcHeight <= 0) return 1 to 1
        val longest = maxOf(srcWidth, srcHeight)
        if (longest <= maxSide) return srcWidth to srcHeight
        val ratio = maxSide.toFloat() / longest
        return (srcWidth * ratio).roundToInt().coerceAtLeast(1) to
            (srcHeight * ratio).roundToInt().coerceAtLeast(1)
    }

    fun qualityFor(firstPassBytes: Int): Int = if (firstPassBytes > MAX_BYTES) LIGHT_QUALITY else QUALITY
}

/** PDF 배치 — 쪽마다 그리기 명령 목록을 만든다. */
class PdfWeekLayout(
    private val measure: PdfMeasure = ApproxPdfMeasure(),
    val pageWidth: Float = 595f,
    val pageHeight: Float = 842f,
    private val marginX: Float = 36f,
    private val marginTop: Float = 40f,
    private val marginBottom: Float = 46f,
    private val sizer: ReceiptSizer = DefaultReceiptSizer()
) {
    // 영수증 페이지: 가로 3장 고정, 세로 길이에 따라 2줄(6장)·3줄(9장)
    private val gridGapX = 8f
    private val gridGapY = 8f
    private val gridCaption = 22f
    private val gridCellMaxH = 350f
    private val cw: Float get() = pageWidth - marginX * 2

    private val colDate = marginX + 6f
    private val colDateW = 84f
    private val colPlace = colDate + colDateW
    private val colPlaceW = 316f
    private val colShot = colPlace + colPlaceW + 4f
    private val colShotW = 42f
    private val colAmount = marginX + cw - 6f

    private val rowPadV = 4.4f
    private val rowText = 9.4f
    private val lineH = 11.6f
    private val bandH = 19f
    private val headerRowH = 20f

    fun build(content: PdfWeekContent): PdfDocument {
        val b = Builder()
        drawTitle(b, content)
        drawSummary(b, content)
        drawTable(b, content)
        if (content.includeReceipts) drawReceipts(b, content)
        drawFooters(b.pages, content)
        return PdfDocument(
            pages = b.pages,
            width = pageWidth,
            height = pageHeight,
            stats = PdfStats(
                pageCount = b.pages.size,
                entryCount = content.count,
                receiptCount = content.receiptCount,
                imageCount = if (content.includeReceipts) content.imageReceipts.size else 0
            )
        )
    }

    // ------------------------------------------------------------ 머리말·요약

    private fun drawTitle(b: Builder, content: PdfWeekContent) {
        val top = b.y
        b.text(marginX, top, "법카 사용내역", 21f, bold = true)
        b.text(marginX, top + 27f, PdfText.period(content.monday, content.friday), 10.2f, color = PdfColors.MUTED)
        val right = if (content.closed) "보관한 주" else "이번 주"
        b.text(marginX, top + 1f, right, 10f, bold = true, color = PdfColors.ACCENT, align = PdfAlign.RIGHT, width = cw)
        val savedText = if (content.closed && content.savedAt.isNotBlank()) "보관 ${content.savedAt}" else ""
        b.text(marginX, top + 16f, savedText, 8.8f, color = PdfColors.MUTED, align = PdfAlign.RIGHT, width = cw)
        val exported = "내보낸 날 ${PdfText.koreanDate(content.exportedOn)}"
        b.text(marginX, top + 30f, exported, 8.8f, color = PdfColors.MUTED, align = PdfAlign.RIGHT, width = cw)
        b.line(marginX, top + 46f, marginX + cw, top + 46f, PdfColors.LINE, 1f)
        b.y = top + 46f
    }

    private fun drawSummary(b: Builder, content: PdfWeekContent) {
        val top = b.y + 12f
        val h = 76f
        b.op(PdfOp.RectOp(marginX, top, cw, h, PdfColors.SOFT, PdfColors.LINE, 10f))

        b.text(marginX + 14f, top + 9f, "남은 잔액", 9.5f, bold = true, color = PdfColors.MUTED)
        b.text(
            marginX + 14f, top + 23f, PdfText.money(content.remain), 24f, bold = true,
            color = if (content.remain < 0) PdfColors.RED else PdfColors.INK
        )
        b.text(
            marginX + 14f, top + 54f,
            "사용률 ${content.percent}% · ${content.count}건", 9f, color = PdfColors.MUTED
        )

        val cellW = 92f
        val startX = marginX + cw - 14f - cellW * 3
        val cells = listOf(
            Triple("총 예산", PdfText.money(content.budget), PdfColors.INK),
            Triple("사용 금액", PdfText.money(content.spent), PdfColors.INK),
            Triple("영수증", "${content.receiptCount}장", PdfColors.ACCENT)
        )
        cells.forEachIndexed { i, (label, value, color) ->
            val x = startX + cellW * i
            b.text(x, top + 12f, label, 9f, bold = true, color = PdfColors.MUTED)
            b.text(x, top + 29f, value, 11.5f, bold = true, color = color)
            if (i > 0) b.line(x - 10f, top + 12f, x - 10f, top + h - 14f, PdfColors.LINE, 0.7f)
        }
        b.y = top + h
    }

    // ------------------------------------------------------------ 표

    private fun drawTable(b: Builder, content: PdfWeekContent) {
        b.y += 18f
        b.ensure(headerRowH + bandH + rowMinHeight() * 2)
        tableHeader(b)
        content.days.forEach { day ->
            if (b.space() < bandH + rowMinHeight() * 2 + 8f) {
                b.newPage()
                tableHeader(b, continued = true)
            }
            dayBand(b, day)
            day.rows.forEach { row ->
                val h = rowHeight(row)
                if (b.space() < h) {
                    b.newPage()
                    tableHeader(b, continued = true)
                }
                entryRow(b, row)
            }
            // 한 건뿐인 날은 날짜 띠에 이미 합계가 있어 소계 줄을 넣지 않는다
            if (day.rows.size > 1) daySubtotal(b, day)
        }
        grandTotal(b, content)
    }

    private fun tableHeader(b: Builder, continued: Boolean = false) {
        val top = b.y
        b.op(PdfOp.RectOp(marginX, top, cw, headerRowH, PdfColors.BAND))
        b.text(colDate, top + 5f, "날짜 · 시간", 8.6f, bold = true, color = PdfColors.ACCENT)
        b.text(colPlace, top + 5f, if (continued) "사용처 (이어서)" else "사용처", 8.6f, bold = true, color = PdfColors.ACCENT)
        b.text(colShot, top + 5f, "영수증", 8.6f, bold = true, color = PdfColors.ACCENT)
        b.text(colAmount, top + 5f, "금액", 8.6f, bold = true, color = PdfColors.ACCENT, align = PdfAlign.RIGHT, width = 0f)
        b.line(marginX, top + headerRowH, marginX + cw, top + headerRowH, PdfColors.LINE, 0.8f)
        b.y = top + headerRowH
    }

    private fun dayBand(b: Builder, day: PdfDay) {
        val top = b.y
        b.op(PdfOp.RectOp(marginX, top, cw, bandH, PdfColors.SOFT))
        val label = "${PdfText.mdWeek(day.date)}"
        b.text(colDate, top + 4f, label, 9.6f, bold = true)
        b.text(
            colDate + 92f, top + 4.8f,
            "${day.rows.size}건 · 영수증 ${day.receiptCount}장",
            8.2f, color = PdfColors.MUTED
        )
        b.text(colAmount, top + 4f, PdfText.money(day.spent), 9.4f, bold = true, color = PdfColors.ACCENT, align = PdfAlign.RIGHT, width = 0f)
        b.y = top + bandH
    }

    private fun rowHeight(row: PdfRow): Float {
        val lines = wrap(row.place.ifBlank { "사용처 없음" }, colPlaceW, rowText, false).size.coerceAtLeast(1)
        return (lines * lineH + rowPadV * 2).coerceAtLeast(rowMinHeight())
    }

    private fun rowMinHeight(): Float = lineH + rowPadV * 2

    private fun entryRow(b: Builder, row: PdfRow) {
        val top = b.y
        val h = rowHeight(row)
        val dateText = if (row.time.isBlank()) "—" else row.time
        b.text(colDate, top + rowPadV, dateText, 8.8f, color = PdfColors.MUTED)
        var y = top + rowPadV
        for (line in wrap(row.place.ifBlank { "사용처 없음" }, colPlaceW, rowText, false)) {
            b.text(colPlace, y, line, rowText, color = if (row.place.isBlank()) PdfColors.MUTED else PdfColors.INK)
            y += lineH
        }
        val shots = row.receipts.size
        b.text(
            colShot, top + rowPadV,
            if (shots == 0) "없음" else "${shots}장",
            8.8f, bold = shots > 0, color = if (shots == 0) PdfColors.MUTED else PdfColors.ACCENT
        )
        b.text(colAmount, top + rowPadV, PdfText.money(row.amount), 9.6f, bold = true, align = PdfAlign.RIGHT, width = 0f)
        b.line(marginX, top + h, marginX + cw, top + h, PdfColors.LINE, 0.4f)
        b.y = top + h
    }

    private fun daySubtotal(b: Builder, day: PdfDay) {
        val h = 16f
        if (b.space() < h + 30f) b.newPage()
        val y = b.y
        b.text(colDate + 92f, y + 3f, "${PdfText.mdWeek(day.date)} 소계", 8.4f, color = PdfColors.MUTED)
        b.text(colAmount, y + 2.6f, PdfText.money(day.spent), 9f, bold = true, color = PdfColors.MUTED, align = PdfAlign.RIGHT, width = 0f)
        b.y = y + h
    }

    private fun grandTotal(b: Builder, content: PdfWeekContent) {
        b.ensure(70f)
        b.y += 10f
        val top = b.y
        val h = 50f
        b.op(PdfOp.RectOp(marginX, top, cw, h, PdfColors.BAND, null, 8f))
        b.text(marginX + 12f, top + 9f, "주간 합계 (${content.count}건)", 10f, bold = true)
        b.text(
            marginX + 12f, top + 27f,
            "총 예산 ${PdfText.money(content.budget)} · 사용 ${PdfText.money(content.spent)} · " +
                (if (content.remain < 0) "초과 ${PdfText.money(-content.remain)}" else "잔액 ${PdfText.money(content.remain)}"),
            8.8f, color = PdfColors.MUTED
        )
        b.text(colAmount - 12f, top + 15f, PdfText.money(content.spent), 15f, bold = true, color = PdfColors.ACCENT, align = PdfAlign.RIGHT, width = 0f)
        b.y = top + h
    }

    // ------------------------------------------------------------ 영수증

    private fun drawReceipts(b: Builder, content: PdfWeekContent) {
        val shots = content.imageReceipts
        val pdfs = content.pdfReceipts
        if (shots.isEmpty() && pdfs.isEmpty()) return

        // 영수증은 표와 섞지 않고 새 쪽에서 시작한다 — 경리에게 넘길 때 보기 좋고,
        // 가로 3장 격자에 쪽 전체를 쓸 수 있다.
        var first = true
        var index = 0
        while (index < shots.size) {
            b.newPage()
            receiptPageHeader(b, content, shots.size, first)
            first = false

            val top = b.y
            val cellW = (cw - gridGapX * 2) / 3f
            val availH = (pageHeight - marginBottom) - top
            val next = shots.subList(index, minOf(shots.size, index + 9))

            // 3줄로 넣었을 때 칸 높이에 다 들어가는(짧은) 영수증이면 3줄, 아니면 2줄
            val capFor3 = (availH - 3 * gridCaption - 2 * gridGapY) / 3f
            val allShort = next.all { cellW * sizer.aspect(it.third.file) <= capFor3 }
            val rows = if (allShort) 3 else 2
            val rowCount = minOf(shots.size - index, rows * 3)
            val cellH = ((availH - rows * gridCaption - (rows - 1) * gridGapY) / rows)
                .coerceAtMost(gridCellMaxH)

            var y = top
            shots.subList(index, index + rowCount).chunked(3).forEach { rowShots ->
                val rowH = rowShots.maxOf { shot ->
                    (cellW * sizer.aspect(shot.third.file)).coerceAtMost(cellH)
                }.coerceAtLeast(60f)

                rowShots.forEachIndexed { i, shot ->
                    val (date, row, receipt) = shot
                    val x = marginX + (cellW + gridGapX) * i
                    b.op(PdfOp.RectOp(x, y, cellW, rowH, 0xF3F6FB, PdfColors.LINE, 4f))
                    b.op(PdfOp.ImageOp(receipt.file, x + 2f, y + 2f, cellW - 4f, rowH - 4f))
                    val place = ellipsize(row.place.ifBlank { "사용처 없음" }, cellW - 4f, 7.8f, true)
                    b.text(x + 1f, y + rowH + 1.5f, place, 7.8f, bold = true)
                    b.text(
                        x + 1f, y + rowH + 10.5f,
                        "${PdfText.mdWeek(date)} · ${PdfText.money(row.amount)}",
                        7.4f, color = PdfColors.MUTED
                    )
                }
                y += rowH + gridCaption + gridGapY
            }
            b.y = y
            index += rowCount
        }

        if (pdfs.isNotEmpty()) {
            b.ensure(30f + pdfs.size * 12.5f)
            b.y += 6f
            b.text(marginX, b.y, "PDF 영수증 ${pdfs.size}개", 9.2f, bold = true, color = PdfColors.ACCENT)
            b.y += 14f
            for ((date, row, receipt) in pdfs) {
                val line = "${PdfText.mdWeek(date)} · ${row.place.ifBlank { "사용처 없음" }} · " +
                    "${PdfText.money(row.amount)} · ${receipt.name.ifBlank { receipt.file }}"
                b.text(marginX + 6f, b.y, ellipsize(line, cw - 12f, 8.2f, false), 8.2f, color = PdfColors.MUTED)
                b.y += 12.5f
            }
        }
    }

    private fun receiptPageHeader(b: Builder, content: PdfWeekContent, total: Int, first: Boolean) {
        val top = b.y
        b.text(marginX, top, "첨부 영수증", 14f, bold = true)
        b.text(
            marginX + 84f, top + 3f,
            "${total}장 · ${PdfText.period(content.monday, content.friday)}",
            8.6f, color = PdfColors.MUTED
        )
        if (!first) {
            b.text(marginX, top + 1f, "이어서", 8.6f, color = PdfColors.MUTED, align = PdfAlign.RIGHT, width = cw)
        }
        b.line(marginX, top + 20f, marginX + cw, top + 20f, PdfColors.LINE, 0.7f)
        b.y = top + 28f
    }

    // ------------------------------------------------------------ 꼬리말

    private fun drawFooters(pages: List<MutableList<PdfOp>>, content: PdfWeekContent) {
        pages.forEachIndexed { i, ops ->
            val y = pageHeight - 30f
            ops.add(PdfOp.LineOp(marginX, y - 10f, marginX + cw, y - 10f, PdfColors.LINE, 0.7f))
            val left = "법카잔여계산기 · ${PdfText.period(content.monday, content.friday)}"
            ops.add(PdfOp.TextOp(marginX, y, ellipsize(left, cw * 0.72f, 8f, false), 8f, false, PdfColors.MUTED))
            val total = "${i + 1} / ${pages.size}쪽"
            val w = measure.width(total, 8f, false)
            ops.add(PdfOp.TextOp(marginX + cw - w, y, total, 8f, false, PdfColors.MUTED))
        }
    }

    // ------------------------------------------------------------ 도우미

    private fun wrap(text: String, maxWidth: Float, size: Float, bold: Boolean): List<String> {
        if (text.isBlank()) return listOf("")
        val out = mutableListOf<String>()
        var line = ""
        for (word in text.trim().split(' ')) {
            var rest = word
            while (rest.isNotEmpty()) {
                val candidate = if (line.isEmpty()) rest else "$line $rest"
                if (measure.width(candidate, size, bold) <= maxWidth) {
                    line = candidate
                    rest = ""
                    continue
                }
                if (line.isNotEmpty()) {
                    out.add(line)
                    line = ""
                    continue
                }
                val buffer = StringBuilder()
                var i = 0
                while (i < rest.length) {
                    val next = buffer.toString() + rest[i]
                    if (buffer.isNotEmpty() && measure.width(next, size, bold) > maxWidth) break
                    buffer.append(rest[i])
                    i++
                }
                out.add(buffer.toString())
                rest = rest.substring(i)
            }
        }
        if (line.isNotEmpty()) out.add(line)
        return if (out.isEmpty()) listOf("") else out
    }

    private fun ellipsize(text: String, maxWidth: Float, size: Float, bold: Boolean): String {
        if (measure.width(text, size, bold) <= maxWidth) return text
        var cut = text
        while (cut.isNotEmpty() && measure.width("$cut…", size, bold) > maxWidth) {
            cut = cut.substring(0, cut.length - 1)
        }
        return if (cut.isEmpty()) "…" else "$cut…"
    }

    private inner class Builder {
        val pages = mutableListOf<MutableList<PdfOp>>()
        private var ops = mutableListOf<PdfOp>()
        var y = marginTop

        init {
            pages.add(ops)
        }

        fun space(): Float = (pageHeight - marginBottom) - y

        fun ensure(h: Float) {
            if (space() < h) newPage()
        }

        fun newPage() {
            if (ops.isEmpty() && pages.size == 1) {
                y = marginTop
                return
            }
            ops = mutableListOf()
            pages.add(ops)
            y = marginTop
        }

        fun op(op: PdfOp) {
            ops.add(op)
        }

        fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float) {
            ops.add(PdfOp.LineOp(x1, y1, x2, y2, color, width))
        }

        fun text(
            x: Float,
            top: Float,
            text: String,
            size: Float,
            bold: Boolean = false,
            color: Int = PdfColors.INK,
            align: PdfAlign = PdfAlign.LEFT,
            width: Float = 0f
        ) {
            if (text.isEmpty()) return
            val w = if (align == PdfAlign.LEFT) 0f else measure.width(text, size, bold)
            val tx = when (align) {
                PdfAlign.LEFT -> x
                PdfAlign.CENTER -> x + width / 2f - w / 2f
                PdfAlign.RIGHT -> x + width - w
            }
            ops.add(PdfOp.TextOp(tx, top + size * 0.82f, text, size, bold, color))
        }
    }
}
