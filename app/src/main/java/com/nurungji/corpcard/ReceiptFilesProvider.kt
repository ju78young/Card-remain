package com.nurungji.corpcard

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * 앱이 만든 파일(영수증 사진, 내보낸 ZIP·PDF, 카메라 촬영 임시 파일)을
 * 다른 앱(카메라, PDF 뷰어, 메일, 파일 앱)에 안전하게 넘겨 주는 ContentProvider.
 *
 * `file://` 주소를 그대로 넘기면 Android 7 부터 FileUriExposedException 이 나므로
 * content://<앱ID>.files/<종류>/<파일이름> 주소로만 내주고, 앱 저장소 밖의 파일은 내주지 않는다.
 */
class ReceiptFilesProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    private fun baseDir(kind: String): File? {
        val ctx = context ?: return null
        return when (kind) {
            "receipts" -> File(ctx.filesDir, "receipts")
            "thumbs" -> File(ctx.filesDir, "receipts/thumbs")
            "camera" -> File(ctx.cacheDir, "camera")
            "export" -> File(ctx.cacheDir, "export")
            else -> null
        }
    }

    private fun fileFor(uri: Uri): File? {
        val segments = uri.pathSegments
        if (segments.size != 2) return null
        val dir = baseDir(segments[0]) ?: return null
        val name = File(segments[1]).name // 경로 조작(../) 방지
        if (name.isBlank() || name.startsWith(".")) return null
        val file = File(dir, name)
        return if (file.exists() && file.isFile) file else null
    }

    override fun getType(uri: Uri): String {
        val name = uri.pathSegments.getOrNull(1) ?: return "application/octet-stream"
        return when (File(name).extension.lowercase()) {
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "jpg", "jpeg" -> "image/jpeg"
            else -> "application/octet-stream"
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val kind = uri.pathSegments.firstOrNull()
        val name = uri.pathSegments.getOrNull(1)
        if (kind == null || name == null) throw FileNotFoundException(uri.toString())
        val dir = baseDir(kind) ?: throw FileNotFoundException(uri.toString())
        val safe = File(name).name
        if (safe.isBlank() || safe.startsWith(".")) throw FileNotFoundException(uri.toString())
        val file = File(dir, safe)

        // 카메라 앱은 새 파일을 만들어 달라고 요청한다(w).
        val wantsWrite = mode.contains('w')
        if (wantsWrite && kind == "camera") {
            dir.mkdirs()
            return ParcelFileDescriptor.open(
                file,
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE or
                    ParcelFileDescriptor.MODE_TRUNCATE
            )
        }
        if (!file.exists() || !file.isFile) throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        val file = fileFor(uri)
        if (file != null) cursor.addRow(arrayOf(file.name, file.length()))
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        fun uriFor(context: Context, kind: String, fileName: String): Uri =
            Uri.parse("content://${context.packageName}.files/$kind/${Uri.encode(fileName)}")
    }
}
