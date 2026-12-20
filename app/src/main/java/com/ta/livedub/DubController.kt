package com.ta.livedub

import android.app.Activity
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.util.Log
import de.robv.android.xposed.XposedHelpers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

object DubController {
    private const val TAG = "TA-LiveDub"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var appContext: android.content.Context? = null
    @Volatile private var cues: List<Cue> = emptyList()
    @Volatile private var active = false
    @Volatile private var playing = false
    @Volatile private var videoPosition = 0L
    @Volatile private var previousPosition = 0L
    @Volatile private var lastCapture = ""
    @Volatile private var lastCaptionUrl = ""
    @Volatile private var lastSubtitleHeaders: Map<String, String> = emptyMap()
    @Volatile private var settings = DubSettings()
    @Volatile private var activePlayer: Any? = null
    @Volatile private var ttsSpeaking = false
    private var tts: TtsAudioPlayer? = null
    private val prepared = ConcurrentHashMap<Int, File>()
    private val preparing = ConcurrentHashMap.newKeySet<Int>()
    private val fetching = ConcurrentHashMap.newKeySet<String>()
    private val lastScheduled = AtomicLong(-1)
    private var observer: ContentObserver? = null

    fun attach(activity: Activity) {
        appContext = activity.applicationContext
        if (tts == null) tts = TtsAudioPlayer(activity.applicationContext).also {
            it.onSpeakingChanged = { speaking -> ttsSpeaking = speaking; applyPlayerVolume() }
            it.onPlaybackError = { message -> main.post { if (active) GlassOverlayManager.show("LỖI PHÁT GIỌNG: $message") } }
        }
        reloadSettings()
        if (observer == null) {
            observer = object : ContentObserver(main) { override fun onChange(selfChange: Boolean) { reloadSettings() } }
            runCatching { activity.contentResolver.registerContentObserver(ConfigContract.SETTINGS_URI, true, observer!!) }
        }
        if (settings.overlayEnabled) {
            GlassOverlayManager.attach(activity, settings) { setDubbingActive(it) }
            GlassOverlayManager.onOriginalVolumeChanged = { value -> settings = settings.copy(originalVolume = value.coerceIn(0, 100)); applyPlayerVolume() }
            GlassOverlayManager.onTtsVolumeChanged = { value -> settings = settings.copy(ttsVolume = value.coerceIn(0, 150)) }
            GlassOverlayManager.onVoiceChanged = { value -> if (value in KorvaModelManager.VOICES) settings = settings.copy(voice = value) }
            GlassOverlayManager.onLanguageChanged = { value ->
                settings = settings.copy(sourceLang = value)
                lastCaptionUrl.takeIf { it.isNotBlank() }?.let { lastCapture = ""; capture(it) }
            }
        }
    }

