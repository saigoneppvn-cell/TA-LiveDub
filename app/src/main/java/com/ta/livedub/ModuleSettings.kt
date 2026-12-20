package com.ta.livedub

import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.os.Binder

data class DubSettings(
    val serverUrl: String = "",
    val geminiKey: String = "",
    val voice: String = "nam",
    val sourceLang: String = "Auto",
    val originalVolume: Int = 20,
    val ttsVolume: Int = 100
)

object ModuleSettings {
    @Volatile var current = DubSettings()
    fun load(context: Context): DubSettings {
        val p = context.getSharedPreferences("livedub", Context.MODE_PRIVATE)
        return DubSettings(
            p.getString("server", "http://192.168.1.100:8000") ?: "",
            p.getString("key", "") ?: "",
            p.getString("voice", "nam") ?: "nam",
            p.getString("lang", "Auto") ?: "Auto",
            p.getInt("original_volume", 20).coerceIn(0,100),
            p.getInt("tts_volume", 100).coerceIn(0,150)
        ).also { current = it }
    }
}

class SettingsProvider : ContentProvider() {
    override fun onCreate() = true
    private fun authorized(): Boolean {
        val c = context ?: return false
        val pkgs = c.packageManager.getPackagesForUid(Binder.getCallingUid()) ?: return false
        return pkgs.contains("com.google.android.youtube")
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        if (!authorized()) return null
        val s = ModuleSettings.load(context ?: return null)
        return MatrixCursor(arrayOf("server","key","voice","lang","original_volume","tts_volume")).apply {
            addRow(arrayOf(s.serverUrl,s.geminiKey,s.voice,s.sourceLang,s.originalVolume,s.ttsVolume))
        }
    }
    override fun getType(uri: Uri): String? = "vnd.android.cursor.item/vnd.ta.livedub.settings"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}