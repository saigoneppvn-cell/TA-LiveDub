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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object DubController {
    private const val TAG = "TA-LiveDub"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var appContext: android.content.Context? = null
    @Volatile private var modelManager: KorvaModelManager? = null
    @Volatile private var cues: List<Cue> = emptyList()
    @Volatile private var capturedTracks: List<CaptionTrack> = emptyList()
    @Volatile private var active = false
    @Volatile private var playing = false
    @Volatile private var videoPosition = 0L
    @Volatile private var previousPosition = 0L
    @Volatile private var lastCapture = ""
    @Volatile private var lastCaptionUrl = ""
    @Volatile private var lastAllowLangOverride = true
    @Volatile private var lastSubtitleHeaders: Map<String, String> = emptyMap()
    @Volatile private var settings = DubSettings()
    @Volatile private var activePlayer: Any? = null
    @Volatile private var lastAppliedPlayer: Any? = null
    @Volatile private var lastAppliedGain: Float = -1f
    @Volatile private var ttsSpeaking = false

    private var tts: TtsAudioPlayer? = null
    private val prepared = ConcurrentHashMap<Int, File>()
    private val preparing = ConcurrentHashMap.newKeySet<Int>()
    private val fetching = ConcurrentHashMap.newKeySet<String>()
    private val modelBusy = AtomicBoolean(false)
    private val lastScheduled = AtomicLong(-1)
    private var observer: ContentObserver? = null

    fun attach(activity: Activity) {
        val ctx = activity.applicationContext
        appContext = ctx
        if (modelManager == null) modelManager = KorvaModelManager(ctx)
        if (tts == null) {
            tts = TtsAudioPlayer(ctx).also {
                it.onSpeakingChanged = { speaking -> ttsSpeaking = speaking; applyPlayerVolume() }
                it.onPlaybackError = { message ->
                    main.post { if (active) GlassOverlayManager.show("LỖI PHÁT GIỌNG: $message") }
                }
            }
        }
        reloadSettings()
        if (observer == null) {
            observer = object : ContentObserver(main) {
                override fun onChange(selfChange: Boolean) { reloadSettings() }
            }
            runCatching {
                activity.contentResolver.registerContentObserver(ConfigContract.SETTINGS_URI, true, observer!!)
            }
        }

        val readyNow = modelManager?.ready() == true
        if (!readyNow) {
            trySyncModelInBackground()
        }

        if (settings.overlayEnabled) {
            GlassOverlayManager.attach(activity, settings, readyNow) { setDubbingActive(it) }
            GlassOverlayManager.onOriginalVolumeChanged = { value ->
                settings = settings.copy(originalVolume = value.coerceIn(0, 100))
                ModuleSettings.current = settings
                ConfigContract.saveFromHostApp(ctx, settings)
                applyPlayerVolume()
            }
            GlassOverlayManager.onTtsVolumeChanged = { value ->
                settings = settings.copy(ttsVolume = value.coerceIn(0, 150))
                ModuleSettings.current = settings
                ConfigContract.saveFromHostApp(ctx, settings)
            }
            GlassOverlayManager.onVoiceChanged = { value ->
                if (value in KorvaModelManager.VOICES) {
                    settings = settings.copy(voice = value)
                    ModuleSettings.current = settings
                    ConfigContract.saveFromHostApp(ctx, settings)
                }
            }
            GlassOverlayManager.onLanguageChanged = { value ->
                settings = settings.copy(sourceLang = value)
                ModuleSettings.current = settings
                ConfigContract.saveFromHostApp(ctx, settings)
                lastCapture = ""
                val best = selectBestTrack(capturedTracks, value)
                if (best != null) {
                    capture(best.url, force = true, allowLangOverride = false)
                } else {
                    lastCaptionUrl.takeIf { it.isNotBlank() }?.let {
                        capture(it, force = true, allowLangOverride = true)
                    }
                }
            }
            GlassOverlayManager.onGeminiKeySaved = { key ->
                saveGeminiKeyFromOverlay(key)
            }
            GlassOverlayManager.onDownloadModelRequested = {
                downloadOrSyncModelFromOverlay()
            }
        }
    }

    private fun trySyncModelInBackground() {
        val mgr = modelManager ?: return
        if (!modelBusy.compareAndSet(false, true)) return
        scope.launch {
            try {
                val synced = mgr.syncFromProviderIfNeeded { msg ->
                    main.post { GlassOverlayManager.updateModelStatus(msg, ready = false, busy = true) }
                }
                main.post {
                    GlassOverlayManager.updateModelStatus(
                        if (synced) "● Mô hình KorvaTTS sẵn sàng" else "Chưa có mô hình trên FlowTube",
                        ready = synced,
                        busy = false
                    )
                }
            } finally {
                modelBusy.set(false)
            }
        }
    }

    private fun saveGeminiKeyFromOverlay(key: String) {
        val ctx = appContext ?: return
        if (key.isBlank()) {
            GlassOverlayManager.show("Gemini API Key không được để trống")
            return
        }
        settings = settings.copy(geminiKey = key, geminiModel = "")
        ModuleSettings.current = settings
        ConfigContract.saveFromHostApp(ctx, settings)
        GlassOverlayManager.show("Đang kiểm tra Gemini API Key…")
        scope.launch {
            val res = runCatching { TranslationClient.discoverAndVerify(key) }
            main.post {
                if (res.isSuccess) {
                    val model = res.getOrThrow()
                    settings = settings.copy(geminiKey = key, geminiModel = model)
                    ModuleSettings.current = settings
                    ConfigContract.saveFromHostApp(ctx, settings)
                    GlassOverlayManager.show("Đã kết nối Gemini ($model)")
                } else {
                    val msg = res.exceptionOrNull()?.message ?: "Không xác định"
                    GlassOverlayManager.show("Lỗi Gemini Key: ${msg.take(90)}")
                }
            }
        }
    }

    private fun downloadOrSyncModelFromOverlay() {
        val mgr = modelManager ?: return
        if (!modelBusy.compareAndSet(false, true)) return
        main.post {
            GlassOverlayManager.updateModelStatus("Đang đồng bộ / tải mô hình…", ready = false, busy = true)
        }
        scope.launch {
            try {
                val synced = mgr.syncFromProviderIfNeeded { msg ->
                    main.post { GlassOverlayManager.updateModelStatus(msg, ready = false, busy = true) }
                }
                if (!synced) {
                    mgr.download { msg ->
                        main.post { GlassOverlayManager.updateModelStatus(msg, ready = false, busy = true) }
                    }
                }
                val ok = mgr.ready()
                main.post {
                    GlassOverlayManager.updateModelStatus(
                        if (ok) "● Mô hình KorvaTTS sẵn sàng" else "Tải mô hình chưa hoàn tất",
                        ready = ok,
                        busy = false
                    )
                    if (ok) GlassOverlayManager.show("KorvaTTS đã sẵn sàng!")
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Overlay model download failed", t)
                main.post {
                    GlassOverlayManager.updateModelStatus(
                        "Lỗi tải: ${(t.message ?: t.javaClass.simpleName).take(60)}",
                        ready = mgr.ready(),
                        busy = false
                    )
                }
            } finally {
                modelBusy.set(false)
            }
        }
    }

    private fun reloadSettings() {
        val ctx = appContext ?: return
        settings = ConfigContract.loadFromProvider(ctx)
        ModuleSettings.current = settings
        main.post { GlassOverlayManager.updateGeminiKey(settings.geminiKey) }
        Log.i(TAG, "Config loaded overlay=${settings.overlayEnabled} voice=${settings.voice} lang=${settings.sourceLang} hasKey=${settings.geminiKey.isNotBlank()}")
    }

    fun onSubtitleRequestCaptured(url: String, headers: Map<String, String>) {
        if (url.contains("timedtext", true)) {
            lastSubtitleHeaders = headers.toMap()
            if (lastCaptionUrl.isBlank()) {
                lastCaptionUrl = url
                lastAllowLangOverride = true
            }
            Log.i(TAG, "Subtitle request headers captured count=${lastSubtitleHeaders.size}")
        }
    }

    fun onCaptionTracksCaptured(tracks: List<CaptionTrack>, source: String) {
        if (tracks.isEmpty()) return
        capturedTracks = tracks
        reloadSettings()
        val chosen = selectBestTrack(tracks, settings.sourceLang) ?: return
        Log.i(TAG, "Selected caption track lang=${chosen.languageTag} asr=${chosen.isAutoGenerated} defaultAudio=${chosen.isDefaultAudio} from $source (total=${tracks.size})")
        lastCaptionUrl = chosen.url
        lastAllowLangOverride = false
        if (!settings.overlayEnabled) {
            Log.i(TAG, "Subtitle URL retained; overlay processing is disabled")
            return
        }
        capture(chosen.url, force = false, allowLangOverride = false)
    }

    fun onSubtitleUrlCaptured(urlStr: String, source: String) {
        if (urlStr == lastCapture) return
        Log.i(TAG, "Subtitle captured source=$source")
        lastCaptionUrl = urlStr
        lastAllowLangOverride = true
        reloadSettings()
        if (!settings.overlayEnabled) {
            Log.i(TAG, "Subtitle URL retained; overlay processing is disabled")
            return
        }
        capture(urlStr, force = false, allowLangOverride = true)
    }

    private fun selectBestTrack(tracks: List<CaptionTrack>, sourceLang: String): CaptionTrack? {
        if (tracks.isEmpty()) return null
        val pool = tracks.filterNot { it.isTranslated }.ifEmpty { tracks }

        if (!sourceLang.equals("Auto", ignoreCase = true) && sourceLang.isNotBlank()) {
            val target = sourceLang.lowercase()
            val exact = pool.filter {
                val tag = it.languageTag.lowercase()
                tag == target || tag.startsWith("$target-")
            }
            if (exact.isNotEmpty()) {
                return exact.firstOrNull { !it.isAutoGenerated } ?: exact.first()
            }
        }

        val defaultAudio = pool.filter { it.isDefaultAudio }
        if (defaultAudio.isNotEmpty()) {
            return defaultAudio.firstOrNull { !it.isAutoGenerated }
                ?: defaultAudio.firstOrNull { it.isDefaultCaption }
                ?: defaultAudio.first()
        }

        val asr = pool.firstOrNull { it.isAutoGenerated }
        if (asr != null && asr.languageTag.isNotBlank()) {
            val base = asr.languageTag.substringBefore('-').lowercase()
            val authoredSameLang = pool.firstOrNull {
                !it.isAutoGenerated && (it.languageTag.lowercase() == base || it.languageTag.lowercase().startsWith("$base-"))
            }
            return authoredSameLang ?: asr
        }

        return pool.firstOrNull { !it.isAutoGenerated } ?: pool.first()
    }

    fun capture(url: String, force: Boolean = false, allowLangOverride: Boolean = lastAllowLangOverride) {
        if (url.isBlank()) return
        if (!force && url == lastCapture && cues.isNotEmpty()) return
        if (!fetching.add(url)) return
        lastCaptionUrl = url
        lastAllowLangOverride = allowLangOverride
        main.post { if (active) GlassOverlayManager.show("ĐANG TẢI PHỤ ĐỀ…") }
        scope.launch {
            try {
                val found = runCatching {
                    SubtitleParser.fetch(url, settings.sourceLang, lastSubtitleHeaders, allowLangOverride)
                }.getOrElse {
                    Log.w(TAG, "Subtitle fetch failed; URL can be retried", it)
                    emptyList()
                }
                if (found.isNotEmpty()) {
                    lastCapture = url
                    cues = found
                    prepared.values.forEach { it.delete() }
                    prepared.clear(); preparing.clear(); lastScheduled.set(-1)
                    Log.i(TAG, "Loaded ${found.size} subtitle cues")
                    main.post {
                        GlassOverlayManager.updateDiagnostics("Đã bắt ${found.size} dòng", activePlayer != null)
                        if (active) GlassOverlayManager.show("ĐÃ BẮT ĐƯỢC ${found.size} DÒNG PHỤ ĐỀ")
                    }
                    if (active) found.indices.take(5).forEach(::prepareCue)
                } else {
                    if (lastCapture == url) lastCapture = ""
                    Log.w(TAG, "No subtitle cues parsed from captured URL; next capture may retry")
                    main.post {
                        GlassOverlayManager.updateDiagnostics("0 dòng (lỗi tải/đọc)", activePlayer != null)
                        if (active) GlassOverlayManager.show("CHƯA ĐỌC ĐƯỢC PHỤ ĐỀ — ĐANG CHỜ TÍN HIỆU MỚI")
                    }
                }
            } finally {
                fetching.remove(url)
            }
        }
    }

    fun setDubbingActive(on: Boolean) {
        active = on
        if (!on) {
            tts?.stop()
            prepared.values.forEach { it.delete() }
            prepared.clear(); preparing.clear(); lastScheduled.set(-1)
            applyPlayerVolume()
            main.post { GlassOverlayManager.show("LỒNG TIẾNG: TẮT") }
            return
        }

        reloadSettings()
        applyPlayerVolume()

        val mgr = modelManager
        if (mgr != null && !mgr.ready()) {
            main.post { GlassOverlayManager.show("ĐANG KIỂM TRA MÔ HÌNH KORVATTS…") }
            scope.launch {
                val synced = mgr.syncFromProviderIfNeeded { msg ->
                    main.post { GlassOverlayManager.updateModelStatus(msg, ready = false, busy = true) }
                }
                main.post {
                    GlassOverlayManager.updateModelStatus(
                        if (synced) "● Mô hình KorvaTTS sẵn sàng" else "Chưa có mô hình trên FlowTube",
                        ready = synced,
                        busy = false
                    )
                    if (!synced) {
                        active = false
                        GlassOverlayManager.setToggleState(false)
                        GlassOverlayManager.openPanel(true)
                        GlassOverlayManager.show("CHƯA CÓ MÔ HÌNH KORVATTS — BẤM TẢI TRONG BẢNG ♫")
                    } else if (settings.geminiKey.isBlank()) {
                        active = false
                        GlassOverlayManager.setToggleState(false)
                        GlassOverlayManager.openPanel(true)
                        GlassOverlayManager.show("CHƯA CÓ GEMINI API KEY — NHẬP TRONG BẢNG ♫")
                    } else {
                        startDubbingPipeline()
                    }
                }
            }
            return
        }

        if (settings.geminiKey.isBlank()) {
            active = false
            main.post {
                GlassOverlayManager.setToggleState(false)
                GlassOverlayManager.openPanel(true)
                GlassOverlayManager.show("CHƯA CÓ GEMINI API KEY — NHẬP TRONG BẢNG ♫")
            }
            return
        }

        startDubbingPipeline()
    }

    private fun startDubbingPipeline() {
        main.post { GlassOverlayManager.show("ĐANG KHỞI ĐỘNG LỒNG TIẾNG…") }
        if (cues.isNotEmpty()) {
            cues.indices.take(5).forEach(::prepareCue)
            main.post { GlassOverlayManager.show("LỒNG TIẾNG BẬT — ĐÃ CÓ ${cues.size} DÒNG PHỤ ĐỀ") }
        } else {
            val cachedUrl = lastCaptionUrl
            if (cachedUrl.isNotBlank()) {
                capture(cachedUrl, force = true, allowLangOverride = lastAllowLangOverride)
            } else {
                main.post { GlassOverlayManager.show("ĐANG CHỜ FLOW PHÁT PHỤ ĐỀ…") }
                Log.w(TAG, "Dubbing enabled but no subtitle URL has been captured yet")
            }
        }
    }

    fun onVideoPosition(positionMs: Long, isPlaying: Boolean) {
        val position = positionMs.coerceAtLeast(0)
        if (position + 700 < previousPosition) lastScheduled.set(-1)
        previousPosition = position; videoPosition = position; playing = isPlaying
        if (!isPlaying) {
            lastScheduled.set(-1)
            if (ttsSpeaking) tts?.stop()
        }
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
                    if (active && playing && videoPosition <= cue.endMs + 500) {
                        GlassOverlayManager.show(cue.vi.orEmpty())
                        tts?.play(file, settings.ttsVolume)
                    } else {
                        file.delete()
                    }
                }, delay)
            }
        }
        if (position > cue.endMs + 300) {
            main.post { if (active && !ttsSpeaking) GlassOverlayManager.show("") }
        }
    }

    fun registerPlayer(player: Any) {
        if (activePlayer !== player) {
            activePlayer = player
            applyPlayerVolume()
            val subInfo = if (cues.isNotEmpty()) "Đã bắt ${cues.size} dòng" else if (lastCaptionUrl.isNotBlank()) "Đã bắt URL" else "Đang chờ"
            main.post { GlassOverlayManager.updateDiagnostics(subInfo, true) }
        }
    }

    private fun applyPlayerVolume() {
        val gain = if (ttsSpeaking && active) settings.originalVolume.coerceIn(0, 100) / 100f else 1f
        val player = activePlayer ?: return
        if (player === lastAppliedPlayer && gain == lastAppliedGain) return
        val apply = Runnable {
            runCatching {
                XposedHelpers.callMethod(player, "setVolume", gain)
                lastAppliedPlayer = player
                lastAppliedGain = gain
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) apply.run() else main.post(apply)
    }

    private fun prepareCue(index: Int) {
        if (index !in cues.indices || prepared.containsKey(index) || !preparing.add(index)) return
        scope.launch {
            try {
                val cue = cues[index]
                val translateStarted = android.os.SystemClock.elapsedRealtime()
                if (cue.vi == null) {
                    main.post { if (active) GlassOverlayManager.show("ĐANG DỊCH PHỤ ĐỀ…") }
                }
                val translated = cue.vi ?: TranslationClient.translate(
                    appContext ?: return@launch,
                    cue.text,
                    settings.geminiKey,
                    settings.sourceLang
                ).also { cue.vi = it }
                Log.i(TAG, "Translation cue=$index ms=${android.os.SystemClock.elapsedRealtime() - translateStarted} chars=${translated.length}")
                val file = tts?.prepare(translated, settings.voice)
                    ?: error("Bộ phát giọng đọc chưa được khởi tạo.")
                prepared[index] = file
                Log.i(TAG, "Prepared dubbed audio cue=$index chars=${translated.length} bytes=${file.length()}")
            } catch (t: Throwable) {
                Log.e(TAG, "Cue preparation failed index=$index", t)
                val reason = (t.message ?: t.javaClass.simpleName).take(110)
                main.post { if (active) GlassOverlayManager.show("KHÔNG TẠO ĐƯỢC GIỌNG: $reason") }
            } finally {
                preparing.remove(index)
            }
        }
    }
}