    private fun reloadSettings() {
        val ctx = appContext ?: return
        settings = ConfigContract.loadFromProvider(ctx); ModuleSettings.current = settings
        Log.i(TAG, "Config loaded overlay=${settings.overlayEnabled} voice=${settings.voice} lang=${settings.sourceLang}")
    }
    fun onSubtitleRequestCaptured(url: String, headers: Map<String, String>) {
        if (url.contains("timedtext", true)) {
            lastCaptionUrl = url
            lastSubtitleHeaders = headers.toMap()
            Log.i(TAG, "Subtitle request headers captured count=" + lastSubtitleHeaders.size)
        }
    }
    fun onSubtitleUrlCaptured(urlStr: String, source: String) {
        if (urlStr == lastCapture) return
        Log.i(TAG, "Subtitle captured source=$source"); lastCaptionUrl = urlStr; reloadSettings()
        if (!settings.overlayEnabled) {
            Log.i(TAG, "Subtitle URL retained; overlay processing is disabled")
            return
        }
        capture(urlStr)
    }
    fun capture(url: String, force: Boolean = false) {
        if (url.isBlank()) return
        if (!force && url == lastCapture && cues.isNotEmpty()) return
        if (!fetching.add(url)) return
        lastCaptionUrl = url
        main.post { if (active) GlassOverlayManager.show("ĐANG TẢI PHỤ ĐỀ…") }
        scope.launch {
            try {
                val found = runCatching { SubtitleParser.fetch(url, settings.sourceLang, lastSubtitleHeaders) }
                    .getOrElse { Log.w(TAG, "Subtitle fetch failed; URL can be retried", it); emptyList() }
                if (found.isNotEmpty()) {
                    lastCapture = url
                    cues = found
                    prepared.values.forEach { it.delete() }
                    prepared.clear(); preparing.clear(); lastScheduled.set(-1)
                    Log.i(TAG, "Loaded ${found.size} subtitle cues")
                    main.post { if (active) GlassOverlayManager.show("ĐÃ BẮT ĐƯỢC ${found.size} DÒNG PHỤ ĐỀ") }
                    if (active) found.indices.take(5).forEach(::prepareCue)
                } else {
                    if (lastCapture == url) lastCapture = ""
                    Log.w(TAG, "No subtitle cues parsed from captured URL; next capture may retry")
                    main.post { if (active) GlassOverlayManager.show("CHƯA ĐỌC ĐƯỢC PHỤ ĐỀ — ĐANG CHỜ TÍN HIỆU MỚI") }
                }
            } finally {
                fetching.remove(url)
            }
        }
    }
    fun setDubbingActive(on: Boolean) {
        active = on
        if (!on) {
            tts?.stop(); prepared.values.forEach { it.delete() }; prepared.clear(); preparing.clear(); lastScheduled.set(-1)
            applyPlayerVolume(); main.post { GlassOverlayManager.show("LỒNG TIẾNG: TẮT") }
        } else {
            applyPlayerVolume()
            main.post { GlassOverlayManager.show("ĐANG KHỞI ĐỘNG LỒNG TIẾNG…") }
            if (cues.isNotEmpty()) {
                cues.indices.take(5).forEach(::prepareCue)
                main.post { GlassOverlayManager.show("LỒNG TIẾNG BẬT — ĐÃ CÓ ${cues.size} DÒNG PHỤ ĐỀ") }
            } else {
                val cachedUrl = lastCaptionUrl
                if (cachedUrl.isNotBlank()) capture(cachedUrl, force = true)
                else {
                    main.post { GlassOverlayManager.show("ĐANG CHỜ FLOW PHÁT PHỤ ĐỀ…") }
                    Log.w(TAG, "Dubbing enabled but no subtitle URL has been captured yet")
                }
            }
        }
    }
    fun onVideoPosition(positionMs: Long, isPlaying: Boolean) {
        val position = positionMs.coerceAtLeast(0)
        if (position + 700 < previousPosition) lastScheduled.set(-1)
        previousPosition = position; videoPosition = position; playing = isPlaying
        if (!isPlaying) { lastScheduled.set(-1); if (ttsSpeaking) tts?.stop() }
        if (!active || !isPlaying || cues.isEmpty()) return
        val index = cues.indexOfLast { it.startMs <= position }
        if (index < 0) return
        for (i in index..minOf(index + 4, cues.lastIndex)) prepareCue(i)
        val cue = cues[index]
        if (position <= cue.endMs + 200 && lastScheduled.get() != index.toLong()) {
            val file = prepared.remove(index)
            if (file != null) {
                lastScheduled.set(index.toLong())
                val delay = (cue.startMs - position - 500).coerceAtLeast(0)
                main.postDelayed({
                    if (active && playing && videoPosition <= cue.endMs + 500) { GlassOverlayManager.show(cue.vi.orEmpty()); tts?.play(file, settings.ttsVolume) }
                    else file.delete()
                }, delay)
            }
        }
        if (position > cue.endMs + 300) main.post { GlassOverlayManager.show("") }
    }
    fun registerPlayer(player: Any) { activePlayer = player; applyPlayerVolume() }
    private fun applyPlayerVolume() {
        val gain = if (ttsSpeaking && active) settings.originalVolume.coerceIn(0, 100) / 100f else 1f
        activePlayer?.let { runCatching { XposedHelpers.callMethod(it, "setVolume", gain) } }
    }
    private fun prepareCue(index: Int) {
        if (index !in cues.indices || prepared.containsKey(index) || !preparing.add(index)) return
        scope.launch {
            try {
                val cue = cues[index]
                val translateStarted = android.os.SystemClock.elapsedRealtime()
                main.post { if (active) GlassOverlayManager.show("ĐANG DỊCH PHỤ ĐỀ…") }
                val translated = cue.vi ?: TranslationClient.translate(appContext ?: return@launch, cue.text, settings.geminiKey, settings.sourceLang).also { cue.vi = it }
                main.post { if (active) GlassOverlayManager.show("ĐÃ DỊCH — ĐANG TẠO GIỌNG…") }
                Log.i(TAG, "Translation cue=" + index + " ms=" + (android.os.SystemClock.elapsedRealtime() - translateStarted) + " chars=" + translated.length)
                val file = tts?.prepare(translated, settings.voice)
                    ?: error("Bộ phát giọng đọc chưa được khởi tạo.")
                prepared[index] = file
                Log.i(TAG, "Prepared dubbed audio cue=" + index + " chars=" + translated.length + " bytes=" + file.length())
            } catch (t: Throwable) {
                Log.e(TAG, "Cue preparation failed index=$index", t)
                val reason = (t.message ?: t.javaClass.simpleName).take(110)
                main.post { if (active) GlassOverlayManager.show("KHÔNG TẠO ĐƯỢC GIỌNG: $reason") }
            }
            finally { preparing.remove(index) }
        }
    }
}
