package com.ta.livedub

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10

class TtsAudioPlayer(private val context: Context) {
    private val modelManager = KorvaModelManager(context)
    private val engine by lazy { KorvaTtsEngine(modelManager) }
    private var player: MediaPlayer? = null
    private var enhancer: LoudnessEnhancer? = null
    var onSpeakingChanged: ((Boolean) -> Unit)? = null
    var onPlaybackError: ((String) -> Unit)? = null

    suspend fun prepare(text: String, voice: String): File = withContext(Dispatchers.IO) {
        require(text.isNotBlank()) { "Nội dung tiếng Việt sau dịch đang trống." }
        check(modelManager.ready()) { "Chưa tải đủ mô hình KorvaTTS và dữ liệu giọng đọc. Vào Cài đặt để tải mô hình." }
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val (audio, sampleRate) = engine.synthesize(text, voice)
        android.util.Log.i("TA-LiveDub", "Korva synthesis chars=" + text.length + " durationMs=" + (android.os.SystemClock.elapsedRealtime() - startedAt))
        check(audio.isNotEmpty() && audio.any { kotlin.math.abs(it) > 1e-6f }) {
            "KorvaTTS không tạo được âm thanh cho câu dịch."
        }
        val file = File.createTempFile("ta_korva_", ".wav", context.cacheDir)
        try {
            writeWav(file, audio, sampleRate)
            check(file.length() > 44L) { "Tệp âm thanh lồng tiếng không hợp lệ." }
            file
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
    }

    private fun writeWav(file: File, audio: FloatArray, sampleRate: Int) {
        val dataBytes = audio.size * 2
        RandomAccessFile(file, "rw").use { raf ->
            raf.writeBytes("RIFF"); raf.writeIntLE(36 + dataBytes); raf.writeBytes("WAVE")
            raf.writeBytes("fmt "); raf.writeIntLE(16); raf.writeShortLE(1); raf.writeShortLE(1)
            raf.writeIntLE(sampleRate); raf.writeIntLE(sampleRate * 2); raf.writeShortLE(2); raf.writeShortLE(16)
            raf.writeBytes("data"); raf.writeIntLE(dataBytes)
            val buffer = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
            audio.forEach { value ->
                if (buffer.remaining() < 2) { raf.write(buffer.array(), 0, buffer.position()); buffer.clear() }
                buffer.putShort((value.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            }
            if (buffer.position() > 0) raf.write(buffer.array(), 0, buffer.position())
        }
    }

    private fun RandomAccessFile.writeIntLE(v: Int) {
        write(v and 255); write((v shr 8) and 255); write((v shr 16) and 255); write((v shr 24) and 255)
    }
    private fun RandomAccessFile.writeShortLE(v: Int) { write(v and 255); write((v shr 8) and 255) }

    @Synchronized fun play(file: File?, volumePercent: Int) {
        if (file == null || !file.exists()) return
        stop()
        val gain = volumePercent.coerceIn(0, 150) / 100f
        player = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            setDataSource(file.absolutePath)
            setVolume(gain.coerceAtMost(1f), gain.coerceAtMost(1f))
            setOnPreparedListener {
                if (gain > 1f) runCatching {
                    enhancer = LoudnessEnhancer(it.audioSessionId).apply {
                        setTargetGain((2000.0 * log10(gain.toDouble())).toInt()); enabled = true
                    }
                }
                onSpeakingChanged?.invoke(true); it.start()
            }
            setOnCompletionListener { releaseAudio(); file.delete() }
            setOnErrorListener { _, what, extra ->
                android.util.Log.e("TA-LiveDub", "MediaPlayer playback error what=$what extra=$extra")
                onPlaybackError?.invoke("Không phát được âm thanh lồng tiếng (MediaPlayer $what/$extra).")
                releaseAudio(); file.delete(); true
            }
            try {
                prepareAsync()
            } catch (t: Throwable) {
                android.util.Log.e("TA-LiveDub", "MediaPlayer prepare failed", t)
                onPlaybackError?.invoke("Không khởi tạo được phát âm thanh: " + (t.message ?: t.javaClass.simpleName))
                releaseAudio(); file.delete()
            }
        }
    }

    @Synchronized fun stop() {
        player?.let { runCatching { if (it.isPlaying) it.stop() }; runCatching { it.release() } }
        player = null; releaseEnhancer(); onSpeakingChanged?.invoke(false)
    }
    private fun releaseAudio() {
        runCatching { player?.release() }; player = null; releaseEnhancer(); onSpeakingChanged?.invoke(false)
    }
    private fun releaseEnhancer() {
        runCatching { enhancer?.enabled = false }; runCatching { enhancer?.release() }; enhancer = null
    }
}
