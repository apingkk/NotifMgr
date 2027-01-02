package com.eta.notifmgr

import android.app.Activity
import android.os.Build
import android.window.OnBackInvokedDispatcher
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/**
 * 底部导航的三个一级页面（整条式，参考 KernelSU 的底部导航）。
 * 第一个是「消息」（历史通知）——启动就进它；第二个「应用」= 全部应用列表。
 * 「正在运行」不再是 tab（2026-01-01）：它依赖 Root / Shizuku，普通模式下是一张死页；
 * 入口在 渠道页顶栏「运行」+ 设置 → 常用操作（见 RunningActivity.EXTRA_PKG）。
 */
enum class Tab(val key: String, @StringRes val labelRes: Int, val icon: Int, val cls: Class<out Activity>) {
    MSG("msg", R.string.nav_001, R.drawable.ic_menu_history, HistoryActivity::class.java),
    APP("app", R.string.nav_002, R.drawable.ic_menu_bell, MainActivity::class.java),
    SET("set", R.string.nav_003, R.drawable.ic_menu_tune, SettingsActivity::class.java);

    /** 按需取文案（不放构造参数里）：进程存活期间换了语言也能跟着变 */
    val label: String get() = Str.s(labelRes)
}

@Suppress("DEPRECATION")
fun Activity.switchTab(to: Tab) {
    if (to.cls.isInstance(this)) return
    startActivity(Intent(this, to.cls).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
    overridePendingTransition(0, 0)
    finish()
}

/**
 * 一级页面（消息 / 应用 / 设置）按返回键或返回手势时：不在「消息」页就切回「消息」页，
 * 已在「消息」页返回 false（由调用方走系统默认的退出）。
 *
 * 之所以要这一下：切 tab 是「startActivity 新页 + finish 旧页」（见 [switchTab]），
 * 从「消息」切到「应用」后 Activity 栈里就只剩「应用」一页，不拦的话返回键会直接退到桌面。
 */
@Suppress("DEPRECATION")
fun Activity.backToMsgTab(current: Tab): Boolean {
    if (current == Tab.MSG) return false
    switchTab(Tab.MSG)
    return true
}

/**
 * 给一级页接上「返回回消息页」：Android 13+ 走 `OnBackInvokedDispatcher`
 * （targetSdk 35+ 预测性返回默认开启，返回键/手势**不会**再调 `onBackPressed()`，只注册它才拦得住）；
 * 13 以下由各 Activity 的 `onBackPressed()` 兜底。「消息」页不注册，保持系统默认退出。
 */
fun Activity.registerBackToMsg(current: Tab) {
    if (current == Tab.MSG) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT
        ) { backToMsgTab(current) }
    }
}

/**
 * 底部导航栏（KernelSU 那味）：整条圆角容器 + 按 Tab 数量等分，每项 图标 + 文字，
 * 选中项是一块圆角高亮（铺满该格），带轻微投影。
 */
fun Context.bottomNav(c: M3, current: Tab, onPick: (Tab) -> Unit): View {
    val wrap = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(4), dp(12), dp(8))
    }
    val bar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(6), dp(6), dp(6))
        // 液态玻璃：渐变半透明 + 高光描边（View 只能做到这一层的“假玻璃”，真模糊给弹窗用）
        background = glassBg(c, 30)
        elevation = dp(6).toFloat()
        clipToOutline = false
    }
    Tab.values().forEach { t ->
        val sel = t == current
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
            isClickable = true
            val bg = if (sel) rounded(this@bottomNav, tint(c.surfaceContainerLowest, 0.78f), 24,
                tint(android.graphics.Color.WHITE, if (c.isDark) 0.14f else 0.55f), 1) else null
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), bg, null)
            setOnClickListener { onPick(t) }
        }
        val iv = ImageView(this)
        iv.setImageResource(t.icon)
        iv.setColorFilter(if (sel) c.primary else c.onSurfaceVariant, android.graphics.PorterDuff.Mode.SRC_IN)
        item.addView(iv, LinearLayout.LayoutParams(dp(22), dp(22)))
        // 竖排里 addView 默认宽 MATCH_PARENT，文字要显式 WRAP_CONTENT
        val label = text(t.label, if (sel) c.primary else c.onSurfaceVariant, Typo.micro, sel)
            .apply { setPadding(0, dp(3), 0, 0); gravity = Gravity.CENTER_HORIZONTAL }
        item.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // 每项等宽（weight=1）撑满整条
        bar.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
    wrap.addView(bar, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    return wrap
}

