package com.eta.notifmgr

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/**
 * 一级 tab 页的公共外壳（顶部浮层 + 可滚动内容区 + 底部导航）。
 *
 * 把原来「消息」「应用」两页各自抄了一遍的这套结构收拢到一处：
 * - 根 FrameLayout（surface 底色）
 * - 顶栏容器：竖向 LinearLayout，加冻结状态栏 inset 的 padding，浮在内容之上、上滑时随导航收起
 * - 内容区：LinearLayout 塞进 ScrollView，顶部自动 padTopFor(顶栏)（顶栏高度变了会跟着调）
 * - 底部导航：浮在内容之上（FrameLayout 叠层），上滑隐藏后不会有空白；body 加 bottomInsetPadding（IME 显示时临时隐藏导航）
 * - 可选下拉刷新（SwipeRefreshLayout.progressBelow(顶栏)，刷新圈画在顶栏下面）
 * - NavHider 接好（滚动时顶栏 + 导航 + 状态栏一起淡出），额外的滚动回调走 onScroll
 * - 最后 setContentView + m3Window，顶栏 bringToFront（FrameLayout 后加的在上面，不提到最前点不到菜单）
 *
 * 目前只接「消息」「应用」两个一级页；二级页（返回键 / 顶栏 / 刷新方式都不同）不接。
 */
class PageScaffold(
    val content: LinearLayout,
    val scroll: ScrollView,
    val swipe: SwipeRefreshLayout?,
    val nav: View
)

/**
 * 建外壳并 setContentView。header 里由各页自己塞标题、副标题、筛选条之类的子 View。
 *
 * @param contentPadH 内容区左右 padding（dp）
 * @param contentPadBottom 内容区底部 padding（dp，给底部导航让位）
 * @param onRefresh 非空就套一层下拉刷新（SwipeRefreshLayout）；刷新结束由调用方把 swipe?.isRefreshing 置 false
 * @param onScroll 滚动回调（y, oldY），在 NavHider 处理之后调；懒加载触发点放这里
 * @param header 往顶栏容器里加子 View 的地方（容器已经建好并加好状态栏 padding）
 */
fun Activity.buildPageScaffold(
    c: M3,
    tab: Tab,
    contentPadH: Int = 12,
    contentPadBottom: Int = 84,
    onRefresh: (() -> Unit)? = null,
    onScroll: ((y: Int, oldY: Int) -> Unit)? = null,
    header: (LinearLayout) -> Unit
): PageScaffold {
    val root = FrameLayout(this).apply { setBackgroundColor(c.surface) }

    // 顶栏容器：浮在内容之上，上滑时跟导航栏一起收起
    val headerBox = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(c.surface)
    }
    root.addView(headerBox, FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
    headerBox.statusBarPadding()
    header(headerBox)

    val contentBox = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(contentPadH), 0, dp(contentPadH), dp(contentPadBottom))
    }
    val scrollBox = ScrollView(this).apply { addView(contentBox) }

    val body = FrameLayout(this)
    var swipe: SwipeRefreshLayout? = null
    if (onRefresh != null) {
        swipe = SwipeRefreshLayout(this).apply {
            addView(scrollBox)
            setColorSchemeColors(c.primary)
            setOnRefreshListener { onRefresh() }
        }.progressBelow(headerBox)
        body.addView(swipe, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    } else {
        body.addView(scrollBox, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
    // 导航栏浮在内容之上（FrameLayout 叠层）：上滑隐藏后不会有空白
    val nav = bottomNav(c, tab) { t -> switchTab(t) }
    body.addView(nav, FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    contentBox.padTopFor(headerBox)
    body.bottomInsetPadding(nav)
    val hider = NavHider(nav, headerBox, this)
    scrollBox.setOnScrollChangeListener { _, _, y, _, old ->
        hider.onScroll(y, old)
        onScroll?.invoke(y, old)
    }
    root.addView(body, FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    // FrameLayout 里后加的子 View 在上层：内容加完要把顶栏提到最上层，否则顶栏按钮点不到
    headerBox.bringToFront()

    setContentView(root)
    m3Window(c)
    return PageScaffold(contentBox, scrollBox, swipe, nav)
}
