package com.caochaoxing.android.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.caochaoxing.android.R
import com.caochaoxing.android.state.WelcomeReminder
import com.caochaoxing.android.ui.components.CxPrimaryButton
import com.caochaoxing.android.ui.theme.CxPalette

internal const val APP_MANUAL_URL = "https://blog.0913000.xyz/posts/caochaoxing-android-manual/"

@Composable
internal fun WelcomeDialogHost(reminder: WelcomeReminder, content: @Composable () -> Unit) {
    if (reminder.dismissed) {
        content()
        return
    }
    val context = LocalContext.current
    var suppress by rememberSaveable { mutableStateOf(false) }
    var linkError by rememberSaveable { mutableStateOf<String?>(null) }
    Dialog(
        onDismissRequest = { reminder.dismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !reminder.saving,
            dismissOnClickOutside = !reminder.saving,
        ),
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = CxPalette.surface,
        ) {
            Column(Modifier.padding(24.dp)) {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Image(
                        painterResource(R.drawable.ic_launcher_foreground), null,
                        Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)),
                    )
                    Text(
                        "欢迎使用 Caochaoxing", fontSize = 22.sp, lineHeight = 28.sp,
                        fontWeight = FontWeight.Bold, color = CxPalette.ink,
                    )
                    WelcomeFeature(Icons.AutoMirrored.Outlined.Assignment, "课程与待办", "集中查看课程、作业和考试。")
                    WelcomeFeature(Icons.Outlined.AutoAwesome, "AI 答题", "生成答案与解析，支持编辑和回填。")
                    WelcomeFeature(Icons.Outlined.PlayCircleOutline, "刷课系统", "查看章节任务与学习进度。")
                    WelcomeFeature(Icons.Outlined.QrCodeScanner, "签到系统", "查看课堂活动，选择对应签到方式。")
                    Column {
                        Text(
                            "如需更详细的使用说明，请访问博客，查看",
                            fontSize = 14.sp, lineHeight = 21.sp, color = CxPalette.inkSecondary,
                        )
                        Text(
                            "《Caochaoxing Android 使用说明》。",
                            fontSize = 14.sp, lineHeight = 21.sp, color = CxPalette.accent,
                            textDecoration = TextDecoration.Underline,
                            modifier = Modifier.clickable(role = Role.Button, onClickLabel = "打开使用说明") {
                                linkError = null
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(APP_MANUAL_URL)))
                                } catch (_: Exception) {
                                    linkError = "无法打开浏览器，请访问 blog.0913000.xyz 查看使用说明"
                                }
                            }.padding(vertical = 8.dp),
                        )
                    }
                }
                (reminder.error ?: linkError)?.let {
                    Text(it, fontSize = 14.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.error)
                }
                Row(
                    Modifier.fillMaxWidth().toggleable(
                        value = suppress, enabled = !reminder.saving, role = Role.Checkbox,
                        onValueChange = { suppress = it },
                    ).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = suppress, onCheckedChange = null, enabled = !reminder.saving,
                        modifier = Modifier.size(48.dp))
                    Text("以后不再提醒", fontSize = 14.sp, color = CxPalette.inkSecondary)
                }
                CxPrimaryButton(
                    onClick = { reminder.dismiss(suppress) }, enabled = !reminder.saving,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (reminder.saving) "保存中…" else "开始使用", fontSize = 16.sp)
                }
            }
        }
    }
}

@Composable
private fun WelcomeFeature(icon: ImageVector, title: String, description: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = CxPalette.accent, modifier = Modifier.padding(top = 2.dp).size(22.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = CxPalette.ink)
            Text(description, fontSize = 14.sp, lineHeight = 21.sp, color = CxPalette.inkSecondary)
        }
    }
}
