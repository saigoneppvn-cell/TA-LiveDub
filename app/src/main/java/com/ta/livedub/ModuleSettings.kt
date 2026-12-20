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
    val geminiModel: String = "",
    val voice: String = "khanh_vy",
    val sourceLang: String = "Auto",
    val originalVolume: Int = 20,
    val ttsVolume: Int = 100,
    val overlayEnabled: Boolean = true,
    val vieneuApiKey: String = ""
)

object ConfigContract {
    const val AUTHORITY = "com.ta.livedub.config"
    val SETTINGS_URI: Uri = Uri.parse("content://$AUTHORITY/settings")
    const val PREFS = "ta_livedub_prefs"
    const val SERVER_URL = "server_url"
    const val API_KEY = "api_key"
    const val GEMINI_MODEL = "gemini_model"
    const val VIENEU_API_KEY = "vieneu_api_key"
    const val VOICE = "voice"
    const val SOURCE_LANG = "source_lang"
    const val ORIGINAL_VOLUME = "original_volume"
    const val DUB_VOLUME = "dub_volume"
    const val OVERLAY_ENABLED = "overlay_enabled"
    val COLUMNS = arrayOf(SERVER_URL, API_KEY, VOICE, SOURCE_LANG, ORIGINAL_VOLUME, DUB_VOLUME, OVERLAY_ENABLED, VIENEU_API_KEY, GEMINI_MODEL)

    fun loadFromPrefs(context: Context): DubSettings {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return DubSettings(
            serverUrl = p.getString(SERVER_URL, "http://192.168.1.100:8000/v1") ?: "",
            geminiKey = p.getString(API_KEY, "") ?: "",
            geminiModel = p.getString(GEMINI_MODEL, "") ?: "",
            voice = (p.getString(VOICE, "khanh_vy") ?: "khanh_vy").takeIf { it in KorvaModelManager.VOICES } ?: "khanh_vy",
            sourceLang = p.getString(SOURCE_LANG, "Auto") ?: "Auto",
            originalVolume = p.getInt(ORIGINAL_VOLUME, 20).coerceIn(0, 100),
            ttsVolume = p.getInt(DUB_VOLUME, 100).coerceIn(0, 150),
            overlayEnabled = p.getBoolean(OVERLAY_ENABLED, true),
            vieneuApiKey = p.getString(VIENEU_API_KEY, "") ?: ""
        )
    }

    fun saveToPrefs(context: Context, settings: DubSettings, notify: Boolean = true) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(SERVER_URL, settings.serverUrl.trim())
            .putString(API_KEY, settings.geminiKey.trim())
            .putString(GEMINI_MODEL, settings.geminiModel.trim())
            .putString(VIENEU_API_KEY, settings.vieneuApiKey.trim())
            .putString(VOICE, settings.voice.takeIf { it in KorvaModelManager.VOICES } ?: "khanh_vy")
            .putString(SOURCE_LANG, settings.sourceLang)
            .putInt(ORIGINAL_VOLUME, settings.originalVolume.coerceIn(0, 100))
            .putInt(DUB_VOLUME, settings.ttsVolume.coerceIn(0, 150))
            .putBoolean(OVERLAY_ENABLED, settings.overlayEnabled)
            .apply()
        if (notify && context.packageName == "com.ta.livedub") {
            runCatching { context.contentResolver.notifyChange(SETTINGS_URI, null) }
        }
    }

    fun saveFromHostApp(context: Context, settings: DubSettings) {
        saveToPrefs(context, settings, notify = false)
        if (context.packageName != "com.ta.livedub") {
            runCatching {
                val values = ContentValues().apply {
                    put(SERVER_URL, settings.serverUrl.trim())
                    put(API_KEY, settings.geminiKey.trim())
                    put(GEMINI_MODEL, settings.geminiModel.trim())
                    put(VIENEU_API_KEY, settings.vieneuApiKey.trim())
                    put(VOICE, settings.voice.takeIf { it in KorvaModelManager.VOICES } ?: "khanh_vy")
                    put(SOURCE_LANG, settings.sourceLang)
                    put(ORIGINAL_VOLUME, settings.originalVolume.coerceIn(0, 100))
                    put(DUB_VOLUME, settings.ttsVolume.coerceIn(0, 150))
                    put(OVERLAY_ENABLED, settings.overlayEnabled)
                }
                context.contentResolver.update(SETTINGS_URI, values, null, null)
            }
        }
    }

    fun loadFromProvider(context: Context): DubSettings {
        val local = loadFromPrefs(context)
        return runCatching {
            context.contentResolver.query(SETTINGS_URI, COLUMNS, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use local
                fun str(key: String, fallback: String) = c.getString(c.getColumnIndexOrThrow(key)) ?: fallback
                fun int(key: String, fallback: Int) = c.getInt(c.getColumnIndexOrThrow(key))
                val providerKey = str(API_KEY, "")
                val providerModel = str(GEMINI_MODEL, "")
                val merged = DubSettings(
                    serverUrl = str(SERVER_URL, local.serverUrl),
                    geminiKey = providerKey.ifBlank { local.geminiKey },
                    geminiModel = providerModel.ifBlank { local.geminiModel },
                    voice = str(VOICE, local.voice).takeIf { it in KorvaModelManager.VOICES } ?: "khanh_vy",
                    sourceLang = str(SOURCE_LANG, local.sourceLang),
                    originalVolume = int(ORIGINAL_VOLUME, local.originalVolume).coerceIn(0, 100),
                    ttsVolume = int(DUB_VOLUME, local.ttsVolume).coerceIn(0, 150),
                    overlayEnabled = c.getInt(c.getColumnIndexOrThrow(OVERLAY_ENABLED)) != 0,
                    vieneuApiKey = str(VIENEU_API_KEY, local.vieneuApiKey)
                )
                if (providerKey.isNotBlank() && context.packageName != "com.ta.livedub") {
                    saveToPrefs(context, merged, notify = false)
                }
                merged
            } ?: local
        }.getOrElse { local }
    }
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
            addRow(arrayOf(s.serverUrl, s.geminiKey, s.voice, s.sourceLang, s.originalVolume, s.ttsVolume, if (s.overlayEnabled) 1 else 0, s.vieneuApiKey, s.geminiModel))
            setNotificationUri(context?.contentResolver, ConfigContract.SETTINGS_URI)
        }
    }
    override fun openFile(uri: Uri, mode: String): android.os.ParcelFileDescriptor? {
        if (mode != "r") return null
        val ctx = context ?: return null
        val segments = uri.pathSegments ?: return null
        if (segments.size != 3 || segments[0] != "korvatts") return null
        val dirName = segments[1]
        val fileName = segments[2]
        if (dirName !in setOf("onnx", "voice_styles") || fileName.contains("..") || fileName.contains('/')) return null
        val file = java.io.File(java.io.File(java.io.File(ctx.filesDir, "korvatts"), dirName), fileName)
        if (!file.isFile || file.length() <= 0L) return null
        return android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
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
            geminiModel = text(ConfigContract.GEMINI_MODEL, old.geminiModel),
            vieneuApiKey = text(ConfigContract.VIENEU_API_KEY, old.vieneuApiKey),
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
