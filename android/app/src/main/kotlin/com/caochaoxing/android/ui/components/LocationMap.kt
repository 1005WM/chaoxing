package com.caochaoxing.android.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.caochaoxing.android.ui.theme.CxPalette
import com.caochaoxing.core.crypto.LatLon
import org.json.JSONObject
import java.io.IOException

internal const val LOCATION_MAP_ORIGIN = "https://appassets.androidplatform.net"
internal const val LOCATION_MAP_URL = "$LOCATION_MAP_ORIGIN/assets/leaflet_picker.html"

/** 坐标均为 WGS-84，转换与保存由调用方负责。 */
internal class LocationMapController(
    context: Context,
    private val centerSelection: Boolean,
    private val onSelected: (Double, Double) -> Unit,
) {
    var ready by mutableStateOf(false)
        private set
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private val handler = Handler(Looper.getMainLooper())
    private var disposed = false

    private fun post(action: () -> Unit) { handler.post { if (!disposed) action() } }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    val view = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.userAgentString += " CaochaoxingMap/1.0 (+https://github.com/1005WM/chaoxing)"
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (request.url.scheme != "https" || request.url.host != "appassets.androidplatform.net") return null
                // 用本地 HTTPS 来源发送真实 Referer；file:// 瓦片请求会被 OSM 以拒绝图片响应。
                val asset = request.url.path.orEmpty().removePrefix("/assets/")
                val mime = when (asset) {
                    "leaflet_picker.html" -> "text/html"
                    "leaflet/leaflet.js", "leaflet/streets.js", "leaflet/vector-tile.js" -> "application/javascript"
                    "leaflet/leaflet.css" -> "text/css"
                    "leaflet/images/layers.png", "leaflet/images/layers-2x.png",
                    "leaflet/images/marker-icon.png", "leaflet/images/marker-icon-2x.png",
                    "leaflet/images/marker-shadow.png" -> "image/png"
                    else -> null
                }
                val content = try { if (mime == null) null else context.assets.open(asset) } catch (_: IOException) { null }
                return if (content != null) WebResourceResponse(mime, if (mime == "image/png") null else "UTF-8", content)
                else WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), byteArrayOf().inputStream())
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.toString() != LOCATION_MAP_URL

            override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
                if (request.isForMainFrame) post {
                    loading = false
                    error = "地图页面加载失败，请重新加载"
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                handler.postDelayed({
                    if (!disposed && !ready) {
                        loading = false
                        error = "地图未能初始化，请重新加载"
                    }
                }, 10_000)
            }
        }
        addJavascriptInterface(object {
            @JavascriptInterface fun onMapReady() = post {
                evaluateJavascript("window.setCenterSelection($centerSelection)", null)
                ready = true
            }
            @JavascriptInterface fun onMapLoaded() = post { loading = false; error = null }
            @JavascriptInterface fun onMapLoading() = post { loading = true; error = null }
            @JavascriptInterface fun onMapError(message: String?) = post {
                loading = false
                error = message?.takeIf { it.isNotBlank() } ?: "地图加载失败，请重新加载"
            }
            @JavascriptInterface fun onCoordinateSelected(latitude: Double, longitude: Double) {
                if (latitude.isFinite() && longitude.isFinite() && latitude in -90.0..90.0 && longitude in -180.0..180.0) {
                    post { onSelected(latitude, longitude) }
                }
            }
        }, "AndroidLeafletBridge")
        setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> v.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
        loadUrl(LOCATION_MAP_URL)
    }

    fun setMarker(point: LatLon, title: String) {
        val escaped = JSONObject.quote(title).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
        if (ready && !disposed) view.evaluateJavascript(
            "window.setMarker(${point.latitude},${point.longitude},$escaped)", null,
        )
    }

    fun setFence(point: LatLon?, radius: Int = 100) {
        if (ready && !disposed) view.evaluateJavascript(
            if (point == null) "window.clearFence()" else "window.setFence(${point.latitude},${point.longitude},$radius)", null,
        )
    }

    fun retry() {
        loading = true
        error = null
        if (ready) view.evaluateJavascript("window.retryMap()", null)
        else view.loadUrl(LOCATION_MAP_URL)
    }

    fun resize() {
        if (ready && !disposed) view.evaluateJavascript("window.refreshMapSize()", null)
    }

    fun dispose() {
        disposed = true
        handler.removeCallbacksAndMessages(null)
        view.setOnTouchListener(null)
        view.removeJavascriptInterface("AndroidLeafletBridge")
        view.stopLoading()
        view.destroy()
    }
}

@Composable
internal fun rememberLocationMap(
    centerSelection: Boolean = false,
    onSelected: (Double, Double) -> Unit,
): LocationMapController {
    val context = LocalContext.current
    val callback by rememberUpdatedState(onSelected)
    val controller = remember(context, centerSelection) { LocationMapController(context, centerSelection) { lat, lon -> callback(lat, lon) } }
    DisposableEffect(controller) { onDispose { controller.dispose() } }
    return controller
}

@Composable
internal fun LocationMap(controller: LocationMapController, modifier: Modifier = Modifier) {
    Column(modifier) {
        AndroidView(
            factory = { controller.view },
            modifier = Modifier.fillMaxWidth().weight(1f).onSizeChanged { controller.resize() },
        )
        Surface(color = CxPalette.surfaceSecondary) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (controller.loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = CxPalette.accent)
                Text(
                    controller.error ?: if (controller.loading) "正在加载地图…" else "地图已加载",
                    modifier = Modifier.weight(1f), fontSize = 12.sp, color = CxPalette.inkSecondary,
                )
                TextButton(onClick = controller::retry) { Text("重新加载", fontSize = 12.sp) }
            }
        }
    }
}
