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
class TtsAudioPlayer(private val context:Context) {
 private val http=OkHttpClient.Builder().connectTimeout(8,TimeUnit.SECONDS).readTimeout(40,TimeUnit.SECONDS).build()
 private var player:MediaPlayer?=null
 private var enhancer:LoudnessEnhancer?=null
 var onSpeakingChanged:((Boolean)->Unit)?=null
 suspend fun prepare(server:String,text:String,voice:String):File?=withContext(Dispatchers.IO) {
  if(server.isBlank()||text.isBlank()) return@withContext null
  val json=JSONObject().put("model","vieneu-v3-turbo").put("input",text).put("voice",voice).put("response_format","mp3")
  val req=Request.Builder().url(server.trimEnd('/')+"/v1/audio/speech").post(json.toString().toRequestBody("application/json".toMediaType())).build()
  runCatching { http.newCall(req).execute().use { r ->
   if(!r.isSuccessful) return@withContext null
   val bytes=r.body?.bytes()?:return@withContext null
   File.createTempFile("ta_livedub_",".mp3",context.cacheDir).apply { writeBytes(bytes) }
  }}.getOrNull()
 }
 @Synchronized fun play(file:File?,volumePercent:Int) {
  if(file==null||!file.exists()) return
  stop()
  val gain=volumePercent.coerceIn(0,150)/100f
  player=MediaPlayer().apply {
   setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
   setDataSource(file.absolutePath); setVolume(gain.coerceAtMost(1f),gain.coerceAtMost(1f))
   setOnPreparedListener {
    if(gain>1f) runCatching { enhancer=LoudnessEnhancer(it.audioSessionId).apply { setTargetGain((2000.0*kotlin.math.log10(gain.toDouble())).toInt()); enabled=true } }
    onSpeakingChanged?.invoke(true); it.start()
   }
   setOnCompletionListener { releaseAudio(); file.delete() }
   setOnErrorListener { _,_,_ -> releaseAudio(); file.delete(); true }
   prepareAsync()
  }
 }
 @Synchronized fun stop() {
  player?.let { runCatching { if(it.isPlaying) it.stop() }; runCatching { it.release() } }; player=null; releaseEnhancer(); onSpeakingChanged?.invoke(false)
 }
 private fun releaseAudio() { runCatching { player?.release() }; player=null; releaseEnhancer(); onSpeakingChanged?.invoke(false) }
 private fun releaseEnhancer() { runCatching { enhancer?.enabled=false }; runCatching { enhancer?.release() }; enhancer=null }
}
