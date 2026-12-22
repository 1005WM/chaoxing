// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (c) 2026 Pybsama.

package com.caochaoxing.android

import android.graphics.Bitmap
import android.os.SystemClock
import android.os.ParcelFileDescriptor
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.caochaoxing.android.ui.screens.AssessmentWebScreen
import com.caochaoxing.android.ui.screens.desktopAssessmentCourseFallback
import com.caochaoxing.android.ui.screens.desktopAssessmentFallbackUrl
import com.caochaoxing.core.model.ChaoxingAssessmentItem
import com.caochaoxing.core.model.ChaoxingAssessmentKind
import com.caochaoxing.android.ui.theme.CaochaoxingTheme
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssessmentWebNavigationTest {
    @Test
    fun desktopListRejectsMobileNavigationAndRecoversFromBlankPage() = checkHomeworkNavigation(opensDetail = false)

    @Test
    fun desktopDetailFallsBackToTheSameMobileAssignment() = checkHomeworkNavigation(opensDetail = true)

    @Test
    fun mobileExamIdentitySurvivesPopupRefreshAndDesktopSwitch() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as CaochaoxingApp
        assumeTrue(app.appState.uiState.value.accounts.isEmpty())
        val automation = instrumentation.uiAutomation
        val mobile = "https://mooc1-api.chaoxing.com/exam-ans/exam/phone/task-exam?taskrefId=9&courseId=3&classId=2&cpi=7&enc=fixture"
        val item = ChaoxingAssessmentItem(ChaoxingAssessmentKind.EXAM, "考试入口回归", statusText = "未参加", courseId = 3, classId = 2, taskUrl = mobile)
        val desktop = checkNotNull(desktopAssessmentFallbackUrl(item, null))
        val preview = "$mobile&view=preview"
        val exams = "https://mooc1.chaoxing.com/exam-ans/exam/test?courseId=3&classId=2&cpi=7"
        val paper = "https://mooc1.chaoxing.com/exam-ans/exam/test/reVersionTestStartNew?taskrefId=9&enc=fixture"
        val popupAgents = CopyOnWriteArrayList<String>()
        val ready = ArrayBlockingQueue<WebView>(1)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun installPages(view: WebView) {
                val original = view.webViewClient
                view.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = original.shouldOverrideUrlLoading(view, request)
                    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = original.onPageStarted(view, url, favicon)
                    override fun onPageCommitVisible(view: WebView, url: String) = original.onPageCommitVisible(view, url)
                    override fun onPageFinished(view: WebView, url: String) = original.onPageFinished(view, url)
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) = original.onReceivedError(view, request, error)
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                        val agent = request.requestHeaders.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value.orEmpty()
                        val mobileAgent = agent.contains("ChaoXingStudy_")
                        val body = when (request.url.toString()) {
                            mobile -> if (mobileAgent) fixture("模拟手机考试入口", "考试入口回归", "<button id='preview' onclick=\"window.open('$preview','_blank')\">打开考试说明</button>")
                                else fixture("只允许手机学习通APP考试", "", "")
                            preview -> if (mobileAgent) fixture("模拟手机考试说明", "考试入口回归", "<p>仅检查导航，不开始真实考试</p>")
                                else fixture("手机身份丢失", "", "")
                            desktop -> fixture("模拟电脑版课程", "考试入口回归", """
                                <a title="作业" data-url="wrong" href="https://mooc1.chaoxing.com/work/list">作业</a>
                                <script>
                                setTimeout(function() {
                                  var tab = document.createElement("button");
                                  tab.title = "考试";
                                  tab.dataset.url = "$exams";
                                  tab.onclick = function() {
                                    document.querySelector("h1").textContent = "模拟电脑版考试列表";
                                    tab.outerHTML = '<a id="paper" href="$paper">查看考试说明</a>';
                                  };
                                  document.body.appendChild(tab);
                                }, 750);
                                </script>
                            """)
                            paper -> fixture("模拟电脑版考试说明", "考试入口回归", "<p>同一份考试的电脑版入口</p>")
                            else -> fixture("错误的入口", "", "")
                        }
                        return WebResourceResponse("text/html", "UTF-8", body.byteInputStream())
                    }
                }
            }
            scenario.onActivity { activity ->
                val decor = activity.window.decorView
                decor.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        val web = decor.findWebView() ?: return
                        decor.viewTreeObserver.removeOnGlobalLayoutListener(this)
                        web.stopLoading()
                        installPages(web)
                        val original = checkNotNull(web.webChromeClient)
                        web.webChromeClient = object : WebChromeClient() {
                            override fun onCreateWindow(view: WebView, dialog: Boolean, gesture: Boolean, result: Message): Boolean {
                                val created = original.onCreateWindow(view, dialog, gesture, result)
                                (result.obj as? WebView.WebViewTransport)?.webView?.let { child ->
                                    popupAgents += child.settings.userAgentString
                                    installPages(child)
                                }
                                return created
                            }
                        }
                        web.loadUrl(mobile)
                        ready.offer(web)
                    }
                })
                activity.setContent { CaochaoxingTheme { AssessmentWebScreen(app.appState, desktop, mobile, item.title, onBack = {}) } }
            }
            val web = checkNotNull(ready.poll(10, TimeUnit.SECONDS))
            fun evaluate(script: String): String? {
                val result = ArrayBlockingQueue<String>(1)
                scenario.onActivity { web.evaluateJavascript(script) { result.offer(it ?: "null") } }
                return result.poll(4, TimeUnit.SECONDS)
            }
            fun waitFor(script: String) {
                val end = SystemClock.uptimeMillis() + 12_000
                while (evaluate(script) != "true") {
                    check(SystemClock.uptimeMillis() < end) { "Exam page not ready: $script / ${evaluate("document.body.innerText")}" }
                    SystemClock.sleep(100)
                }
            }
            fun click(description: String) {
                var target = checkNotNull(automation.rootInActiveWindow.findDescription(description)) { "Missing $description" }
                while (!target.isClickable) target = checkNotNull(target.parent)
                assertTrue(target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }
            fun capture(name: String) {
                if (InstrumentationRegistry.getArguments().getString("capture") != "true") return
                automation.waitForIdle(300, 3000)
                val bitmap = checkNotNull(automation.takeScreenshot())
                File(app.cacheDir, "assessment-exam-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
            waitFor("document.querySelector('h1')?.textContent === '模拟手机考试入口' && navigator.userAgent.includes('ChaoXingStudy_')")
            capture("mobile")
            evaluate("document.getElementById('preview').click()")
            waitFor("document.querySelector('h1')?.textContent === '模拟手机考试说明'")
            assertTrue(popupAgents.isNotEmpty() && popupAgents.all { it.contains("ChaoXingStudy_") })
            click("刷新页面")
            waitFor("location.href === '$preview' && document.querySelector('h1')?.textContent === '模拟手机考试说明'")
            click("切换到电脑版")
            waitFor("document.querySelector('h1')?.textContent === '模拟电脑版考试列表' && navigator.userAgent.includes('Windows NT') && !navigator.userAgent.includes('ChaoXingStudy_')")
            capture("desktop")
            evaluate("document.querySelector('h1').textContent = '刷新前'")
            click("刷新页面")
            waitFor("document.querySelector('h1')?.textContent === '模拟电脑版考试列表'")
            evaluate("document.getElementById('paper').click()")
            waitFor("location.href === '$paper' && document.querySelector('h1')?.textContent === '模拟电脑版考试说明'")
            click("切换到手机版")
            waitFor("location.href === '$mobile' && document.querySelector('h1')?.textContent === '模拟手机考试入口' && navigator.userAgent.includes('ChaoXingStudy_')")
        }
    }

    @Test
    fun courseEntryOpensHomeworkInsteadOfTasksByDefaultAndAfterSwitch() =
        checkHomeworkNavigation(opensDetail = false, startsAtCourse = true)

    private fun checkHomeworkNavigation(opensDetail: Boolean, startsAtCourse: Boolean = false) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val capture = InstrumentationRegistry.getArguments().getString("capture") == "true"
        val app = instrumentation.targetContext.applicationContext as CaochaoxingApp
        assumeTrue(app.appState.uiState.value.accounts.isEmpty())
        val desktopPath = if (opensDetail) "task" else "list"
        val desktop = "https://fixture.chaoxing.com/mooc-ans/mooc2/work/$desktopPath?courseId=3&classId=2&cpi=7&workId=9"
        val mobile = "https://fixture.chaoxing.com/work/phone/task-work?workId=9"
        val blank = "https://fixture.chaoxing.com/mooc-ans/mooc2/work/task?workId=10"
        val course = desktopAssessmentCourseFallback(desktop)
        val entry = if (startsAtCourse) checkNotNull(course) else desktop
        val chapters = "https://fixture.chaoxing.com/mooc-ans/mycourse/studentstudy?chapterId=11"
        val list = "https://mooc1.chaoxing.com/mooc2/work/list?enc=fixture-list"
        val automation = instrumentation.uiAutomation
        val ready = ArrayBlockingQueue<WebView>(1)
        val listLoads = AtomicInteger()
        val failNetwork = AtomicBoolean(false)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val decor = activity.window.decorView
                decor.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        val web = decor.findWebView() ?: return
                        decor.viewTreeObserver.removeOnGlobalLayoutListener(this)
                        val original = web.webViewClient
                        web.stopLoading()
                        web.webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                original.shouldOverrideUrlLoading(view, request)

                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) =
                                original.onPageStarted(view, url, favicon)

                            override fun onPageFinished(view: WebView, url: String) =
                                original.onPageFinished(view, url)

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) =
                                original.onReceivedError(view, request, error)

                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                if (request.url.toString() == list) listLoads.incrementAndGet()
                                if (failNetwork.get()) return null
                                val page = when (request.url.toString()) {
                                    desktop -> fixture(
                                        "模拟电脑版作业",
                                        "第 3 章 软件测试",
                                        "<a id='mobile' href='$mobile'>模拟跳到手机版</a><br>" +
                                            "<a id='blank' href='$blank'>模拟白屏</a>",
                                    )
                                    blank -> "<!doctype html><img width='20' height='20' src='data:image/svg+xml," +
                                        "%3Csvg xmlns=%22http://www.w3.org/2000/svg%22%3E%3C/svg%3E'>"
                                    course -> fixture(
                                        "模拟电脑版课程",
                                        "第 3 章 软件测试",
                                        """
                                        <nav><a class="active">任务</a><a data-url="$list"> 作业 </a></nav>
                                        <div>任务页面</div>
                                        """,
                                    )
                                    list -> fixture(
                                        "模拟电脑版作业列表",
                                        "第 3 章 软件测试",
                                        "<style>html,body{height:100%;overflow-y:hidden!important}</style>" +
                                            (1..24).joinToString("") { "<p style='padding:20px;background:#f1f5f9'>作业项目 $it</p>" },
                                    )
                                    chapters -> error("作业页跳到了章节")
                                    mobile -> fixture("模拟手机版作业", "第 3 章 软件测试", "<p>已手动切换到手机版</p>")
                                    else -> ""
                                }
                                return WebResourceResponse("text/html", "UTF-8", page.byteInputStream())
                            }
                        }
                        web.loadUrl(entry)
                        ready.offer(web)
                    }
                })
                activity.setContent {
                    CaochaoxingTheme {
                        AssessmentWebScreen(app.appState, entry, mobile, "第 3 章 软件测试", onBack = {})
                    }
                }
            }

            val web = checkNotNull(ready.poll(10, TimeUnit.SECONDS)) { "WebView did not attach" }
            fun evaluate(script: String): String? {
                val result = ArrayBlockingQueue<String>(1)
                scenario.onActivity { web.evaluateJavascript(script) { result.offer(it ?: "null") } }
                return result.poll(4, TimeUnit.SECONDS)
            }
            fun waitFor(condition: String, message: String) {
                val deadline = SystemClock.uptimeMillis() + 12_000
                while (evaluate(condition) != "true") {
                    check(SystemClock.uptimeMillis() < deadline) { message }
                    SystemClock.sleep(100)
                }
            }
            fun capturePage(name: String) {
                if (!capture) return
                automation.waitForIdle(400, 5000)
                val bitmap = checkNotNull(automation.takeScreenshot())
                File(app.cacheDir, "assessment-$name.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            }
            fun checkPage(heading: String, agent: String) {
                val condition = "document.querySelector('h1')?.textContent === '$heading' && navigator.userAgent.includes('$agent')"
                waitFor(condition, "Page not shown: $heading")
            }
            fun switchTo(description: String) {
                val deadline = SystemClock.uptimeMillis() + 4000
                var node = automation.rootInActiveWindow.findDescription(description)
                while (node == null && SystemClock.uptimeMillis() < deadline) {
                    SystemClock.sleep(100)
                    node = automation.rootInActiveWindow.findDescription(description)
                }
                var switch = checkNotNull(node) { "Missing $description" }
                while (!switch.isClickable) switch = checkNotNull(switch.parent)
                assertTrue(switch.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }

            if (startsAtCourse) {
                checkPage("模拟电脑版作业列表", "Windows NT")
                switchTo("切换到手机版")
                checkPage("模拟手机版作业", "Android")
                switchTo("切换到电脑版")
                checkPage("模拟电脑版作业列表", "Windows NT")
                assertTrue(evaluate("location.href === '$list'") == "true")
                return@use
            }
            checkPage("模拟电脑版作业", "Windows NT")
            evaluate("document.getElementById('blank').click()")
            if (opensDetail) {
                checkPage("模拟手机版作业", "Android")
                switchTo("切换到电脑版")
                checkPage("模拟电脑版作业", "Windows NT")
                evaluate("location.href = '$chapters'")
                checkPage("模拟手机版作业", "Android")
                assertTrue(evaluate("location.href === '$mobile'") == "true")
                return@use
            }
            checkPage("模拟电脑版作业列表", "Windows NT")
            waitFor("getComputedStyle(document.documentElement).overflowY === 'auto'", "Desktop page still blocks scrolling")
            capturePage("recovered")
            var swipe = ""
            scenario.onActivity {
                val location = IntArray(2)
                web.getLocationOnScreen(location)
                val x = location[0] + web.width / 2
                swipe = "input swipe $x ${location[1] + web.height * 3 / 4} $x ${location[1] + web.height / 4} 400"
            }
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(swipe)).use { it.readBytes() }
            waitFor("window.scrollY > 100 || document.body.scrollTop > 100", "A finger swipe did not scroll the desktop page")
            capturePage("scrolled")

            switchTo("切换到手机版")
            checkPage("模拟手机版作业", "Android")
            switchTo("切换到电脑版")
            checkPage("模拟电脑版作业", "Windows NT")
            evaluate("document.getElementById('mobile').click()")
            checkPage("模拟电脑版作业列表", "Windows NT")

            // 模拟页面仍在加载。刷新按钮应保持可点击，并重载当前列表。
            val loadingCount = listLoads.get()
            scenario.onActivity { web.webViewClient.onPageStarted(web, list, null) }
            switchTo("刷新页面")
            waitFor("location.href === '$list' && document.querySelector('h1')?.textContent === '模拟电脑版作业列表'",
                "Refreshing while loading left the current page")
            val loadingDeadline = SystemClock.uptimeMillis() + 5000
            while (listLoads.get() <= loadingCount && SystemClock.uptimeMillis() < loadingDeadline) SystemClock.sleep(100)
            assertTrue("Loading page did not reload", listLoads.get() > loadingCount)

            // 当前列表发生网络错误时，重试应停留在此页，不回到初始作业入口。
            scenario.onActivity {
                failNetwork.set(true)
                web.settings.blockNetworkLoads = true
                web.loadUrl(list)
            }
            val noticeDeadline = SystemClock.uptimeMillis() + 5000
            while (automation.rootInActiveWindow.findDescription("网页加载失败") == null &&
                SystemClock.uptimeMillis() < noticeDeadline
            ) SystemClock.sleep(100)
            assertTrue(automation.rootInActiveWindow.findDescription("网页加载失败") != null)
            val errorCount = listLoads.get()
            scenario.onActivity {
                failNetwork.set(false)
                web.settings.blockNetworkLoads = false
            }
            automation.waitForIdle(350, 5000)
            switchTo("刷新页面")
            val errorDeadline = SystemClock.uptimeMillis() + 5000
            while (listLoads.get() <= errorCount && SystemClock.uptimeMillis() < errorDeadline) SystemClock.sleep(100)
            assertTrue("Failed page did not reload its current URL", listLoads.get() > errorCount)
            checkPage("模拟电脑版作业列表", "Windows NT")
            assertTrue(evaluate("location.href === '$list'") == "true")
            capturePage("refreshed")
        }
    }

    private fun View.findWebView(): WebView? {
        if (this is WebView) return this
        if (this is ViewGroup) {
            for (index in 0 until childCount) getChildAt(index).findWebView()?.let { return it }
        }
        return null
    }

    private fun AccessibilityNodeInfo?.findDescription(text: String): AccessibilityNodeInfo? {
        if (this == null) return null
        if (contentDescription?.toString() == text || this.text?.toString() == text) return this
        for (index in 0 until childCount) getChild(index).findDescription(text)?.let { return it }
        return null
    }

    private fun fixture(heading: String, title: String, body: String): String = """
        <!doctype html><html lang="zh"><meta name="viewport" content="width=device-width,initial-scale=1">
        <meta charset="utf-8"><style>
        body{font:16px system-ui,sans-serif;margin:0;background:#f1f5f9;color:#14213d}
        main{max-width:800px;margin:24px auto;padding:24px;background:#fff}
        h1{margin:0 0 20px;font-size:25px} a{color:#2259ba}
        </style><main><h1>$heading</h1><h2>$title</h2>$body</main></html>
    """.trimIndent()
}
