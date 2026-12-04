package com.nurungji.corpcard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.util.UUID

/**
 * 영수증 사진과 파일(PDF 등)을 앱 저장소에 보관한다.
 *
 * **원본 그대로** 보관한다 — 리사이징·재압축을 하지 않는다. 영수증 글씨가 뭉개지면
 * 경리 확인에 쓸 수 없기 때문이다. 그래서 ZIP 으로 내보낼 때도 들어온 파일 그대로 담긴다.
 * 목록에 보여 줄 작은 썸네일만 따로 만든다(원본은 건드리지 않는다).
 */
class ReceiptStore(private val context: Context) {

    private val dir = File(context.filesDir, "receipts").apply { mkdirs() }
    private val thumbs = File(dir, "thumbs").apply { mkdirs() }
    private val camera = File(context.cacheDir, "camera").apply { mkdirs() }

    val receiptsDir: File get() = dir
    val cameraDir: File get() = camera

    fun fileUrl(name: String): String = "file://" + File(dir, File(name).name).absolutePath

    fun thumbUrl(name: String): String {
        val small = File(thumbs, File(name).name)
        return "file://" + (if (small.exists()) small else File(dir, File(name).name)).absolutePath
    }

    fun exists(name: String): Boolean = File(dir, File(name).name).let { it.exists() && it.length() > 0 }

    fun file(name: String): File = File(dir, File(name).name)

    fun thumbFile(name: String): File {
        val small = File(thumbs, File(name).name)
        return if (small.exists()) small else file(name)
    }

    fun delete(name: String) {
        runCatching { File(dir, File(name).name).delete() }
        runCatching { File(thumbs, File(name).name).delete() }
    }

    /** 카메라가 찍어 둔 파일을 원본 그대로 보관소로 옮긴다. */
    fun importCapture(temp: File): Receipt? {
        if (!temp.exists() || temp.length() <= 0L) {
            temp.delete()
            return null
        }
        val name = newName("jpg")
        val target = File(dir, name)
        return try {
            temp.copyTo(target, overwrite = true)
            if (target.length() <= 0L) {
                target.delete()
                null
            } else {
                runCatching { makeThumbnail(target, File(thumbs, name)) }
                Receipt(name, "", Receipt.KIND_IMAGE)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "찍은 사진을 보관하지 못했습니다", t)
            target.delete()
            null
        } finally {
            runCatching { temp.delete() }
        }
    }

    /** 갤러리·파일 앱에서 고른 사진을 원본 그대로 보관한다. */
    fun importImage(uri: Uri): Receipt? {
        val display = displayName(uri)
        val name = newName(extensionFor(uri, image = true))
        val target = File(dir, name)
        return try {
            copyIn(uri, target)
            runCatching { makeThumbnail(target, File(thumbs, name)) }
            Receipt(name, if (display.isBlank()) "" else display, Receipt.KIND_IMAGE)
        } catch (t: Throwable) {
            Log.w(TAG, "사진을 보관하지 못했습니다", t)
            target.delete()
            null
        }
    }

    /** PDF 등 문서 파일을 원본 그대로 보관한다. */
    fun importDocument(uri: Uri): Receipt? {
        val display = displayName(uri)
        val ext = extensionFor(uri, image = false)
        val name = newName(ext)
        val target = File(dir, name)
        return try {
            copyIn(uri, target)
            Receipt(name, display.ifBlank { "영수증.$ext" }, if (ext == "pdf") Receipt.KIND_PDF else Receipt.KIND_IMAGE)
        } catch (t: Throwable) {
            Log.w(TAG, "문서를 보관하지 못했습니다", t)
            target.delete()
            null
        }
    }

    private fun copyIn(uri: Uri, target: File) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("파일을 읽을 수 없습니다")
        input.use { src -> target.outputStream().use { out -> src.copyTo(out) } }
        if (target.length() <= 0L) throw IllegalStateException("빈 파일입니다")
    }

    // ---------------------------------------------------------------- 썸네일

    /** 목록용 긴 변 320px 썸네일(원본은 그대로 둔다). 실패하면 원본을 축소해 보여 준다. */
    private fun makeThumbnail(src: File, out: File) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 320 && bounds.outHeight / (sample * 2) >= 320) sample *= 2
        val raw = BitmapFactory.decodeFile(
            src.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return
        try {
            val upright = applyExif(src, raw)
            val longest = maxOf(upright.width, upright.height)
            val scaled = if (longest <= 320) upright else {
                val ratio = 320f / longest
                Bitmap.createScaledBitmap(
                    upright,
                    (upright.width * ratio).toInt().coerceAtLeast(1),
                    (upright.height * ratio).toInt().coerceAtLeast(1),
                    true
                )
            }
            out.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 84, it) }
            if (scaled !== upright) scaled.recycle()
            if (upright !== raw) upright.recycle()
        } finally {
            raw.recycle()
        }
    }

    private fun applyExif(src: File, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(src.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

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

    // ---------------------------------------------------------------- 도우미

    fun newCameraFile(): File = File(camera, "capture-" + System.currentTimeMillis() + ".jpg")

    private fun newName(ext: String): String =
        UUID.randomUUID().toString().replace("-", "").take(12) + "." + ext

    fun displayName(uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        if (!queried.isNullOrBlank()) return queried
        return uri.lastPathSegment?.substringAfterLast('/') ?: ""
    }

    fun isImage(uri: Uri): Boolean {
        val type = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: ""
        if (type.startsWith("image/")) return true
        return displayName(uri).lowercase().let { n ->
            n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp") ||
                n.endsWith(".heic") || n.endsWith(".heif") || n.endsWith(".gif")
        }
    }

    private fun extensionFor(uri: Uri, image: Boolean): String {
        val type = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: ""
        val fromName = displayName(uri).substringAfterLast('.', "").lowercase()
        if (!image) {
            return when {
                type.contains("pdf") || fromName == "pdf" -> "pdf"
                fromName in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif") -> fromName
                type.contains("png") -> "png"
                else -> "bin"
            }
        }
        return when {
            fromName in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif") -> fromName
            type.contains("png") -> "png"
            type.contains("webp") -> "webp"
            type.contains("heic") || type.contains("heif") -> "heic"
            type.contains("gif") -> "gif"
            else -> "jpg"
        }
    }

    /** 화면이 file:// 사진을 못 읽을 때 data URL 로 넘길 바이트. */
    fun bytes(name: String, thumb: Boolean): ByteArray? = runCatching {
        val file = if (thumb) thumbFile(name) else file(name)
        if (!file.exists() || file.length() <= 0L || file.length() > 14L * 1024 * 1024) return null
        file.readBytes()
    }.getOrNull()

    companion object {
        private const val TAG = "CorpCard"
    }
}
