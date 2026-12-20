package com.ta.livedub

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

data class DubSettings(
    val serverUrl: String = "http://192.168.1.100:8000/v1",
    val geminiKey: String = "",
    val voice: String = "nam",
    val sourceLang: String = "Auto",
    val originalVolume: Int = 20,
    val ttsVolume: Int = 100,
    val overlayEnabled: Boolean = true
)

object ConfigContract {
    const val AUTHORITY = "com.ta.livedub.config"
    val SETTINGS_URI: Uri = Uri.parse("content://$AUTHORITY/settings")
    const val PREFS = "ta_livedub_prefs"
    const val SERVER_URL = "server_url"
    const val API_KEY = "api_key"
    const val VOICE = "voice"
    const val SOURCE_LANG = "source_lang"
    const val ORIGINAL_VOLUME = "original_volume"
    const val DUB_VOLUME = "dub_volume"
    const val OVERLAY_ENABLED = "overlay_enabled"
    val COLUMNS = arrayOf(SERVER_URL, API_KEY, VOICE, SOURCE_LANG, ORIGINAL_VOLUME, DUB_VOLUME, OVERLAY_ENABLED)

    fun loadFromPrefs(context: Context): DubSettings {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return DubSettings(
            p.getString(SERVER_URL, "http://192.168.1.100:8000/v1") ?: "",
            p.getString(API_KEY, "") ?: "",
            p.getString(VOICE, "nam") ?: "nam",
            p.getString(SOURCE_LANG, "Auto") ?: "Auto",
            p.getInt(ORIGINAL_VOLUME, 20).coerceIn(0, 100),
            p.getInt(DUB_VOLUME, 100).coerceIn(0, 150),
            p.getBoolean(OVERLAY_ENABLED, true)
        )
    }

    fun saveToPrefs(context: Context, settings: DubSettings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(SERVER_URL, settings.serverUrl.trim())
            .putString(API_KEY, settings.geminiKey.trim())
            .putString(VOICE, settings.voice)
            .putString(SOURCE_LANG, settings.sourceLang)
            .putInt(ORIGINAL_VOLUME, settings.originalVolume.coerceIn(0, 100))
            .putInt(DUB_VOLUME, settings.ttsVolume.coerceIn(0, 150))
            .putBoolean(OVERLAY_ENABLED, settings.overlayEnabled)
            .apply()
        context.contentResolver.notifyChange(SETTINGS_URI, null)
    }

    fun loadFromProvider(context: Context): DubSettings = runCatching {
        context.contentResolver.query(SETTINGS_URI, COLUMNS, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use loadFromPrefs(context)
            fun str(key: String, fallback: String) = c.getString(c.getColumnIndexOrThrow(key)) ?: fallback
            fun int(key: String, fallback: Int) = c.getInt(c.getColumnIndexOrThrow(key))
            DubSettings(
                str(SERVER_URL, "http://192.168.1.100:8000/v1"),
                str(API_KEY, ""),
                str(VOICE, "nam"),
                str(SOURCE_LANG, "Auto"),
                int(ORIGINAL_VOLUME, 20).coerceIn(0, 100),
                int(DUB_VOLUME, 100).coerceIn(0, 150),
                c.getInt(c.getColumnIndexOrThrow(OVERLAY_ENABLED)) != 0
            )
        } ?: loadFromPrefs(context)
    }.getOrElse { loadFromPrefs(context) }
}

object ModuleSettings {
    @Volatile var current = DubSettings()
    fun load(context: Context): DubSettings = ConfigContract.loadFromPrefs(context).also { current = it }
}

class SettingsProvider : ContentProvider() {
    override fun onCreate() = true
    private fun values(): DubSettings {
        val ctx = context ?: return DubSettings()
        return ConfigContract.loadFromPrefs(ctx)
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val s = values()
        return MatrixCursor(ConfigContract.COLUMNS).apply {
            addRow(arrayOf(s.serverUrl, s.geminiKey, s.voice, s.sourceLang, s.originalVolume, s.ttsVolume, if (s.overlayEnabled) 1 else 0))
            setNotificationUri(context?.contentResolver, ConfigContract.SETTINGS_URI)
        }
    }
    override fun getType(uri: Uri) = "vnd.android.cursor.item/vnd.ta.livedub.config"
    override fun insert(uri: Uri, values: ContentValues?): Uri? { update(uri, values, null, null); return ConfigContract.SETTINGS_URI }
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
        val c = context ?: return 0
        val old = ConfigContract.loadFromPrefs(c)
        val v = values ?: return 0
        fun text(k: String, d: String) = v.getAsString(k) ?: d
        fun number(k: String, d: Int) = v.getAsInteger(k) ?: d
        val next = old.copy(
            serverUrl = text(ConfigContract.SERVER_URL, old.serverUrl),
            geminiKey = text(ConfigContract.API_KEY, old.geminiKey),
            voice = text(ConfigContract.VOICE, old.voice),
            sourceLang = text(ConfigContract.SOURCE_LANG, old.sourceLang),
            originalVolume = number(ConfigContract.ORIGINAL_VOLUME, old.originalVolume).coerceIn(0, 100),
            ttsVolume = number(ConfigContract.DUB_VOLUME, old.ttsVolume).coerceIn(0, 150),
            overlayEnabled = v.getAsBoolean(ConfigContract.OVERLAY_ENABLED) ?: old.overlayEnabled
        )
        ConfigContract.saveToPrefs(c, next)
        return 1
    }
}
