package com.caochaoxing.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.caochaoxing.android.ui.theme.CxPalette
import com.caochaoxing.core.crypto.LatLon
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocationMapDialog(initial: LatLon?, onDismiss: () -> Unit, onConfirm: (LatLon) -> Unit) {
    var latitude by rememberSaveable { mutableStateOf(initial?.latitude) }
    var longitude by rememberSaveable { mutableStateOf(initial?.longitude) }
    val map = rememberLocationMap(centerSelection = true) { lat, lon -> latitude = lat; longitude = lon }
    LaunchedEffect(map.ready) {
        val lat = latitude
        val lon = longitude
        if (lat != null && lon != null) map.setMarker(LatLon(lat, lon), "选定位置")
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Scaffold(
            modifier = locationDialogModifier(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            containerColor = CxPalette.canvas,
            topBar = {
                TopAppBar(
                    title = { Text("地图选点") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回地点表单") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = CxPalette.canvas),
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("滑动地图，将中心标记移到目标地点", fontSize = 14.sp, color = CxPalette.inkSecondary)
                LocationMap(map, Modifier.fillMaxWidth().weight(1f))
                Text(
                    if (latitude == null || longitude == null) "拖动或点击地图选择位置"
                    else String.format(Locale.US, "WGS-84 %.6f, %.6f", latitude, longitude),
                    fontSize = 14.sp, color = CxPalette.inkSecondary,
                )
                CxPrimaryButton(
                    onClick = { onConfirm(LatLon(latitude!!, longitude!!)) },
                    enabled = latitude != null && longitude != null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("使用此位置", fontSize = 16.sp) }
            }
        }
    }
}

@Composable
internal fun locationDialogModifier(): Modifier {
    val window = (LocalView.current.parent as DialogWindowProvider).window
    SideEffect { window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT) }
    val view = LocalView.current
    val density = LocalDensity.current
    var visibleHeight by remember { mutableIntStateOf(0) }
    DisposableEffect(view) {
        val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            val frame = android.graphics.Rect()
            val position = IntArray(2)
            view.getWindowVisibleDisplayFrame(frame)
            view.getLocationOnScreen(position)
            visibleHeight = (frame.bottom - position[1]).coerceAtLeast(0)
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        onDispose { view.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
    }
    return Modifier.fillMaxWidth().then(
        if (visibleHeight > 0) Modifier.height(with(density) { visibleHeight.toDp() }) else Modifier.fillMaxHeight(),
    ).safeDrawingPadding()
}