/**
 * 内容区上滑（往下翻）时把**顶栏 + 导航栏一起淡出藏起来**，**同时隐藏状态栏（沉浸）**；
 * 往下拉（往回滚）或回到顶部时再露出来、恢复状态栏。
 * 用法：列表 ScrollView 的 onScrollChange 里调 onScroll(y, oldY)。
 */
class NavHider(private val nav: View, private val header: View? = null, private val activity: Activity? = null) {
    private var hidden = false

    fun onScroll(y: Int, oldY: Int) {
        // 滚动位置还在顶栏高度以内时一律显示顶栏：
        // 内容区顶部留的 padding = 顶栏高度，顶栏若这时隐藏，顶部会露出一整截空白。
        // 刷新重建列表 / 恢复滚动位置都会让 scrollY 落在 0 < y < 顶栏高度（2026-01-02 真机踩到），
        // 所以只能等顶栏整块滚出去（y > 顶栏高度）才跟随上滑收起。
        if (y <= (header?.height ?: 0) + dpOf(6)) { show(); return }
        val dy = y - oldY
        if (dy > dpOf(8) && !hidden) hide()
        else if (dy < -dpOf(8) && hidden) show()
    }

    private fun dpOf(v: Int): Int = (v * nav.resources.displayMetrics.density + 0.5f).toInt()

    fun hide() {
        if (hidden) return
        hidden = true
        nav.animate().cancel()
        nav.animate().translationY((nav.height + dpOf(10)).toFloat()).alpha(0f).setDuration(180).start()
        header?.let {
            it.animate().cancel()
            it.animate().translationY((-it.height).toFloat()).alpha(0f).setDuration(180).start()
        }
        setStatusBar(hide = true)
    }

    fun show() {
        if (!hidden) return
        hidden = false
        nav.animate().cancel()
        nav.animate().translationY(0f).alpha(1f).setDuration(180).start()
        header?.let {
            it.animate().cancel()
            it.animate().translationY(0f).alpha(1f).setDuration(180).start()
        }
        setStatusBar(hide = false)
    }

    /** 沉浸：隐藏/恢复状态栏（下拉状态栏仍可临时呼出） */
    private fun setStatusBar(hide: Boolean) {
        val a = activity ?: return
        try {
            val wic = WindowCompat.getInsetsController(a.window, a.window.decorView)
            wic.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (hide) wic.hide(WindowInsetsCompat.Type.statusBars())
            else wic.show(WindowInsetsCompat.Type.statusBars())
        } catch (_: Throwable) { }
    }
}

/**
 * 顶栏用：加状态栏高度的 paddingTop，并冻结最大值。
 * 这样沉浸隐藏状态栏时顶栏不会往上跳（inset 变 0 也不改 padding）。
 */
fun View.statusBarPadding(): View {
    val base = paddingTop
    var top = 0
    setOnApplyWindowInsetsListener { v, ins ->
        if (ins.systemWindowInsetTop > top) top = ins.systemWindowInsetTop
        val want = base + top
        if (v.paddingTop != want) v.setPadding(v.paddingLeft, want, v.paddingRight, v.paddingBottom)
        ins
    }
    return this
}

