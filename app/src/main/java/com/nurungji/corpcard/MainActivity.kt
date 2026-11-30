package com.nurungji.corpcard

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

class MainActivity : Activity() {

    lateinit var webView: WebView
        private set

    private var pendingShare: String? = null
    private var pageReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        window.statusBarColor = Color.parseColor("#0B2654")
        window.navigationBarColor = Color.parseColor("#F1F4F9")

        webView = findViewById(R.id.webView)
        setupWebView()
        webView.addJavascriptInterface(CardBridge(this), "CardBridge")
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

    private fun setupWebView() {
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = true
        s.textZoom = 100
        s.setSupportZoom(false)
        s.builtInZoomControls = false
        s.displayZoomControls = false
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.mediaPlaybackRequiresUserGesture = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = false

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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        webView.evaluateJavascript(
            "(function(){try{return (window.CorpCardApp && window.CorpCardApp.handleBack()) ? 'true' : 'false';}catch(e){return 'false';}})()"
        ) { value ->
            if (value == null || !value.contains("true")) finish()
        }
    }
}
