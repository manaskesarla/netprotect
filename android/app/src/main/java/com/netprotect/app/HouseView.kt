package com.netprotect.app

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader

/** Address of the 3D page. The host is reserved by Android and served from the app's own files. */
const val HOUSE_URL = "https://appassets.androidplatform.net/assets/house/index.html"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HouseView(modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            val assets = WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
                .build()
            WebView(context).apply {
                // Without this the page gets a zero-height viewport and draws nothing.
                layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                        assets.shouldInterceptRequest(request.url)
                }
                loadUrl(HOUSE_URL)
            }
        },
        onRelease = { it.destroy() },
    )
}
