package com.luke.fireremote

import android.app.Application
import android.content.Context

/** Holds the one shared Fire TV connection used by the app, notification and tile. */
class RemoteApp : Application() {
    val client: FireTvClient by lazy { FireTvClient(this) }

    private val prefs get() = getSharedPreferences("remote", Context.MODE_PRIVATE)

    val savedIp: String
        get() = prefs.getString("ip", "") ?: ""

    /** True when the user has switched the remote off; nothing reconnects until they turn it back on. */
    var turnedOff: Boolean
        get() = prefs.getBoolean("off", false)
        set(value) { prefs.edit().putBoolean("off", value).apply() }
}
