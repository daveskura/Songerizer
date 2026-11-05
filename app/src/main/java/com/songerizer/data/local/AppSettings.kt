package com.songerizer.data.local

import android.content.Context
import android.content.SharedPreferences
import com.songerizer.BuildConfig

/**
 * Process-wide, persisted settings -- display name, runtime API key overrides, and what song is
 * currently shared to the web UI (see `shared.html`). Backed by a plain SharedPreferences file
 * rather than threaded through every constructor (like [com.songerizer.server.AppServerState] for
 * ephemeral server status), since it's read from call sites -- [com.songerizer.data.remote.ClaudeClient]
 * in particular -- that don't otherwise carry a Context or repository references.
 *
 * [init] must be called once with an applicationContext before any other member is used;
 * MainActivity.onCreate and AppServerService.onStartCommand both do this, and it's a no-op after
 * the first call since both run in the same process.
 */
object AppSettings {
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    }

    var displayName: String
        get() = prefs.getString(KEY_DISPLAY_NAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_DISPLAY_NAME, value).apply()

    var anthropicApiKeyOverride: String?
        get() = prefs.getString(KEY_ANTHROPIC_KEY, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(KEY_ANTHROPIC_KEY, value?.ifBlank { null }).apply()

    var geminiApiKeyOverride: String?
        get() = prefs.getString(KEY_GEMINI_KEY, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(KEY_GEMINI_KEY, value?.ifBlank { null }).apply()

    val effectiveAnthropicApiKey: String get() = anthropicApiKeyOverride ?: BuildConfig.ANTHROPIC_API_KEY
    val effectiveGeminiApiKey: String get() = geminiApiKeyOverride ?: BuildConfig.GEMINI_API_KEY

    var sharedSongId: Int?
        get() = prefs.getInt(KEY_SHARED_SONG_ID, -1).takeIf { it >= 0 }
        set(value) {
            prefs.edit()
                .putInt(KEY_SHARED_SONG_ID, value ?: -1)
                .putLong(KEY_SHARED_SONG_AT, System.currentTimeMillis())
                .apply()
        }

    val sharedSongAt: Long get() = prefs.getLong(KEY_SHARED_SONG_AT, 0L)

    /** Whether touching a song's lyrics starts the auto-scroll countdown (SongPerformanceView). */
    var autoScrollEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SCROLL_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_SCROLL_ENABLED, value).apply()

    private const val KEY_DISPLAY_NAME = "display_name"
    private const val KEY_ANTHROPIC_KEY = "anthropic_api_key"
    private const val KEY_GEMINI_KEY = "gemini_api_key"
    private const val KEY_SHARED_SONG_ID = "shared_song_id"
    private const val KEY_SHARED_SONG_AT = "shared_song_at"
    private const val KEY_AUTO_SCROLL_ENABLED = "auto_scroll_enabled"
}
