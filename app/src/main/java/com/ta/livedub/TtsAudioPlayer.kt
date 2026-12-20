package com.ta.livedub
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
class TtsAudioPlayer(private val context:Context) {
 private val http=OkHttpClient()
 private var player:MediaPlayer?=null
 var duckingPercent=20
 var ttsVolumePercent=100
 fun speak(base:String,text:String,voice:String) {
  if(base.isBlank()||text.isBlank()) return
  val body=JSONObject().put("model","vieneu-v3-turbo").put("input",text).put("voice",voice).put("response_format","mp3")
  val req=Request.Builder().url(base.trimEnd('/')+"/v1/audio/speech").post(body.toString().toRequestBody("application/json".toMediaType())).build()
  runCatching { http.newCall(req).execute().use { r ->
   if(!r.isSuccessful) return
   val f=File.createTempFile("livedub_",".mp3",context.cacheDir); f.writeBytes(r.body?.bytes()?:return)
   stop()
   player=MediaPlayer().apply {
    setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
    setDataSource(f.absolutePath); val g=(ttsVolumePercent.coerceIn(0,100)/100f); setVolume(g,g)
    setOnCompletionListener { f.delete(); release(); player=null }; prepare(); start()
   }
  }}
 }
 fun stop(){ player?.let { runCatching { if(it.isPlaying) it.stop() }; runCatching { it.release() } }; player=null }
}
