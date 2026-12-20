package com.ta.livedub
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
object DubController {
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
 private val main=Handler(Looper.getMainLooper())
 @Volatile private var cues:List<Cue> = emptyList()
 @Volatile private var active=false
 @Volatile private var playing=false
 @Volatile private var videoPosition=0L
 @Volatile private var previousPosition=0L
 @Volatile private var lastCapture=""
 @Volatile private var lastCaptionUrl=""
 @Volatile private var settings=DubSettings()
 private var tts:TtsAudioPlayer?=null
 @Volatile private var activePlayer:Any?=null
 @Volatile private var ttsSpeaking=false
 private val prepared=ConcurrentHashMap<Int,File>()
 private val preparing=ConcurrentHashMap.newKeySet<Int>()
 private val lastScheduled=AtomicLong(-1)
 var originalAudioPercent:Int=20
  private set
 fun attach(a:Activity) {
  if(tts==null) tts=TtsAudioPlayer(a.applicationContext).also { player -> player.onSpeakingChanged={ speaking -> ttsSpeaking=speaking; applyPlayerVolume() } }
  settings=readSettings(a); originalAudioPercent=settings.originalVolume
  GlassOverlayManager.attach(a,settings) { setActive(it) }
  GlassOverlayManager.onOriginalVolumeChanged={ originalAudioPercent=it.coerceIn(0,100); settings=settings.copy(originalVolume=originalAudioPercent); applyPlayerVolume() }
  GlassOverlayManager.onTtsVolumeChanged={ settings=settings.copy(ttsVolume=it.coerceIn(0,150)) }
  GlassOverlayManager.onVoiceChanged={ settings=settings.copy(voice=it) }
  GlassOverlayManager.onLanguageChanged={ value ->
   if(settings.sourceLang!=value) {
    settings=settings.copy(sourceLang=value)
    val url=lastCaptionUrl
    if(url.isNotBlank()) { lastCapture=""; capture(url) }
   }
  }
 }
 private fun readSettings(a:Activity):DubSettings=runCatching {
  a.contentResolver.query(android.net.Uri.parse("content://com.ta.livedub.settings/config"),null,null,null,null)?.use { c ->
   if(c.moveToFirst()) DubSettings(c.getString(0)?: "",c.getString(1)?:"",c.getString(2)?:"nam",c.getString(3)?:"Auto",c.getInt(4),c.getInt(5)) else DubSettings()
  }?:DubSettings()
 }.getOrDefault(DubSettings())
 fun setActive(on:Boolean) {
  active=on
  if(!on) { tts?.stop(); prepared.values.forEach { it.delete() }; prepared.clear(); preparing.clear(); main.post { GlassOverlayManager.show("") } }
  else cues.indices.take(5).forEach(::prepareCue)
 }
 fun capture(url:String) {
  lastCaptionUrl=url
  if(url==lastCapture) return
  lastCapture=url
  scope.launch {
   val found=runCatching { SubtitleParser.fetch(url,settings.sourceLang) }.getOrElse { Log.w("TA-LiveDub","Caption fetch failed",it); emptyList() }
   if(found.isNotEmpty()) {
    cues=found; prepared.values.forEach { it.delete() }; prepared.clear(); preparing.clear(); lastScheduled.set(-1)
    if(active) found.indices.take(5).forEach(::prepareCue)
   }
  }
 }
 fun onVideoPosition(positionMs:Long,isPlaying:Boolean) {
  val safePosition=positionMs.coerceAtLeast(0)
  if (safePosition + 700 < previousPosition) lastScheduled.set(-1)
  previousPosition=safePosition
  videoPosition=safePosition; playing=isPlaying
  if (!isPlaying) { lastScheduled.set(-1); if(ttsSpeaking) tts?.stop() }
  if(!active||!isPlaying||cues.isEmpty()) return
  val index=cues.indexOfLast { it.startMs<=positionMs }
  if(index<0) return
  for(i in index..minOf(index+4,cues.lastIndex)) prepareCue(i)
  val cue=cues[index]
  if(positionMs<=cue.endMs+200 && lastScheduled.get()!=index.toLong()) {
   val file=prepared.remove(index)
   if(file!=null) {
    lastScheduled.set(index.toLong())
    val waitMs=(cue.startMs-positionMs).coerceAtLeast(0)
    main.postDelayed({
     if(active&&playing&&videoPosition<=cue.endMs+250) {
      GlassOverlayManager.show(cue.vi.orEmpty()); tts?.play(file,settings.ttsVolume)
     } else file.delete()
    },waitMs)
   }
  }
  if(positionMs>cue.endMs+300) main.post { GlassOverlayManager.show("") }
 }
 fun registerPlayer(player:Any) { activePlayer=player; applyPlayerVolume() }
 private fun applyPlayerVolume() {
  val gain=if(ttsSpeaking) originalAudioPercent.coerceIn(0,100)/100f else 1f
  activePlayer?.let { runCatching { de.robv.android.xposed.XposedHelpers.callMethod(it,"setVolume",gain) } }
 }
 private fun prepareCue(index:Int) {
  if(index !in cues.indices||prepared.containsKey(index)||!preparing.add(index)) return
  scope.launch {
   try {
    val cue=cues[index]
    val vi=cue.vi?:TranslationClient.translate(cue.text,settings.geminiKey,settings.sourceLang).also { cue.vi=it }
    val file=tts?.prepare(settings.serverUrl,vi,settings.voice)
    if(file!=null) prepared[index]=file
    
   } finally { preparing.remove(index) }
  }
 }
}
