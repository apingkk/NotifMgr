package com.eta.notifmgr

/**
 * 一级页面的「小状态」缓存。
 *
 * 本应用是「每页一个 Activity」，切 tab 会 finish 再重建（见 BottomNav.switchTab），
 * 于是滚动位置、搜索词这类没写进 cfg 的东西每次都会归零。
 * 这里按页面 key 记一小份，重建后恢复：只存整型 / 字符串，量很小，进程被杀就没了（无所谓）。
 */
object PageState {
    private val scroll = HashMap<String, Int>()
    private val query = HashMap<String, String>()

    fun saveScroll(key: String, y: Int) {
        scroll[key] = y
    }

    fun scrollOf(key: String): Int = scroll[key] ?: 0

    fun saveQuery(key: String, q: String) {
        query[key] = q
    }

    fun queryOf(key: String): String = query[key] ?: ""
}
