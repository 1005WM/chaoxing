package com.caochaoxing.android

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.caochaoxing.android.state.AndroidAppState
import com.caochaoxing.android.ui.screens.LocationPresetsScreen
import com.caochaoxing.android.ui.theme.CaochaoxingTheme
import com.caochaoxing.core.crypto.CoordinateConverter
import com.caochaoxing.core.model.CoordinateSystem
import com.caochaoxing.core.store.ChaoxingAppStateSnapshot
import com.caochaoxing.core.store.PersistenceStore
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocationPresetMapTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private fun nodes(node: AccessibilityNodeInfo?): Sequence<AccessibilityNodeInfo> = sequence {
        if (node != null) {
            yield(node)
            for (i in 0 until node.childCount) yieldAll(nodes(node.getChild(i)))
        }
    }
    private fun find(text: String, exact: Boolean = false) = nodes(automation.rootInActiveWindow).firstOrNull {
        (if (exact) it.text?.toString() == text else it.text?.toString()?.contains(text) == true) || it.contentDescription?.toString() == text
    }
    private fun waitFor(text: String, exact: Boolean = false): AccessibilityNodeInfo {
        val end = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < end) {
            find(text, exact)?.let { return it }
            SystemClock.sleep(100)
        }
        error("Missing location UI: $text")
    }
    private fun scrollTo(text: String, backwards: Boolean = false, exact: Boolean = false): AccessibilityNodeInfo {
        repeat(8) {
            find(text, exact)?.let { if (it.isVisibleToUser) return it }
            val scroll = nodes(automation.rootInActiveWindow).firstOrNull { it.isScrollable && it.className != "android.webkit.WebView" }
            scroll?.performAction(if (backwards) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            automation.waitForIdle(250, 2000)
        }
        return waitFor(text, exact)
    }
    private fun click(text: String, backwards: Boolean = false) {
        val node = scrollTo(text, backwards, exact = true)
        val target = generateSequence(node) { it.parent }.first { it.isClickable }
        assertTrue(target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        automation.waitForIdle(250, 3000)
    }
    private fun enter(label: String, value: String) {
        val node = scrollTo(label)
        val bounds = Rect().apply { node.getBoundsInScreen(this) }
        val field = generateSequence(node) { it.parent }.firstOrNull { it.isEditable }
            ?: nodes(automation.rootInActiveWindow).first { candidate ->
                candidate.isEditable && Rect().apply { candidate.getBoundsInScreen(this) }.contains(bounds.centerX(), bounds.centerY())
            }
        assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }))
        automation.waitForIdle(250, 3000)
    }
    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("capture") != "true") return
        SystemClock.sleep(350)
        val bitmap = checkNotNull(automation.takeScreenshot())
        File(instrumentation.targetContext.cacheDir, "map-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    @Test fun dragConfirmSaveAndCancelKeepCorrectCoordinatesAndForm() {
        var saved = ChaoxingAppStateSnapshot()
        val store = object : PersistenceStore {
            override suspend fun load() = saved
            override suspend fun save(snapshot: ChaoxingAppStateSnapshot) { saved = snapshot }
            override suspend fun archiveAndReset(): File = error("Unexpected reset")
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val state = AndroidAppState(store, appScope = scope)
        try {
            runBlocking { state.loadFromDisk() }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { CaochaoxingTheme { LocationPresetsScreen(state, {}) } } }
                click("添加新地点")
                waitFor("添加地点预设")
                enter("名称", "教学楼测试地点")
                enter("地址", "测试用地址")
                click("地图选点", backwards = true)
                waitFor("使用此位置")
                // Wait for local map initialization; no login or sign-in is performed.
                var mapNode: AccessibilityNodeInfo? = null
                val deadline = SystemClock.uptimeMillis() + 10_000
                while (mapNode == null && SystemClock.uptimeMillis() < deadline) {
                    mapNode = nodes(automation.rootInActiveWindow).firstOrNull { it.className == "android.webkit.WebView" }
                    SystemClock.sleep(100)
                }
                val bounds = Rect().apply { checkNotNull(mapNode).getBoundsInScreen(this) }
                SystemClock.sleep(1500)
                val down = SystemClock.uptimeMillis()
                fun touch(action: Int, x: Float, y: Float) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                    event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
                }
                val x = bounds.centerX().toFloat()
                val y = bounds.centerY().toFloat()
                touch(MotionEvent.ACTION_DOWN, x, y)
                for (step in 1..12) { touch(MotionEvent.ACTION_MOVE, x - step * 12, y); SystemClock.sleep(20) }
                touch(MotionEvent.ACTION_UP, x - 144, y)
                waitFor("WGS-84")
                val buttonBounds = Rect().apply { waitFor("使用此位置").getBoundsInScreen(this) }
                val screenHeight = instrumentation.targetContext.resources.displayMetrics.heightPixels
                assertTrue("Confirm button must fit on screen: $buttonBounds / $screenHeight", buttonBounds.bottom <= screenHeight)
                val renderDeadline = SystemClock.uptimeMillis() + 10_000
                while (find("正在加载地图…") != null && SystemClock.uptimeMillis() < renderDeadline) SystemClock.sleep(100)
                capture("preset-picker")
                val coordinateText = nodes(automation.rootInActiveWindow).mapNotNull { it.text?.toString() }
                    .first { it.startsWith("WGS-84 ") }
                val parts = coordinateText.removePrefix("WGS-84 ").split(",").map { it.trim().toDouble() }
                assertTrue("Dragging from the center should pan the offline grid", kotlin.math.abs(parts[1] - 116.4074) > 0.0001)
                click("使用此位置")
                scrollTo("教学楼测试地点")
                waitFor("测试用地址")
                capture("preset-form")
                click("地图选点", backwards = true)
                waitFor("使用此位置")
                click("返回地点表单")
                click("保存地点")
                waitFor("已保存地点")
                waitFor("教学楼测试地点")
                capture("preset-saved")
                val preset = saved.locationPresets.single()
                val expected = CoordinateConverter.toBd09(parts[0], parts[1], CoordinateSystem.WGS84)
                assertEquals(expected.latitude, preset.latitude, 0.00001)
                assertEquals(expected.longitude, preset.longitude, 0.00001)
                assertEquals("教学楼测试地点", preset.name)
                assertEquals("测试用地址", preset.address)
            }
        } finally { scope.cancel() }
    }
}
