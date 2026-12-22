package com.caochaoxing.android

import android.graphics.Bitmap
import android.os.SystemClock
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.caochaoxing.android.ui.components.LOCATION_MAP_URL
import com.caochaoxing.android.ui.components.LOCATION_MAP_ORIGIN
import com.caochaoxing.android.ui.components.LocationMap
import com.caochaoxing.android.ui.components.LocationMapController
import com.caochaoxing.android.ui.theme.CaochaoxingTheme
import com.caochaoxing.core.crypto.LatLon
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** 只使用本地模拟瓦片，不登录或请求真实课堂接口。 */
@RunWith(AndroidJUnit4::class)
class LocationMapTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val available = AtomicBoolean(true)
    private val delay = AtomicLong(0)
    private val selected = ArrayBlockingQueue<LatLon>(20)
    private val forceBackup = AtomicBoolean(false)
    private val tileReferer = AtomicReference("")
    private val tile by lazy {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.rgb(218, 231, 221))
        ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }

    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun waitUntil(message: String, timeout: Long = 15_000, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            var value = false
            main { value = condition() }
            if (value) return
            SystemClock.sleep(50)
        }
        error(message)
    }
    private fun js(map: LocationMapController, source: String): String {
        val result = ArrayBlockingQueue<String>(1)
        main { map.view.evaluateJavascript(source) { result.offer(it) } }
        return checkNotNull(result.poll(5, TimeUnit.SECONDS))
    }
    private fun withMap(center: Boolean = false, live: Boolean = false, block: (LocationMapController) -> Unit) {
        lateinit var controller: LocationMapController
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                controller = LocationMapController(activity, center) { lat, lon -> selected.offer(LatLon(lat, lon)) }
                controller.view.stopLoading()
                val original = controller.view.webViewClient
                controller.view.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = original.shouldOverrideUrlLoading(view, request)
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        if (request.url.host == "tiles.openfreemap.org") {
                            if (live) return original.shouldInterceptRequest(view, request)
                            return WebResourceResponse("text/plain", "utf-8", 503, "Unavailable", mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(byteArrayOf()))
                        }
                        if (request.url.host == "tile.openstreetmap.org") {
                            if (forceBackup.get()) return WebResourceResponse("text/plain", "utf-8", 503, "Unavailable", emptyMap(), ByteArrayInputStream(byteArrayOf()))
                            tileReferer.set(request.requestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value.orEmpty())
                            if (live) return original.shouldInterceptRequest(view, request)
                            val sleep = delay.get()
                            if (sleep > 0) Thread.sleep(sleep)
                            return if (available.get()) WebResourceResponse("image/png", null, ByteArrayInputStream(tile))
                            else WebResourceResponse("text/plain", "utf-8", 503, "Unavailable", emptyMap(), ByteArrayInputStream(byteArrayOf()))
                        }
                        check(request.url.toString().startsWith("$LOCATION_MAP_ORIGIN/")) { "Unexpected external map dependency: ${request.url}" }
                        return original.shouldInterceptRequest(view, request)
                    }
                }
                controller.view.loadUrl(LOCATION_MAP_URL)
                activity.setContent { CaochaoxingTheme { LocationMap(controller, Modifier.fillMaxSize().systemBarsPadding()) } }
            }
            try {
                waitUntil("Map bridge did not initialize") { controller.ready }
                block(controller)
            } finally { main { controller.dispose() } }
        }
    }

    @Test fun bundledMapUsesHttpsOriginAndSendsRefererToTiles() {
        withMap { map ->
            waitUntil("Map tiles did not load") { !map.loading && map.error == null }
            assertEquals("\"$LOCATION_MAP_ORIGIN\"", js(map, "location.origin"))
            assertEquals("$LOCATION_MAP_ORIGIN/", tileReferer.get())
            assertEquals("\"1.9.4\"", js(map, "L.version"))
        }
    }

    /** 手动开启真实网络检查：-e liveMap true。默认测试不依赖外网。 */
    @Test fun realOnlineTilesHavePageRefererAndRender() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveMap") == "true")
        withMap(center = true, live = true) { map ->
            main { map.setMarker(LatLon(39.9087, 116.3975), "在线地图验证") }
            waitUntil("Live map did not finish loading", 20_000) { !map.loading }
            SystemClock.sleep(1000)
            val report = "referer=${tileReferer.get()}\n" + js(map, "JSON.stringify({url:location.href,tiles:Array.from(document.images).filter(i=>i.src.includes('tile.openstreetmap.org')&&i.complete&&i.naturalWidth>0).length})")
            val context = instrumentation.targetContext
            File(context.cacheDir, "map-live-report.txt").writeText(report)
            val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            File(context.cacheDir, "map-live.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            println("Live map: $report")
            assertTrue("Online tile request lost its page source", tileReferer.get().startsWith("https://"))
            main { assertNull(map.error) }
        }
    }

    @Test fun liveBackupRendersWhenPrimaryIsUnavailable() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveMap") == "true")
        forceBackup.set(true)
        withMap(center = true, live = true) { map ->
            waitUntil("Backup street tiles did not render", 25_000) { !map.loading && map.error == null }
            assertEquals("true", js(map, "!!document.querySelector('canvas.leaflet-tile-loaded')"))
            SystemClock.sleep(1200)
            val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            File(instrumentation.targetContext.cacheDir, "map-backup.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
            assertEquals("\"none\"", js(map, "document.getElementById('fallback-wrap').style.display"))
        }
    }

    @Test fun liveBackupStartsWhenPrimaryNeverResponds() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveMap") == "true")
        withMap(center = true, live = true) { map ->
            // 模拟持续挂起的图片，不阻塞 WebView 处理备用线路的请求。
            js(map, """
                L.TileLayer.prototype.createTile = function(coords, done) {
                    return document.createElement('img');
                };
                window.setMarker(39.9042, 116.4074, "选点测试");
                window.retryMap();
            """.trimIndent())
            val start = SystemClock.uptimeMillis()
            val image = "!!document.querySelector('canvas.leaflet-tile-loaded')"
            while (js(map, image) != "true" && SystemClock.uptimeMillis() - start < 25000) {
                SystemClock.sleep(200)
            }
            assertEquals("true", js(map, image))
            assertEquals("\"none\"", js(map, "document.getElementById('fallback-wrap').style.display"))
            assertTrue(SystemClock.uptimeMillis() - start >= 2800)
        }
    }

    @Test fun localAssetsAndFailedTilesCanRetryWithoutLosingSelectionOrFence() {
        available.set(false)
        withMap { map ->
            waitUntil("Failed tiles should show a fallback") { map.error != null && !map.loading }
            main {
                map.setMarker(LatLon(39.9, 116.4), "测试地点")
                map.setFence(LatLon(39.9, 116.4), 80)
            }
            assertEquals("\"block\"", js(map, "document.getElementById('fallback-wrap').style.display"))
            available.set(true)
            main { map.retry() }
            waitUntil("Retry did not restore online tiles") { !map.loading && map.error == null }
            assertEquals("\"none\"", js(map, "document.getElementById('fallback-wrap').style.display"))
            assertEquals("true", js(map, "!!document.querySelector('.leaflet-marker-icon') && !!document.querySelector('.leaflet-overlay-pane svg path')"))
            assertEquals("\"1.9.4\"", js(map, "L.version"))
        }
    }

    @Test fun earlierSuccessDoesNotHideErrorsAfterMovingToAnotherRegion() {
        withMap { map ->
            waitUntil("Initial tiles did not load") { !map.loading && map.error == null }
            available.set(false)
            main { map.setMarker(LatLon(-33.86, 151.2), "新区域") }
            waitUntil("New visible tiles failed without fallback") { map.error != null }
            assertEquals("\"block\"", js(map, "document.getElementById('fallback-wrap').style.display"))
        }
    }

    @Test fun lateTilesRecoverAfterWatchdogFallback() {
        delay.set(9_500)
        withMap { map ->
            waitUntil("Watchdog did not report slow tiles") { map.error?.contains("超时") == true }
            assertEquals("\"block\"", js(map, "document.getElementById('fallback-wrap').style.display"))
            delay.set(0)
            waitUntil("Late tile success did not restore the map", 20_000) { !map.loading && map.error == null }
            assertEquals("\"none\"", js(map, "document.getElementById('fallback-wrap').style.display"))
        }
    }

    @Test fun centerSelectionFollowsPanButProgrammaticCenterDoesNotEmitSelection() {
        withMap(center = true) { map ->
            waitUntil("Map did not load") { !map.loading }
            main { map.setMarker(LatLon(39.9, 116.4), "原始位置") }
            SystemClock.sleep(200)
            assertTrue(selected.isEmpty())
            js(map, "document.getElementById('map')._leaflet_id")
            // Leaflet's real drag handler receives touch input from the device.
            val automation = instrumentation.uiAutomation
            val down = SystemClock.uptimeMillis()
            fun pointer(action: Int, x: Float, y: Float) {
                val event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                try { automation.injectInputEvent(event, true) } finally { event.recycle() }
            }
            pointer(android.view.MotionEvent.ACTION_DOWN, 650f, 800f)
            for (step in 1..12) { pointer(android.view.MotionEvent.ACTION_MOVE, 650f - step * 15, 800f); SystemClock.sleep(20) }
            pointer(android.view.MotionEvent.ACTION_UP, 470f, 800f)
            val point = checkNotNull(selected.poll(5, TimeUnit.SECONDS)) { "Dragging did not update center selection" }
            assertTrue(kotlin.math.abs(point.longitude - 116.4) > 0.0001)
        }
    }
}
