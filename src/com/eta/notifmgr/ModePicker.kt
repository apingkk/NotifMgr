package com.eta.notifmgr

import android.app.Activity
import android.widget.Toast

/**
 * 「权限方式」（普通 / Shizuku / Root）的选择对话框。
 *
 * 首次安装时在启动页（消息）弹一次；以后在 设置 → 权限方式 里改。
 * 抽出来是因为消息页和应用页都可能先创建，谁先谁弹（Sh.mode 非空就不弹，天然幂等）。
 */
fun Activity.pickMode(settingsActivity: Boolean = false, onDone: (() -> Unit)? = null) {
    val c = M3.of(this)
    val modes = Mode.values()
    val cur = Sh.mode(this)
    val opts = modes.map { m ->
        val mark = if (m == cur) "● " else "○ "
        "$mark${m.title}"
    }
    optionsDialog(
        if (settingsActivity) Str.s(R.string.modepick_001) else Str.s(R.string.modepick_002),
        opts, c,
        if (settingsActivity) "" else Str.s(R.string.modepick_003)
    ) { which ->
        val m = modes[which]
        val app = applicationContext
        Thread {
            var err: String? = null
            if (m != cur) {
                err = Sh.trySetMode(app, m)
                Diag.d(app, "mode -> ${m.key} err=${err ?: "ok"}")
                // 首次且没选成（比如选了 Root 但还没授权）→ 退回普通模式，别卡在没模式
                if (err != null && cur == null) Sh.setMode(app, Mode.NORMAL)
            }
            try { ChanStore.all(app, false) } catch (_: Throwable) { }
            runOnUiThread {
                if (err != null) Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
                if (isFinishing || isDestroyed) { onDone?.invoke(); return@runOnUiThread }
                // 选完先跑 onDone（比如首次的权限引导），再重建页面
                onDone?.invoke()
                recreate()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }.start()
    }
}

/** 首次进 App（消息页）时的权限引导；只弹一次，之后从 设置 → 权限与后台 再进 */
fun Activity.onboardOnce() {
    val sp = getSharedPreferences("cfg", android.content.Context.MODE_PRIVATE)
    if (sp.getBoolean("onboard_seen", false)) return
    sp.edit().putBoolean("onboard_seen", true).apply()
    startActivity(android.content.Intent(this, OnboardActivity::class.java))
}
