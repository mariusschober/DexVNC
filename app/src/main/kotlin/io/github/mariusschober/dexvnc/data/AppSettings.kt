package io.github.mariusschober.dexvnc.data

import android.content.Context

/** App-wide preferences. [connectOnLaunchId] 0 means off. */
data class AppSettings(
    val startFullscreen: Boolean = true,
    val showStatsOnConnect: Boolean = false,
    val wifiLowLatency: Boolean = true,
    val autoReconnect: Boolean = true,
    val connectOnLaunchId: Long = 0,
    val confirmDisconnect: Boolean = false,
)

/** SharedPreferences "settings". Each setter writes all keys with apply(). */
object AppSettingsStore {
    private const val FILE = "settings"
    private const val KEY_START_FULLSCREEN = "start_fullscreen"
    private const val KEY_SHOW_STATS = "show_stats_on_connect"
    private const val KEY_WIFI_LOW_LATENCY = "wifi_low_latency"
    private const val KEY_AUTO_RECONNECT = "auto_reconnect"
    private const val KEY_CONNECT_ON_LAUNCH = "connect_on_launch_id"
    private const val KEY_CONFIRM_DISCONNECT = "confirm_disconnect"

    fun get(context: Context): AppSettings {
        val prefs = prefs(context)
        return AppSettings(
            startFullscreen = prefs.getBoolean(KEY_START_FULLSCREEN, true),
            showStatsOnConnect = prefs.getBoolean(KEY_SHOW_STATS, false),
            wifiLowLatency = prefs.getBoolean(KEY_WIFI_LOW_LATENCY, true),
            autoReconnect = prefs.getBoolean(KEY_AUTO_RECONNECT, true),
            connectOnLaunchId = prefs.getLong(KEY_CONNECT_ON_LAUNCH, 0L),
            confirmDisconnect = prefs.getBoolean(KEY_CONFIRM_DISCONNECT, false),
        )
    }

    fun set(context: Context, settings: AppSettings) {
        prefs(context).edit()
            .putBoolean(KEY_START_FULLSCREEN, settings.startFullscreen)
            .putBoolean(KEY_SHOW_STATS, settings.showStatsOnConnect)
            .putBoolean(KEY_WIFI_LOW_LATENCY, settings.wifiLowLatency)
            .putBoolean(KEY_AUTO_RECONNECT, settings.autoReconnect)
            .putLong(KEY_CONNECT_ON_LAUNCH, settings.connectOnLaunchId)
            .putBoolean(KEY_CONFIRM_DISCONNECT, settings.confirmDisconnect)
            .apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
