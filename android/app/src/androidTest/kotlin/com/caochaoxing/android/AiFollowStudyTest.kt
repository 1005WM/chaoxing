package com.caochaoxing.android

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.caochaoxing.android.state.*
import com.caochaoxing.android.ui.screens.CourseDetailScreen
import com.caochaoxing.android.ui.screens.COURSE_SUBTAB_STUDY
import com.caochaoxing.android.ui.theme.CaochaoxingTheme
import com.caochaoxing.core.model.*
import com.caochaoxing.core.service.AiAnswerService
import com.caochaoxing.core.service.ChaoxingCourseStudyService
import com.caochaoxing.core.store.ChaoxingAppStateSnapshot
import com.caochaoxing.core.store.PersistenceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class AiFollowStudyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CaochaoxingApp
    private val controller get() = app.aiStudyController
    private val automation get() = instrumentation.uiAutomation
    private val course = ChaoxingCourse("数据结构", "教师", 21, 22, "")
    private val attachment = ChaoxingCourseStudyService.parseChapterCardsContent(
        """<script>mArg={"defaults":{"cpi":23,"knowledgeid":"chapter","ktoken":"fixture-context"},"attachments":[
            {"type":"workid","job":true,"jobid":"quiz-job","enc":"fixture-enc","property":{"module":"work","workid":24,"schoolid":0,"title":"第一章 章节测验"}}
        ]};</script>""", 21, 22, "chapter").otherAttachments.single()
    private val url = checkNotNull(attachment.externalUrl)
    private val html = "<p>共 3 题</p>" + (1..3).joinToString("") {
        "<div class='TiMu'><h3 class='Zy_TItle'>第 $it 题：测试题干不应显示在进度页</h3><p>单选题</p><ul class='Zy_ulTop'><li>A.队列</li><li>B.栈</li></ul></div>"
    }

    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }
    private fun waitUntil(condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 18_000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        error("AI follow progress timed out: ${controller.drafts.value[url]}")
    }
    private fun nodes(node: AccessibilityNodeInfo?): Sequence<AccessibilityNodeInfo> = sequence {
        if (node != null) {
            yield(node)
            for (i in 0 until node.childCount) yieldAll(nodes(node.getChild(i)))
        }
    }
    private fun find(text: String) = nodes(automation.rootInActiveWindow).firstOrNull { it.text?.toString() == text }
    private fun click(text: String) {
        waitUntil { find(text) != null }
        val button = generateSequence(checkNotNull(find(text))) { it.parent }.first { it.isClickable }
        assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }
    private fun http(handler: ((Int, Interceptor.Chain) -> Response)? = null): Pair<OkHttpClient, AtomicInteger> {
        val calls = AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val n = calls.incrementAndGet()
            handler?.invoke(n, chain) ?: reply(chain)
        }.build()
        return http to calls
    }
    private fun reply(chain: Interceptor.Chain) = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
        .code(200).message("OK").body("""{"choices":[{"message":{"content":"答案：A\n队列先进先出。"}}]}""".toResponseBody()).build()

    @Suppress("UNCHECKED_CAST")
    private fun withFixture(http: OkHttpClient, page: (Int) -> String = { html }, block: (ActivityScenario<MainActivity>, AtomicInteger) -> Unit) {
        assumeTrue(runBlocking { app.persistenceStore.load() }.accounts.isEmpty())
        val originalConfig = controller.config.value
        assumeTrue(originalConfig.key.isBlank())
        val draftFlow = field(controller, "_drafts").get(controller) as MutableStateFlow<Map<String, AiDraft>>
        val studyFlow = field(app.courseStudyController, "_uiState").get(app.courseStudyController) as MutableStateFlow<CourseStudyUiState>
        val oldDrafts = draftFlow.value
        val oldStudy = studyFlow.value
        val apiField = field(controller, "api")
        val readerField = field(controller, "pageReader")
        val oldApi = apiField.get(controller)
        val oldReader = readerField.get(controller)
        val loads = AtomicInteger()
        val destroyed = AtomicInteger()
        apiField.set(controller, AiAnswerService(http))
        readerField.set(controller, AiQuestionPageReader(app, app.appState, controller::decodeQuestions) {
            object : WebView(app) {
                override fun loadUrl(url: String) {
                    assertEquals(this@AiFollowStudyTest.url, url)
                    loadDataWithBaseURL(url, page(loads.incrementAndGet()), "text/html", "UTF-8", null)
                }
                override fun destroy() { destroyed.incrementAndGet(); super.destroy() }
            }
        })
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity {
                    draftFlow.value = emptyMap()
                    studyFlow.value = CourseStudyUiState()
                    controller.save(AiConfig("https://ai.example/v1", "fixture-key", "fixture-model"))
                }
                block(scenario, loads)
            }
            waitUntil { loads.get() == destroyed.get() }
        } finally {
            instrumentation.runOnMainSync {
                controller.stopFollowing()
                controller.cancel(url)
                controller.save(originalConfig)
                draftFlow.value = oldDrafts
                studyFlow.value = oldStudy
            }
            apiField.set(controller, oldApi)
            readerField.set(controller, oldReader)
        }
    }

    @Test fun enableDuringWatchingShowsProgressWithoutOpeningQuestionsAndCanStopResume() {
        val secondStarted = CountDownLatch(1)
        val releaseSecond = CountDownLatch(1)
        val (http, calls) = http { n, chain ->
            if (n == 2) { secondStarted.countDown(); check(releaseSecond.await(40, TimeUnit.SECONDS)) }
            reply(chain)
        }
        try {
            withFixture(http) { scenario, loads ->
                @Suppress("UNCHECKED_CAST")
                val state = field(app.courseStudyController, "_uiState").get(app.courseStudyController) as MutableStateFlow<CourseStudyUiState>
                val displayState = AndroidAppState(object : PersistenceStore {
                    override suspend fun load() = ChaoxingAppStateSnapshot()
                    override suspend fun save(snapshot: ChaoxingAppStateSnapshot) = Unit
                    override suspend fun archiveAndReset(): File = error("Unexpected reset")
                }, appScope = app.applicationScope)
                @Suppress("UNCHECKED_CAST")
                val displayFlow = field(displayState, "_uiState").get(displayState) as MutableStateFlow<AppUiState>
                scenario.onActivity { activity ->
                    displayFlow.value = AppUiState(courses = listOf(course))
                    state.value = CourseStudyUiState(isWatching = true,
                        chaptersByCourse = mapOf(course.id to ChaoxingCourseChaptersResult(23, emptyList())),
                        activeWorkers = listOf(AndroidBatchWatchWorker("video-fixture", course.id, course.courseName,
                            "chapter", "5.4 树和森林", "5.4树和森林.mp4", 276, 120, 134, 2.0, false, 53, "播放中")),
                        contentByChapterKey = mapOf("chapter" to ChaoxingChapterContent(videos = emptyList(), otherAttachments = listOf(attachment))))
                    activity.setContent { CaochaoxingTheme {
                        CourseDetailScreen(displayState, course.id, onBack = {}, onActivityClick = {},
                            courseStudyController = app.courseStudyController, initialSubTab = COURSE_SUBTAB_STUDY)
                    } }
                }
                waitUntil { find("随看课生成答案") != null }
                val labelBounds = android.graphics.Rect().also { checkNotNull(find("随看课生成答案")).getBoundsInScreen(it) }
                automation.executeShellCommand("input tap 950 ${labelBounds.centerY()}").use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
                assertTrue(secondStarted.await(12, TimeUnit.SECONDS))
                // Scroll the actual course-detail list to the shared video/AI section.
                repeat(3) {
                    if (find("已处理 1/3 题") == null || find("5.4树和森林.mp4") == null) {
                        automation.executeShellCommand("input swipe 500 1800 500 1150 400").close()
                        SystemClock.sleep(500)
                    }
                }
                waitUntil { find("已处理 1/3 题") != null }
                assertNotNull(find("进行中的任务"))
                assertNotNull(find("1 视频 / 1 AI"))
                assertNotNull(find("5.4树和森林.mp4"))
                val progress = nodes(automation.rootInActiveWindow).mapNotNull { it.rangeInfo }.firstOrNull()
                assertNotNull(progress)
                assertEquals(1f / 3f, progress!!.current, 0.01f)
                assertNull(find("建议答案"))
                assertFalse(nodes(automation.rootInActiveWindow).any { it.text?.toString()?.contains("测试题干") == true || it.className == "android.webkit.WebView" })
                automation.waitForIdle(300, 3000)
                val screenshot = checkNotNull(automation.takeScreenshot())
                File(app.cacheDir, "ai-follow-progress.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
                screenshot.recycle()
                instrumentation.runOnMainSync { state.value = state.value.copy(activeWorkers = emptyList(), isWatching = false) }
                waitUntil { find("0 视频 / 1 AI") != null && find("已处理 1/3 题") != null }
                click("停止生成")
                waitUntil { controller.drafts.value[url]?.message == "已停止" }
                assertEquals(1, controller.drafts.value.getValue(url).answers.size)
                instrumentation.runOnMainSync { controller.resumeFollowing(course.id) }
                assertEquals(2, calls.get())
                releaseSecond.countDown()
                click("继续生成")
                waitUntil { controller.drafts.value[url]?.answers?.size == 3 && controller.drafts.value[url]?.running == false }
                assertEquals(1, loads.get())
                assertEquals(4, calls.get())
                assertEquals(3, controller.drafts.value.getValue(url).processedCount)
                assertEquals(3, controller.drafts.value.getValue(url).targetCount)
            }
        } finally { releaseSecond.countDown(); http.dispatcher.executorService.shutdown() }
    }

    @Test fun videoCompletionWhileReadingSchedulesOneBackgroundReread() {
        val (http, calls) = http()
        try {
            withFixture(http, page = { if (it == 1) "<p>请先完成视频学习</p>" else html }) { _, loads ->
                instrumentation.runOnMainSync {
                    controller.save(controller.config.value.copy(followStudy = true))
                    controller.enqueue(attachment)
                }
                waitUntil { loads.get() == 1 }
                instrumentation.runOnMainSync {
                    controller.enqueue(attachment, retryAfterVideo = true)
                    controller.enqueue(attachment, retryAfterVideo = true)
                }
                waitUntil { controller.drafts.value[url]?.answers?.size == 3 && controller.drafts.value[url]?.running == false }
                assertEquals(2, loads.get())
                assertEquals(3, calls.get())
                assertEquals(course.id, controller.drafts.value.getValue(url).courseKey)
            }
        } finally { http.dispatcher.executorService.shutdown() }
    }

    @Test fun savingConfigurationResumesBlockedTaskAndOtherCoursesStaySeparate() {
        val (http, calls) = http()
        try {
            withFixture(http) { _, loads ->
                instrumentation.runOnMainSync {
                    controller.save(AiConfig(followStudy = true))
                    controller.enqueue(attachment)
                }
                assertEquals(0, loads.get())
                assertTrue(controller.drafts.value.getValue(url).message.contains("请先配置"))
                instrumentation.runOnMainSync {
                    controller.save(AiConfig("https://ai.example/v1", "fixture-key", "fixture-model", followStudy = true))
                    controller.resumeFollowing("another-course")
                }
                assertEquals(0, loads.get())
                instrumentation.runOnMainSync { controller.resumeFollowing(course.id) }
                waitUntil { controller.drafts.value[url]?.answers?.size == 3 && controller.drafts.value[url]?.running == false }
                assertEquals(1, loads.get())
                assertEquals(3, calls.get())
            }
        } finally { http.dispatcher.executorService.shutdown() }
    }

    @Test fun pageHttpFailureIsReportedWithoutWaitingForReadTimeout() {
        val destroyed = AtomicInteger()
        val reader = AiQuestionPageReader(app, app.appState, controller::decodeQuestions) {
            object : WebView(app) {
                override fun loadUrl(url: String) {
                    val request = object : android.webkit.WebResourceRequest {
                        override fun getUrl() = android.net.Uri.parse(url)
                        override fun isForMainFrame() = true
                        override fun isRedirect() = false
                        override fun hasGesture() = false
                        override fun getMethod() = "GET"
                        override fun getRequestHeaders() = emptyMap<String, String>()
                    }
                    webViewClient.onReceivedHttpError(this, request, android.webkit.WebResourceResponse("text/html", "UTF-8", 503, "Unavailable", emptyMap(), "".byteInputStream()))
                }
                override fun destroy() { destroyed.incrementAndGet(); super.destroy() }
            }
        }
        val error = runBlocking { kotlinx.coroutines.withTimeout(3000) { runCatching { reader.fromUrl(url) }.exceptionOrNull() } }
        assertTrue(error?.message?.contains("HTTP 503") == true)
        assertEquals(1, destroyed.get())
    }
}
