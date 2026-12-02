package com.caochaoxing.android.state

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 由 Application 持有，本次启动关闭后不因页面或 Activity 重建而再次提醒。 */
internal class WelcomeReminder(
    private val preferences: SharedPreferences,
    private val scope: CoroutineScope,
) {
    var dismissed by mutableStateOf(preferences.getBoolean("suppressed", false))
        private set
    var saving by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun dismiss(suppress: Boolean = false) {
        if (saving || dismissed) return
        if (!suppress) {
            dismissed = true
            return
        }
        saving = true
        error = null
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { preferences.edit().putBoolean("suppressed", true).commit() }.getOrDefault(false)
            }
            saving = false
            if (saved) dismissed = true else error = "保存失败，请重试"
        }
    }
}
