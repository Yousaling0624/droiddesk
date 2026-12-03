package com.droiddesk

import android.content.Context
import android.graphics.Rect

class SettingsStore(context: Context) {

    private val sp = context.applicationContext.getSharedPreferences("droiddesk", Context.MODE_PRIVATE)

    var activeContainer: String
        get() = sp.getString("active_container", "").orEmpty()
        set(value) = sp.edit().putString("active_container", value).apply()

    var launchUser: String
        get() = sp.getString("launch_user", "").orEmpty()
        set(value) = sp.edit().putString("launch_user", value).apply()

    /** KEY=VALUE lines, merged over DsCli's built-in launch environment. */
    var launchEnv: String
        get() = sp.getString("launch_env", "").orEmpty()
        set(value) = sp.edit().putString("launch_env", value).apply()

    /** Re-apply missing freeform / Anland settings when the shell starts. */
    var autoSetup: Boolean
        get() = sp.getBoolean("auto_setup", false)
        set(value) = sp.edit().putBoolean("auto_setup", value).apply()

    fun boundsFor(key: String): Rect? {
        val raw = sp.getString("bounds.$key", null) ?: return null
        val p = raw.split(',').mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return null
        return Rect(p[0], p[1], p[2], p[3])
    }

    fun setBounds(key: String, bounds: Rect) {
        sp.edit()
            .putString("bounds.$key", "${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}")
            .apply()
    }

    fun clearBounds(key: String) {
        sp.edit().remove("bounds.$key").apply()
    }
}
