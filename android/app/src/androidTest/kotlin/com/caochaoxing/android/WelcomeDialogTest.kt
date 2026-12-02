package com.caochaoxing.android

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.caochaoxing.android.state.WelcomeReminder
import com.caochaoxing.android.ui.screens.WelcomeDialogHost
import com.caochaoxing.android.ui.theme.CaochaoxingTheme
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WelcomeDialogTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val automation = instrumentation.uiAutomation
    private val preferences = context.getSharedPreferences("welcome-test", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val title = "欢迎使用 Caochaoxing"
    private val afterWelcome = "欢迎关闭后的更新入口"

    @Before fun reset() { assertTrue(preferences.edit().clear().commit()) }
    @After fun cleanup() {
        scope.cancel()
        preferences.edit().clear().commit()
    }

    private fun nodes(node: AccessibilityNodeInfo?): Sequence<AccessibilityNodeInfo> = sequence {
        if (node != null) {
            yield(node)
            for (index in 0 until node.childCount) yieldAll(nodes(node.getChild(index)))
        }
    }
    private fun find(text: String) = nodes(automation.rootInActiveWindow).firstOrNull {
        it.text?.toString() == text || it.contentDescription?.toString() == text
    }
    private fun waitFor(text: String): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            find(text)?.let { return it }
            SystemClock.sleep(100)
        }
        error("Missing welcome UI: $text")
    }
    private fun click(text: String) {
        val target = generateSequence(waitFor(text)) { it.parent }.first { it.isClickable }
        assertTrue(target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        automation.waitForIdle(250, 5000)
    }
    private fun checked(): Boolean = generateSequence(waitFor("以后不再提醒")) { it.parent }
        .first { it.isCheckable }.isChecked
    private fun waitChecked() {
        val deadline = SystemClock.uptimeMillis() + 5000
        while (!checked() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
        assertTrue(checked())
    }

    private fun withHost(reminder: WelcomeReminder, dark: Boolean = false, block: (ActivityScenario<MainActivity>) -> Unit) {
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is MainActivity && stage == Stage.CREATED) {
                activity.setContent {
                    CaochaoxingTheme(darkTheme = dark) {
                        Surface(Modifier.fillMaxSize()) {
                            Box {
                                Text("课程与待办")
                                WelcomeDialogHost(reminder) { Text(afterWelcome) }
                            }
                        }
                    }
                }
            }
        }
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        instrumentation.runOnMainSync { monitor.addLifecycleCallback(callback) }
        try { ActivityScenario.launch(MainActivity::class.java).use(block) }
        finally { instrumentation.runOnMainSync { monitor.removeLifecycleCallback(callback) } }
    }
    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("capture") != "true") return
        SystemClock.sleep(300)
        val bitmap = checkNotNull(automation.takeScreenshot())
        File(context.cacheDir, "welcome-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    @Test fun uncheckedOnlyDismissesThisProcessAndSurvivesRecreation() {
        val reminder = WelcomeReminder(preferences, scope)
        withHost(reminder) { scenario ->
            waitFor(title)
            assertNull(find(afterWelcome))
            assertFalse(checked())
            capture("light")
            click("开始使用")
            waitFor(afterWelcome)
            scenario.recreate()
            waitFor(afterWelcome)
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitFor(afterWelcome)
            assertNull(find(title))
            assertFalse(preferences.getBoolean("suppressed", false))
        }
        assertFalse(WelcomeReminder(preferences, scope).dismissed)
    }

    @Test fun checkedConfirmationIsRememberedByNextProcess() {
        withHost(WelcomeReminder(preferences, scope)) { scenario ->
            click("以后不再提醒")
            waitChecked()
            scenario.recreate()
            waitFor(title)
            assertTrue(checked())
            click("开始使用")
            waitFor(afterWelcome)
            assertTrue(preferences.getBoolean("suppressed", false))
        }
        withHost(WelcomeReminder(preferences, scope)) {
            waitFor(afterWelcome)
            assertNull(find(title))
        }
    }

    @Test fun backDoesNotSavePendingCheckbox() {
        withHost(WelcomeReminder(preferences, scope)) {
            click("以后不再提醒")
            waitChecked()
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            waitFor(afterWelcome)
            assertFalse(preferences.getBoolean("suppressed", false))
        }
        assertFalse(WelcomeReminder(preferences, scope).dismissed)
    }

    @Test fun outsideTapDoesNotSavePendingCheckbox() {
        withHost(WelcomeReminder(preferences, scope)) {
            click("以后不再提醒")
            waitChecked()
            val time = SystemClock.uptimeMillis()
            listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
                val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, 5f, 500f, 0)
                try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
            }
            waitFor(afterWelcome)
            assertFalse(preferences.getBoolean("suppressed", false))
        }
        assertFalse(WelcomeReminder(preferences, scope).dismissed)
    }

    @Test fun manualUsesExternalBrowserAndRetainsPendingSelection() {
        val filter = IntentFilter(Intent.ACTION_VIEW).apply {
            addDataScheme("https")
            addDataAuthority("blog.0913000.xyz", null)
            addDataPath("/posts/caochaoxing-android-manual/", android.os.PatternMatcher.PATTERN_LITERAL)
        }
        val monitor = instrumentation.addMonitor(filter, null, true)
        try {
            withHost(WelcomeReminder(preferences, scope)) { scenario ->
                click("以后不再提醒")
                waitChecked()
                click("《Caochaoxing Android 使用说明》。")
                assertEquals(1, monitor.hits)
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                waitFor(title)
                assertTrue(checked())
                assertFalse(preferences.getBoolean("suppressed", false))
            }
        } finally { instrumentation.removeMonitor(monitor) }
    }

    @Test fun failedSaveKeepsDialogAndAllowsRetry() {
        var failing = true
        val unreliable = object : SharedPreferences by preferences {
            override fun edit(): SharedPreferences.Editor {
                val editor = preferences.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
                        editor.putBoolean(key, value)
                        return this
                    }
                    override fun commit() = if (failing) false else editor.commit()
                }
            }
        }
        withHost(WelcomeReminder(unreliable, scope)) {
            click("以后不再提醒")
            waitChecked()
            click("开始使用")
            waitFor("保存失败，请重试")
            assertNull(find(afterWelcome))
            failing = false
            click("开始使用")
            waitFor(afterWelcome)
            assertTrue(preferences.getBoolean("suppressed", false))
        }
    }

    @Test fun darkThemeKeepsPrimaryActionVisible() {
        withHost(WelcomeReminder(preferences, scope), dark = true) {
            waitFor(title)
            assertTrue(waitFor("开始使用").isVisibleToUser)
            capture("dark")
        }
    }
}
