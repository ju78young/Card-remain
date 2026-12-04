package com.nurungji.corpcard

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.File

class MainActivity : Activity() {

    lateinit var webView: WebView
        private set

    private lateinit var bridge: CardBridge
    private val receipts: ReceiptStore by lazy { ReceiptStore(this) }

    private var pendingShare: String? = null
    private var pendingSaveName: String? = null
    private var pendingSaveKind: String = ""
    private var pendingEntryId: String = ""
    private var pageReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        window.statusBarColor = Color.parseColor("#0B2654")
        window.navigationBarColor = Color.parseColor("#F1F4F9")

        webView = findViewById(R.id.webView)
        setupWebView()
        // 다리는 반드시 loadUrl 전에 넣는다. 웹 화면은 이 객체의 메서드를
        // `CardBridge.이름(...)` 형태(수신자를 다리 자신으로)로만 부를 수 있다.
        bridge = CardBridge(this, receipts)
        try {
            webView.addJavascriptInterface(bridge, "CardBridge")
        } catch (t: Throwable) {
            Log.e(TAG, "CardBridge 등록 실패 — 웹은 기기 저장 모드로 동작합니다", t)
        }
        webView.loadUrl("file:///android_asset/www/index.html")

        // 문자 앱에서 공유해 들어온 경우
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
            if (text.isNotBlank()) {
                pendingShare = text
                flushShare()
            }
        }
    }

    private fun flushShare() {
        if (!pageReady) return
        val text = pendingShare ?: return
        pendingShare = null
        webView.evaluateJavascript(
            "(function(){try{window.CorpCardApp&&window.CorpCardApp.onSharedText(${StateJson.quote(text)});}catch(e){}})()",
            null
        )
    }

    /** 웹 화면이 준비됐다는 신호 — 그 전에 들어온 공유 문자를 넘긴다. */
    fun onPageReady() {
        pageReady = true
        flushShare()
    }

    fun readClipboard(): String {
        val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = manager.primaryClip ?: return ""
        if (clip.itemCount == 0) return ""
        return clip.getItemAt(0).coerceToText(this)?.toString() ?: ""
    }

    // ---------------------------------------------------------------- 영수증 촬영·고르기

    /** 영수증을 카메라로 찍는다. 카메라 권한이 없으면 먼저 물어본다. */
    fun captureReceipt(entryId: String) {
        pendingEntryId = entryId
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA_PERM)
            return
        }
        launchCamera()
    }

    private fun launchCamera() {
        val target = receipts.newCameraFile()
        rememberCapture(target)
        val uri = ReceiptFilesProvider.uriFor(this, "camera", target.name)
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = android.content.ClipData.newRawUri("receipt", uri)
        }
        try {
            startActivityForResult(intent, REQ_CAPTURE)
        } catch (t: Throwable) {
            Log.w(TAG, "카메라를 열지 못했습니다", t)
            toastJs("카메라를 열 수 없습니다 — 파일로 올려 주세요")
        }
    }

    /** 갤러리 사진과 PDF 파일을 함께 고른다. */
    fun pickReceipts(entryId: String) {
        pendingEntryId = entryId
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        if (!startPicker(intent, REQ_RECEIPTS)) {
            val fallback = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf"))
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            if (!startPicker(fallback, REQ_RECEIPTS)) toastJs("파일을 고를 화면을 열지 못했습니다")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CAMERA_PERM) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            launchCamera()
        } else {
            toastJs("카메라 권한이 없습니다 — 파일로 올려 주세요")
        }
    }

    private fun startPicker(intent: Intent, code: Int): Boolean = try {
        startActivityForResult(intent, code)
        true
    } catch (t: Throwable) {
        Log.w(TAG, "파일 선택기를 열지 못했습니다", t)
        false
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == REQ_CAPTURE) {
            val target = pendingCaptureFile
            pendingCaptureFile = null
            if (resultCode != RESULT_OK || target == null) {
                target?.delete()
                return
            }
            val entryId = pendingEntryId
            toastJs("영수증을 넣는 중…")
            Thread {
                val receipt = receipts.importCapture(target)
                runOnUiThread { deliverReceipts(entryId, listOfNotNull(receipt)) }
            }.start()
            return
        }

        if (resultCode != RESULT_OK || data == null) return

        when (requestCode) {
            REQ_RECEIPTS -> {
                val uris = mutableListOf<Uri>()
                val clip = data.clipData
                if (clip != null) {
                    for (i in 0 until clip.itemCount) clip.getItemAt(i)?.uri?.let { uris.add(it) }
                } else {
                    data.data?.let { uris.add(it) }
                }
                if (uris.isEmpty()) return
                val entryId = pendingEntryId
                toastJs("영수증 ${uris.size}개를 넣는 중…")
                Thread {
                    val saved = uris.mapNotNull { uri ->
                        runCatching {
                            if (receipts.isImage(uri)) receipts.importImage(uri) else receipts.importDocument(uri)
                        }.getOrNull()
                    }
                    runOnUiThread { deliverReceipts(entryId, saved) }
                }.start()
            }

            REQ_SAVE -> {
                val target = data.data ?: return
                val name = pendingSaveName ?: return
                val kind = pendingSaveKind
                Thread {
                    val ok = runCatching {
                        val source = File(File(cacheDir, "export"), name)
                        contentResolver.openOutputStream(target)?.use { out ->
                            source.inputStream().use { it.copyTo(out) }
                        } != null
                    }.getOrDefault(false)
                    runOnUiThread {
                        toastJs(
                            if (!ok) "저장하지 못했습니다"
                            else if (kind == "zip") "영수증 ZIP 을 저장했습니다" else "사용내역 PDF 를 저장했습니다"
                        )
                    }
                }.start()
            }
        }
    }

    private var pendingCaptureFile: File? = null

    /** 카메라 임시 파일 이름을 기억해 둔다(결과가 왔을 때 그 파일을 보관소로 옮긴다). */
    fun rememberCapture(file: File) {
        pendingCaptureFile = file
    }

    private fun deliverReceipts(entryId: String, saved: List<Receipt>) {
        if (saved.isEmpty()) {
            toastJs("영수증을 넣지 못했습니다")
            return
        }
        val state = bridge.attachReceipts(entryId, saved)
        pushState(state)
        toastJs(if (saved.size == 1) "영수증 1장을 붙였습니다" else "영수증 ${saved.size}장을 붙였습니다")
    }

    fun pushState(stateJson: String) {
        webView.evaluateJavascript(
            "(function(){try{window.CorpCardApp&&window.CorpCardApp.onState($stateJson);}catch(e){}})()",
            null
        )
    }

    fun toastJs(message: String) {
        webView.evaluateJavascript(
            "(function(){try{window.CorpCardApp&&window.CorpCardApp.onPickerMessage(${StateJson.quote(message)});}catch(e){}})()",
            null
        )
    }

    // ---------------------------------------------------------------- 저장·공유

    /** 만든 ZIP·PDF 를 폰의 원하는 폴더에 저장한다(SAF). */
    fun saveExport(name: String, kind: String) {
        pendingSaveName = name
        pendingSaveKind = kind
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (kind == "zip") "application/zip" else "application/pdf"
            putExtra(Intent.EXTRA_TITLE, name)
        }
        if (!startPicker(intent, REQ_SAVE)) toastJs("저장할 곳을 열지 못했습니다")
    }

    /** 만든 ZIP·PDF 를 카카오톡·메일·드라이브로 공유한다. */
    fun shareExport(name: String, kind: String) {
        val uri = ReceiptFilesProvider.uriFor(this, "export", name)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = if (kind == "zip") "application/zip" else "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, if (kind == "zip") "법카 영수증" else "법카 사용내역")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, if (kind == "zip") "영수증 ZIP 공유" else "사용내역 PDF 공유"))
        } catch (t: Throwable) {
            Log.w(TAG, "공유 실패", t)
            toastJs("공유할 앱을 열지 못했습니다")
        }
    }

    /** 영수증 PDF 를 PDF 뷰어 앱에서 연다. */
    fun openReceipt(file: String) {
        val uri = ReceiptFilesProvider.uriFor(this, "receipts", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/pdf")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            toastJs("PDF 를 열 수 있는 앱이 없습니다")
        } catch (t: Throwable) {
            Log.w(TAG, "PDF 열기 실패", t)
            toastJs("PDF 를 열지 못했습니다")
        }
    }

    // ---------------------------------------------------------------- 웹 화면

    private fun setupWebView() {
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = true
        s.allowContentAccess = true
        @Suppress("DEPRECATION")
        s.allowFileAccessFromFileURLs = true
        s.textZoom = 100
        s.setSupportZoom(false)
        s.builtInZoomControls = false
        s.displayZoomControls = false
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.mediaPlaybackRequiresUserGesture = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = false

        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                Log.i(TAG, "[web] ${message.message()} (${message.sourceId()}:${message.lineNumber()})")
                return true
            }
        }

        webView.setBackgroundColor(Color.parseColor("#F1F4F9"))
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url ?: return false
                if (url.scheme == "file") return false
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, url))
                    true
                } catch (t: Throwable) {
                    true
                }
            }
        }
    }

    companion object {
        private const val TAG = "CorpCard"
        private const val REQ_CAMERA_PERM = 4100
        private const val REQ_CAPTURE = 4101
        private const val REQ_RECEIPTS = 4102
        private const val REQ_SAVE = 4103
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        webView.evaluateJavascript(
            "(function(){try{return (window.CorpCardApp && window.CorpCardApp.handleBack()) ? 'true' : 'false';}catch(e){return 'false';}})()"
        ) { value ->
            if (value == null || !value.contains("true")) finish()
        }
    }
}
