package com.caochaoxing.android

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.caochaoxing.android.state.AiConfig
import com.caochaoxing.android.state.AiStudyController
import com.caochaoxing.android.ui.screens.AiDraftSheet
import com.caochaoxing.android.ui.theme.CaochaoxingTheme
import com.caochaoxing.core.service.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class AiRetryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CaochaoxingApp
    private val controller get() = app.aiStudyController
    private val automation get() = instrumentation.uiAutomation

    private fun waitUntil(condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 12_000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        error("AI retry condition timed out")
    }

    private fun nodes(node: AccessibilityNodeInfo?): Sequence<AccessibilityNodeInfo> = sequence {
        if (node != null) {
            yield(node)
            for (i in 0 until node.childCount) yieldAll(nodes(node.getChild(i)))
        }
    }

    private fun find(text: String) = nodes(automation.rootInActiveWindow).firstOrNull { it.text?.toString() == text }
    private fun scrollTo(backwards: Boolean = false, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        repeat(10) {
            nodes(automation.rootInActiveWindow).firstOrNull { it.isVisibleToUser && match(it) }?.let { return it }
            val screen = app.resources.displayMetrics
            val down = SystemClock.uptimeMillis()
            val start = screen.heightPixels * if (backwards) 0.4f else 0.8f
            val end = screen.heightPixels * if (backwards) 0.8f else 0.4f
            fun touch(action: Int, y: Float) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, screen.widthPixels * 0.5f, y, 0)
                try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
            }
            touch(MotionEvent.ACTION_DOWN, start)
            for (step in 1..12) {
                touch(MotionEvent.ACTION_MOVE, start + (end - start) * step / 12)
                SystemClock.sleep(20)
            }
            touch(MotionEvent.ACTION_UP, end)
            automation.waitForIdle(250, 2000)
            SystemClock.sleep(300)
        }
        error("Missing AI retry UI element")
    }
    private fun click(text: String) {
        val node = scrollTo(backwards = true) { it.text?.toString() == text }
        val button = generateSequence(node) { it.parent }.first { it.isClickable }
        assertTrue("Retry button should be enabled", button.isEnabled)
        val bounds = Rect().apply { button.getBoundsInScreen(this) }
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
            try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
        }
    }

    private fun withApi(http: OkHttpClient, block: () -> Unit) {
        assumeTrue(runBlocking { app.persistenceStore.load() }.accounts.isEmpty())
        val original = controller.config.value
        assumeTrue(original.key.isBlank())
        val field = AiStudyController::class.java.getDeclaredField("api").apply { isAccessible = true }
        val originalApi = field.get(controller)
        field.set(controller, AiAnswerService(http))
        try {
            instrumentation.runOnMainSync { controller.save(AiConfig("https://ai.example/v1", "fixture-key", "fixture-model")) }
            block()
        } finally {
            instrumentation.runOnMainSync { controller.cancel("retry-fixture"); controller.save(original) }
            field.set(controller, originalApi)
        }
    }

    private fun reply(chain: Interceptor.Chain, code: Int = 200, content: String = "答案：A\n这是解析。") =
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
            .body(buildJsonObject {
                putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", content) } } }
            }.toString().toResponseBody()).build()

    @Test fun buttonRetriesOnlyUnresponsiveQuestionsAndPreservesEditedAnswer() {
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val retry = AtomicBoolean(false)
        val release = CountDownLatch(1)
        val started = CountDownLatch(1)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = okio.Buffer()
            chain.request().body!!.writeTo(buffer)
            val payload = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
            val data = payload["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content
            val id = Json.parseToJsonElement(data).jsonObject["id"]!!.jsonPrimitive.content
            requests += id
            if (retry.get()) {
                if (id == "1") { started.countDown(); check(release.await(10, TimeUnit.SECONDS)) }
                // A subsequent configuration error must leave the retry set.
                reply(chain, if (id == "6") 401 else 200)
            } else when (id) {
                "1" -> throw SocketTimeoutException("fixture timeout")
                "2" -> reply(chain, 504)
                "3" -> reply(chain, 401)
                "5" -> reply(chain, content = "需人工确认")
                "6" -> throw java.net.ConnectException("fixture disconnected")
                else -> reply(chain)
            }
        }.build()
        try {
            withApi(http) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    val questions = (0..6).map { AiQuestion("$it", "单选", "第 ${it + 1} 题：选择正确答案", listOf("选项一", "选项二"),
                        readError = if (it == 4) "题图读取失败" else "") }
                    scenario.onActivity { activity ->
                        activity.setContent { CaochaoxingTheme { AiDraftSheet("retry-fixture", "一键重试验证", questions) {} } }
                        controller.generate("retry-fixture", "一键重试验证", questions)
                    }
                    waitUntil { controller.drafts.value["retry-fixture"]?.running == false }
                    val before = controller.drafts.value.getValue("retry-fixture")
                    assertEquals(setOf("1", "2", "6"), before.unresponsiveIds)
                    assertEquals(setOf("0", "5"), before.answers.keys)
                    assertEquals(listOf("0", "1", "2", "3", "5", "6"), requests.toList())
                    waitUntil { find("重试未响应题目（3）") != null }
                    automation.waitForIdle(300, 3000)
                    val bitmap = checkNotNull(automation.takeScreenshot())
                    File(app.cacheDir, "ai-retry-button.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                    retry.set(true)
                    click("重试未响应题目（3）")
                    assertTrue(started.await(5, TimeUnit.SECONDS))
                    instrumentation.runOnMainSync { controller.retryUnresponsive("retry-fixture") }
                    assertEquals("正在重试 1/3", controller.drafts.value.getValue("retry-fixture").message)
                    waitUntil { find("重试未响应题目（3）")?.let { !generateSequence(it) { node -> node.parent }.first { node -> node.isClickable }.isEnabled } == true }
                    val editor = scrollTo { it.isEditable && it.text?.toString()?.contains("A") == true }
                    assertTrue(editor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "B")
                    }))
                    release.countDown()
                    waitUntil { controller.drafts.value["retry-fixture"]?.running == false }
                    val after = controller.drafts.value.getValue("retry-fixture")
                    assertEquals(listOf("0", "1", "2", "3", "5", "6", "1", "2", "6"), requests.toList())
                    assertSame(before.answers["0"], after.answers["0"])
                    assertSame(before.answers["5"], after.answers["5"])
                    assertTrue(after.unresponsiveIds.isEmpty())
                    assertEquals(setOf("3", "4", "6"), after.errors.keys)
                    assertEquals(questions, after.questions)
                    scrollTo { it.isEditable && it.text?.toString()?.contains("B") == true }
                    instrumentation.runOnMainSync { controller.retryUnresponsive("retry-fixture") }
                    assertEquals(9, requests.size)
                }
            }
        } finally { release.countDown(); http.dispatcher.executorService.shutdown() }
    }

    @Test fun stopRetainsPendingFailuresForNextRetry() {
        val retry = AtomicBoolean(false)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            requests.incrementAndGet()
            if (retry.get()) { started.countDown(); check(release.await(10, TimeUnit.SECONDS)); reply(chain) }
            else throw SocketTimeoutException("fixture timeout")
        }.build()
        try {
            withApi(http) {
                instrumentation.runOnMainSync {
                    controller.generate("retry-fixture", "停止重试", (0..1).map { AiQuestion("$it", "文字题", "题目 $it") })
                }
                waitUntil { controller.drafts.value["retry-fixture"]?.running == false }
                retry.set(true)
                instrumentation.runOnMainSync { controller.retryUnresponsive("retry-fixture") }
                assertTrue(started.await(5, TimeUnit.SECONDS))
                instrumentation.runOnMainSync { controller.cancel("retry-fixture") }
                waitUntil { controller.drafts.value["retry-fixture"]?.message == "已停止" }
                assertEquals(setOf("0", "1"), controller.drafts.value.getValue("retry-fixture").unresponsiveIds)
                assertTrue(controller.drafts.value.getValue("retry-fixture").answers.isEmpty())
                assertEquals(3, requests.get())
                release.countDown()
                instrumentation.runOnMainSync { controller.retryUnresponsive("retry-fixture") }
                waitUntil { controller.drafts.value["retry-fixture"]?.running == false }
                assertEquals(2, controller.drafts.value.getValue("retry-fixture").answers.size)
                assertEquals(5, requests.get())
            }
        } finally { release.countDown(); http.dispatcher.executorService.shutdown() }
    }
}
