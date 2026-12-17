package dev.soulshale.controller

import android.app.Application

class SoulshaleApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppPrefs.init(this)
        ServerEngine.init(this)
    }
}
