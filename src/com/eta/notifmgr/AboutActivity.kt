package com.eta.notifmgr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 关于页（Compose Material 3 试点）。
 * 内容与排版与旧的原生 View 版一致：图标 + 名称 + 版本 + 信息卡片 + 版权。
 */
class AboutActivity : ComponentActivity() {
    private var themeKey0 = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        themeKey0 = Theme.key(this)
        enableEdgeToEdge()
        setContent {
            M3Theme {
                AboutScreen(onBack = { finish() })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 配色被改了（Compose 这边不会自动重取色板）→ 重建页面
        if (themeKey0 != Theme.key(this)) { themeKey0 = Theme.key(this); recreate() }
    }
}

private fun Drawable.toImageBitmap(sizePx: Int): ImageBitmap {
    if (this is BitmapDrawable && bitmap != null) return bitmap.asImageBitmap()
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    setBounds(0, 0, sizePx, sizePx)
    draw(canvas)
    return bmp.asImageBitmap()
}

@Composable
private fun AboutScreen(onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val uri = LocalUriHandler.current

    val icon = remember {
        runCatching { ctx.applicationInfo.loadIcon(ctx.packageManager).toImageBitmap(256) }.getOrNull()
    }
    val verName = remember {
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (_: Throwable) { "" }
    }
    val verCode = remember {
        try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else {
                @Suppress("DEPRECATION") pi.versionCode.toLong()
            }
        } catch (_: Throwable) { 0L }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = cs.background) {
        Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
            // ---- 顶栏 ----
            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "←", fontSize = 22.sp, color = cs.onSurface,
                    modifier = Modifier.clickable(onClick = onBack).padding(horizontal = 12.dp, vertical = 4.dp)
                )
                Text(
                    "关于", fontSize = 20.sp, fontWeight = FontWeight.Medium, color = cs.onSurface,
                    maxLines = 1,
                    modifier = Modifier.weight(1f).padding(start = 8.dp)
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // ---- 顶部：图标 + 名称 + 版本 ----
                if (icon != null) {
                    Image(bitmap = icon, contentDescription = null,
                        modifier = Modifier.padding(top = 20.dp).size(84.dp))
                }
                Text("通知管理", fontSize = 26.sp, fontWeight = FontWeight.Medium, color = cs.onSurface,
                    modifier = Modifier.padding(top = 14.dp))
                Text("v$verName", fontSize = 15.sp, color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp))

                // ---- 信息卡片 ----
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().padding(top = 24.dp)
                ) {
                    Column {
                        InfoRow("版本", "v$verName（versionCode $verCode）")
                        RowDivider()
                        InfoRow(
                            "简介", "通知管理 + 通知类别 + 正在运行的应用",
                            "按应用查看正在通知，展开通知类别；支持关闭 / 延时 / 隐藏此类通知；支持 Root / Shizuku / 普通（通知使用权）三种权限方式"
                        )
                        RowDivider()
                        InfoRow(
                            "制作", "Kotlin + 原生 View（Material 3 色板），关于页用 Jetpack Compose Material 3",
                            "Gradle 9.9.4 + AGP 9.5.3 构建；Android SDK 37.1 编译，最低 Android 8.0 (API 26)"
                        )
                        RowDivider()
                        InfoRow(
                            "第三方库", "Shizuku API 13.1.5（MIT）· Jetpack Compose Material 3（Apache-2.0）",
                            "Shizuku 仅 Shizuku 权限方式使用；不联网、不收集任何数据"
                        )
                        RowDivider()
                        InfoRow(
                            "权限", "通知使用权 · QUERY_ALL_PACKAGES · Shizuku / Root（可选）",
                            "通知使用权：读取与撤销通知；QUERY_ALL_PACKAGES：显示应用名与图标；Root / Shizuku：读取通知总开关、类别全集与运行中进程"
                        )
                        RowDivider()
                        InfoRow("开源许可", "GPL-3.0", "自由使用、修改、分发；衍生作品需同样以 GPL-3.0 开源")
                        RowDivider()
                        InfoRow(
                            "源码 / 反馈", "github.com/Apingkk/NotifMgr", "问题反馈、建议、PR 都欢迎",
                            onClick = { runCatching { uri.openUri("https://github.com/Apingkk/NotifMgr") } }
                        )
                    }
                }

                Text("© 2026 通知管理", fontSize = 12.sp, color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 18.dp))
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String, sub: String = "", onClick: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Text(label, fontSize = 12.sp, color = cs.onSurfaceVariant)
        Text(value, fontSize = 15.sp, color = cs.onSurface, modifier = Modifier.padding(top = 3.dp))
        if (sub.isNotEmpty()) {
            Text(sub, fontSize = 12.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun RowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 18.dp),
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    )
}
