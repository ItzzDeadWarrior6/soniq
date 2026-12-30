package com.itzfallenme.katmusic.playback

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Remembers that the user swiped SONIQ away. Until it is opened again (or a player button is
 * tapped) headset and Bluetooth play buttons cannot wake it, and startup network jobs stay idle
 * if something else brings the process back.
 */
object AppExit {
    private const val PREFS = "app_exit"
    private const val KEY = "closed"

    val closed = MutableStateFlow(false)

    fun load(context: Context) {
        closed.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
    }

    fun markClosed(context: Context) = set(context, true)

    fun reopen(context: Context) = set(context, false)

    private fun set(context: Context, value: Boolean) {
        closed.value = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).commit()
        runCatching {
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context, "androidx.media.session.MediaButtonReceiver"),
                if (value) PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                PackageManager.DONT_KILL_APP,
            )
        }
    }
}
