package com.ta.livedub
import android.app.Activity
import kotlinx.coroutines.*
object DubController {
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
 private var cues:List<Cue> = emptyList()
 private var active=false
 private var tts:TtsAudioPlayer?=null
 var geminiKey=""
 var serverUrl="http://192.168.1.100:8000"
 var voice="nam"
 var sourceLang="Auto"
 fun attach(a:Activity) {
  if(tts==null) tts=TtsAudioPlayer(a.applicationContext)
  GlassOverlayManager.attach(a)
  GlassOverlayManager.onToggle={ active=it; if(!it) tts?.stop() else playAll() }
 }
 fun capture(url:String) { scope.launch { runCatching { SubtitleParser.fetch(url) }.onSuccess { cues=it; if(active) playAll() } } }
 private fun playAll() { scope.launch {
  for(c in cues) {
   if(!active) break
   val vi=c.vi ?: TranslationClient.translate(c.text,geminiKey,sourceLang).also { c.vi=it }
   withContext(Dispatchers.Main){ GlassOverlayManager.show(vi) }
   tts?.speak(serverUrl,vi,voice)
  }
 } }
}
