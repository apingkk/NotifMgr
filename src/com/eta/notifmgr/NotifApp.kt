package com.eta.notifmgr

import android.app.Application

/** 进程入口：只做一件事 —— 把 applicationContext 交给 [Str]，让各处都能取到本地化文案。 */
class NotifApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Str.init(this)
    }
}
