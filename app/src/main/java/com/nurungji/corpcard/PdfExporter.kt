package com.nurungji.corpcard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate

/**
 * 법카 사용내역 PDF 를 만든다.
 *
 * 배치(쪽 나눔·표 줄·영수증 칸)는 [PdfWeekLayout] 이 계산하고, 여기서는 그 명령(PdfOp)을
 * 안드로이드 Canvas 에 옮겨 그리기만 한다. 그래서 쪽 나눔 규칙은 JVM 테스트로 검증되고,
 * 실제 PDF 는 기기의 한글 글꼴로 또렷하게 그려진다(글자는 벡터로 들어간다).
 *
 * 영수증 사진은 원본 그대로 넣지 않는다 — 긴 변 [ImagePlan.MAX_SIDE]px 로 줄여 넣어
 * 정산표가 주인공인 가벼운 PDF 를 만든다.
 */
class PdfExporter(
    private val context: Context,
    private val receipts: ReceiptStore
) {

    data class Result(
        val file: File,
        val pages: Int,
        val entries: Int,
        val receipts: Int
    )

    private val outDir: File = File(context.cacheDir, "export").apply { mkdirs() }

    /** 영수증 사진의 세로/가로 비율 — 긴 영수증이면 한 쪽에 2줄, 짧으면 3줄. */
    private val sizer = object : ReceiptSizer {
        override fun aspect(file: String): Float {
            val target = receipts.file(file)
            if (!target.exists()) return 2.0f
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(target.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return 2.0f
            return (bounds.outHeight.toFloat() / bounds.outWidth).coerceIn(0.4f, 6f)
        }
    }

    fun outFile(name: String): File = File(outDir, File(name).name)

    /** 그 주의 PDF 를 만든다. 내역이 없으면 null. */
    fun export(book: BudgetBook, key: String, includeReceipts: Boolean, today: LocalDate): Result? {
        val content = PdfWeekContent.of(book, key, includeReceipts, today) ?: return null

        val layout = PdfWeekLayout(AndroidPdfMeasure(), sizer = sizer)
        val document = layout.build(content)
        val target = outFile(PdfText.fileName(content.monday, content.friday))

        // 같은 이름을 다시 쓰므로 지난 PDF 는 지운다
        outDir.listFiles()?.forEach { old -> if (old.isFile && old.extension.lowercase() == "pdf") old.delete() }

        val pdf = PdfDocument()
        try {
            document.pages.forEachIndexed { index, ops ->
                val info = PdfDocument.PageInfo.Builder(
                    document.width.toInt(),
                    document.height.toInt(),
                    index + 1
                ).create()
                val page = pdf.startPage(info)
                try {
                    page.canvas.drawColor(Color.WHITE)
                    for (op in ops) draw(page.canvas, op)
                } finally {
                    pdf.finishPage(page)
                }
            }
            FileOutputStream(target).use { out -> pdf.writeTo(out) }
        } catch (t: Throwable) {
            Log.w(TAG, "PDF 를 만들지 못했습니다", t)
            runCatching { target.delete() }
            throw t
        } finally {
            pdf.close()
        }

        if (!target.exists() || target.length() <= 0L) return null
        return Result(target, document.stats.pageCount, content.count, document.stats.imageCount)
    }

    fun outZip(name: String): File = File(outDir, File(name).name)

    // ------------------------------------------------------------ 그리기

    private fun draw(canvas: Canvas, op: PdfOp) {
        when (op) {
            is PdfOp.TextOp -> canvas.drawText(op.text, op.x, op.y, textPaint(op.size, op.bold, op.color))
            is PdfOp.LineOp -> canvas.drawLine(op.x1, op.y1, op.x2, op.y2, strokePaint(op.color, op.width))
            is PdfOp.RectOp -> {
                val rect = RectF(op.x, op.y, op.x + op.w, op.y + op.h)
                val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = argb(op.fill)
                }
                if (op.radius > 0f) canvas.drawRoundRect(rect, op.radius, op.radius, fill)
                else canvas.drawRect(rect, fill)
                op.stroke?.let { stroke ->
                    val line = strokePaint(stroke, 0.9f)
                    if (op.radius > 0f) canvas.drawRoundRect(rect, op.radius, op.radius, line)
                    else canvas.drawRect(rect, line)
                }
            }
            is PdfOp.ImageOp -> drawPhoto(canvas, op)
        }
    }

    private fun textPaint(size: Float, bold: Boolean, color: Int): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.color = argb(color)
            textSize = size
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textAlign = Paint.Align.LEFT
        }

    private fun strokePaint(color: Int, width: Float): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = argb(color)
            strokeWidth = width
            style = Paint.Style.STROKE
        }

    private fun argb(rgb: Int): Int = 0xFF000000.toInt() or (rgb and 0xFFFFFF)

    private fun drawPhoto(canvas: Canvas, op: PdfOp.ImageOp) {
        val bitmap = runCatching { photoBitmap(op.name) }.getOrNull() ?: return
        try {
            val scale = minOf(op.w / bitmap.width, op.h / bitmap.height)
            val w = bitmap.width * scale
            val h = bitmap.height * scale
            val dst = RectF(
                op.x + (op.w - w) / 2f, op.y + (op.h - h) / 2f,
                op.x + (op.w + w) / 2f, op.y + (op.h + h) / 2f
            )
            canvas.drawBitmap(bitmap, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        } finally {
            bitmap.recycle()
        }
    }

    private fun photoBitmap(name: String): Bitmap? {
        val file = receipts.file(name)
        if (!file.exists() || file.length() <= 0L) return null
        if (file.extension.lowercase() == "pdf") return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val orientation = exifOrientation(file)
        val rotated = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270
        val (targetW, targetH) = ImagePlan.fitOriented(bounds.outWidth, bounds.outHeight, rotated)

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetW * 2 && bounds.outHeight / (sample * 2) >= targetH * 2) {
            sample *= 2
        }
        val raw = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: return null
        val upright = applyExif(file, raw)
        val scaled = if (upright.width == targetW && upright.height == targetH) upright
        else Bitmap.createScaledBitmap(upright, targetW, targetH, true)
        if (scaled !== upright) upright.recycle()

        var jpeg = compress(scaled, ImagePlan.QUALITY)
        if (jpeg.size > ImagePlan.MAX_BYTES) jpeg = compress(scaled, ImagePlan.qualityFor(jpeg.size))
        scaled.recycle()
        return BitmapFactory.decodeByteArray(
            jpeg, 0, jpeg.size,
            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        )
    }

    private fun compress(bitmap: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }

    private fun exifOrientation(file: File): Int = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun applyExif(file: File, bitmap: Bitmap): Bitmap {
        val orientation = exifOrientation(file)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private inner class AndroidPdfMeasure : PdfMeasure {
        private val paints = HashMap<Long, Paint>()

        override fun width(text: String, size: Float, bold: Boolean): Float {
            val key = (size * 100).toLong() * 2 + if (bold) 1 else 0
            val paint = paints.getOrPut(key) {
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = size
                    typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                }
            }
            return paint.measureText(text)
        }
    }

    companion object {
        private const val TAG = "CorpCard"
    }
}