/**
 * 内容区用：顶部留出顶栏高度（顶栏浮在内容上面，布局完成后按实际高度设置）。
 * 顶栏高度变化（比如状态行文字变了）会自动跟着调。
 */
fun View.padTopFor(header: View): View {
    header.addOnLayoutChangeListener { _, l, t, r, bt, _, _, _, _ ->
        val h = bt - t
        if (h > 0 && paddingTop != h) setPadding(paddingLeft, h, paddingRight, paddingBottom)
    }
    return this
}

/**
 * 下拉刷新用：主页 / 运行页的顶栏是不透明浮层（bringToFront），而 SwipeRefreshLayout 铺满全屏，
 * 刷新圈默认画在屏幕最上面（y≈0~100dp）→ 被顶栏盖住只剩一小截露在搜索框右边，看着像「下拉刷新失效」。
 * 把圈挪到顶栏底部：起始 = 顶栏高，完全显示 = 顶栏高 + 64dp；顶栏高度变化时跟着更新（只在高度变了才调，
 * 因为 setProgressViewOffset 内部会 reset() 并清 mRefreshing，正在刷新时调用会把圈收掉）。
 */
fun SwipeRefreshLayout.progressBelow(header: View): SwipeRefreshLayout {
    var lastH = -1
    header.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
        val h = b - t
        // ⚠ setProgressViewOffset 内部会 reset() 并把 mRefreshing 置 false：正在刷新时调会把圈收掉，
        // 所以刷新期间只记下新高度，等下一次真正的布局变化（或刷新结束后的布局）再套。
        if (h > 0 && h != lastH) {
            lastH = h
            if (!isRefreshing) setProgressViewOffset(false, h, h + context.dp(64))
        }
    }
    return this
}

/**
 * 内容区用：底部留出手势条高度（root 不再整体 padding）。
 *
 * ⚠ 只冻结「导航条」inset：旧的 `systemWindowInsetBottom` 把输入法高度也算进去，
 * 冻起来之后键盘收起 padding 不回落（导航栏停在屏幕中间、下方一大块空白）。
 * 输入法高度按「当前值」用：键盘开了把内容顶上去（可滚动到键盘上方），收起就回到导航条高度。
 * 传了 nav 时：键盘显示期间把底部导航临时隐藏（浮在键盘上方很怪）。
 */
fun View.bottomInsetPadding(nav: View? = null): View {
    val base = paddingBottom
    var maxNav = 0
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, wi ->
        val navInset = wi.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
        val imeInset = wi.getInsets(WindowInsetsCompat.Type.ime()).bottom
        if (navInset > maxNav) maxNav = navInset
        val want = base + maxOf(maxNav, imeInset)
        if (v.paddingBottom != want) v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, want)
        nav?.let {
            val hide = imeInset > 0
            val vis = if (hide) View.GONE else View.VISIBLE
            if (it.visibility != vis) it.visibility = vis
        }
        wi
    }
    return this
}

/** 一级页面的大标题顶栏：26sp 标题 + 右侧动作（⟳ 等） */
fun Context.pageHeader(c: M3, title: String, actions: List<Pair<String, () -> Unit>> = emptyList()): View {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), dp(8), dp(8), dp(2))
    }
    row.addView(text(title, c.onSurface, Typo.display, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    actions.forEach { (label, act) ->
        if (label == "⟳") {
            // 刷新改成图标按钮（40dp 视觉 / 48dp 触达、透明底、点击涟漪）
            row.addView(roundIconBtn(c, R.drawable.ic_menu_refresh, Str.s(R.string.nav_004)) { act() })
        } else {
            row.addView(text(label, c.primary, Typo.bodySmall, true).apply {
                setPadding(dp(14), dp(8), dp(14), dp(8))
                isClickable = true
                background = RippleDrawable(ColorStateList.valueOf(tint(c.primary, 0.10f)), null, null)
                setOnClickListener { act() }
            })
        }
    }
    return row
}
