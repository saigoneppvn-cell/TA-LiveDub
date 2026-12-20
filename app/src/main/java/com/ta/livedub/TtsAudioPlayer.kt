package com.ta.livedub

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

class TtsAudioPlayer(private val context: Context) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private var player: MediaPlayer? = null
    private var enhancer: LoudnessEnhancer? = null
    var onSpeakingChanged: ((Boolean) -> Unit)? = null

    suspend fun prepare(server: String, text: String, voice: String, apiKey: String): File? =
        withContext(Dispatchers.IO) {
            if (server.isBlank() || text.isBlank()) return@withContext null
            val base = server.trim().trimEnd('/')
            val cloud = runCatching {
                java.net.URI(base).host?.equals("api.vieneu.io", ignoreCase = true) == true
            }.getOrDefault(false)
            if (cloud && apiKey.isBlank()) {
                android.util.Log.e("TA-LiveDub", "VieNeu Cloud requires a separate API key")
                return@withContext null
            }
            val endpoint = when {
                base.endsWith("/api/v1", true) || base.endsWith("/v1", true) -> "$base/audio/speech"
                else -> "$base/v1/audio/speech"
            }
            // Self-hosted v3 accepts WAV/PCM. Cloud v4 accepts MP3 and has retired v3.
            val format = if (cloud) "mp3" else "wav"
            val model = if (cloud) "vieneu-v4" else "vieneu-v3-turbo"
            val payload = JSONObject()
                .put("model", model)
                .put("input", text)
                .put("voice", voice)
                .put("response_format", format)
            val requestBuilder = Request.Builder()
                .url(endpoint)
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            if (apiKey.isNotBlank()) requestBuilder.header("Authorization", "Bearer $apiKey")
            runCatching {
                http.newCall(requestBuilder.build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        val detail = response.body?.string()?.take(500).orEmpty()
                        android.util.Log.e("TA-LiveDub", "VieNeu HTTP ${response.code}: $detail")
                        return@withContext null
                    }
                    val bytes = response.body?.bytes() ?: return@withContext null
                    if (bytes.isEmpty()) return@withContext null
                    File.createTempFile("ta_livedub_", if (format == "mp3") ".mp3" else ".wav", context.cacheDir)
                        .apply { writeBytes(bytes) }
                }
            }.getOrElse {
                android.util.Log.e("TA-LiveDub", "VieNeu request failed", it)
                null
            }
        }

    @Synchronized fun play(file: File?, volumePercent: Int) {
        if (file == null || !file.exists()) return
        stop()
        val gain = volumePercent.coerceIn(0, 150) / 100f
        player = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            setDataSource(file.absolutePath)
            setVolume(gain.coerceAtMost(1f), gain.coerceAtMost(1f))
            setOnPreparedListener {
                if (gain > 1f) runCatching {
                    enhancer = LoudnessEnhancer(it.audioSessionId).apply {
                        setTargetGain((2000.0 * kotlin.math.log10(gain.toDouble())).toInt())
                        enabled = true
                    }
                }
                onSpeakingChanged?.invoke(true)
                it.start()
            }
            setOnCompletionListener { releaseAudio(); file.delete() }
            setOnErrorListener { _, _, _ -> releaseAudio(); file.delete(); true }
            prepareAsync()
        }
    }

    @Synchronized fun stop() {
        player?.let {
            runCatching { if (it.isPlaying) it.stop() }
            runCatching { it.release() }
        }
        player = null
        releaseEnhancer()
        onSpeakingChanged?.invoke(false)
    }

    private fun releaseAudio() {
        runCatching { player?.release() }
        player = null
        releaseEnhancer()
        onSpeakingChanged?.invoke(false)
    }

    private fun releaseEnhancer() {
        runCatching { enhancer?.enabled = false }
        runCatching { enhancer?.release() }
        enhancer = null
    }
}
