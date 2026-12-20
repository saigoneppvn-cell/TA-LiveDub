package com.ta.livedub
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class Cue(val startMs:Long,val endMs:Long,val text:String,@Volatile var vi:String?=null)

object SubtitleParser {
 private val http=OkHttpClient.Builder().connectTimeout(8,TimeUnit.SECONDS).readTimeout(12,TimeUnit.SECONDS).build()
 fun fetch(url:String,sourceLang:String="Auto"):List<Cue> {
  var clean=url.replace(Regex("&fmt=[^&]*"),"").replace(Regex("\\?fmt=[^&]*&?"),"?")
  if(sourceLang!="Auto") {
   val lang=sourceLang.lowercase()
   clean=if(Regex("[?&]lang=[^&]*").containsMatchIn(clean)) clean.replace(Regex("([?&])lang=[^&]*"),"\$1lang=$lang")
   else clean+(if(clean.contains("?"))"&" else "?")+"lang=$lang"
  }
  val jsonUrl=clean+(if(clean.contains("?"))"&" else "?")+"fmt=json3"
  val req=Request.Builder().url(jsonUrl).header("User-Agent","com.google.android.youtube").build()
  http.newCall(req).execute().use { r ->
   if(!r.isSuccessful) return emptyList()
   val events=JSONObject(r.body?.string().orEmpty()).optJSONArray("events")?:return emptyList()
   return buildList {
    for(i in 0 until events.length()) {
     val e=events.optJSONObject(i)?:continue
     val segs=e.optJSONArray("segs")?:continue
     val t=buildString { for(j in 0 until segs.length()) append(segs.optJSONObject(j)?.optString("utf8").orEmpty()) }.replace("\\n"," ").trim()
     if(t.isNotBlank()) { val start=e.optLong("tStartMs"); val duration=e.optLong("dDurationMs",2500L).coerceAtLeast(500L); add(Cue(start,start+duration,t)) }
    }
   }.sortedBy { it.startMs }
  }
 }
}