package com.eta.notifmgr

import android.content.Context

/** 隐藏规则 & 已见渠道：按 包名|渠道ID 存在 SharedPreferences */
object Hidden {
    private const val FILE = "hidden"
    private const val KEY = "set"
    private const val SEEN = "seen"

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun all(c: Context): Set<String> = sp(c).getStringSet(KEY, emptySet<String>())?.toSet() ?: emptySet()

    fun contains(c: Context, pkg: String?, ch: String?): Boolean {
        if (pkg == null || ch == null) return false
        return all(c).contains("$pkg|$ch")
    }

    @Synchronized
    fun toggle(c: Context, pkg: String, ch: String) {
        val s = all(c).toMutableSet()
        if (!s.remove("$pkg|$ch")) s.add("$pkg|$ch")
        sp(c).edit().putStringSet(KEY, s).apply()
    }

    @Synchronized
    fun add(c: Context, pkg: String?, ch: String?) {
        if (pkg == null || ch == null) return
        val s = all(c).toMutableSet()
        if (s.add("$pkg|$ch")) sp(c).edit().putStringSet(KEY, s).apply()
    }

    @Synchronized
    fun remove(c: Context, pkg: String?, ch: String?) {
        if (pkg == null || ch == null) return
        val s = all(c).toMutableSet()
        if (s.remove("$pkg|$ch")) sp(c).edit().putStringSet(KEY, s).apply()
    }

    @Synchronized
    fun remember(c: Context, pkg: String?, ch: String?) {
        if (pkg == null || ch == null) return
        val s = sp(c).getStringSet(SEEN, emptySet<String>())?.toMutableSet() ?: mutableSetOf()
        if (s.add("$pkg|$ch")) sp(c).edit().putStringSet(SEEN, s).apply()
    }

    fun seen(c: Context, pkg: String): Set<String> {
        val out = LinkedHashSet<String>()
        sp(c).getStringSet(SEEN, emptySet<String>())?.forEach { k ->
            val i = k.indexOf('|')
            if (i > 0 && k.substring(0, i) == pkg) out.add(k.substring(i + 1))
        }
        return out
    }
}
