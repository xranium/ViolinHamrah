package com.violinassistant.omr.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.graphics.Color as ComposeColor

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun OmrScoreWebView(
    xmlContent: String,
    selectedNoteIndex: Int,
    modifier: Modifier = Modifier
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var isLoaded by remember { mutableStateOf(false) }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier = modifier.background(ComposeColor(0xFFFAF9F5))) {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setBackgroundColor(Color.parseColor("#faf9f5"))
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = true
                            cacheMode = WebSettings.LOAD_NO_CACHE
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                isLoaded = true
                                view?.evaluateJavascript("window.setScoreScale(92);", null)
                                loadXml(view, xmlContent)
                                view?.evaluateJavascript("window.setCursor($selectedNoteIndex, '#2563eb');", null)
                            }
                        }
                        webChromeClient = WebChromeClient()
                        loadUrl("file:///android_asset/notation/viewer.html")
                        webView = this
                    }
                },
                update = { view ->
                    if (isLoaded) {
                        view.evaluateJavascript("window.setCursor($selectedNoteIndex, '#2563eb');", null)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    LaunchedEffect(xmlContent, isLoaded) {
        if (isLoaded && xmlContent.isNotBlank()) {
            loadXml(webView, xmlContent)
            webView?.evaluateJavascript("window.setCursor($selectedNoteIndex, '#2563eb');", null)
        }
    }
}

private fun loadXml(view: WebView?, xml: String) {
    if (view == null || xml.isBlank()) return
    val escaped = xml.replace("\\", "\\\\").replace("`", "\\`").replace("$", "\\$")
    view.evaluateJavascript("window.loadScore(`$escaped`);", null)
}
