package com.ta.livedub
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class Cue(val startMs:Long,val endMs:Long,val text:String,@Volatile var vi:String?=null)

object SubtitleParser {
 private val http=OkHttpClient.Builder().connectTimeout(8,TimeUnit.SECONDS).readTimeout(12,TimeUnit.SECONDS).build()
 fun fetch(url:String,sourceLang:String="Auto",forwardHeaders:Map<String,String> = emptyMap()):List<Cue> {
  val clean = withoutQueryParameter(url, "fmt")
  val localized = if(sourceLang=="Auto") clean else withQueryParameter(clean, "lang", sourceLang.lowercase())
  val jsonUrl = withQueryParameter(localized, "fmt", "json3")
  val builder = Request.Builder().url(jsonUrl)
   builder.header("User-Agent", forwardHeaders.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: "com.google.android.youtube")
   builder.header("Accept","application/json,text/plain,*/*")
   builder.header("Accept-Language", forwardHeaders.entries.firstOrNull { it.key.equals("Accept-Language", true) }?.value ?: "vi,en-US;q=0.9,en;q=0.8")
   forwardHeaders.forEach { (name, value) ->
    if (name.isNotBlank() && value.isNotBlank() && name.lowercase() in setOf("cookie","authorization","referer","origin")) {
     builder.header(name, value)
    }
   }
   val req = builder.build()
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
 private fun withoutQueryParameter(rawUrl:String,name:String):String {
  val hash=rawUrl.indexOf('#')
  val base=if(hash>=0) rawUrl.substring(0,hash) else rawUrl
  val fragment=if(hash>=0) rawUrl.substring(hash) else ""
  val q=base.indexOf('?')
  if(q<0) return rawUrl
  val path=base.substring(0,q)
  val kept=base.substring(q+1).split('&').filter { it.isNotEmpty() && it.substringBefore('=')!=name }
  return path+(if(kept.isEmpty()) "" else "?"+kept.joinToString("&"))+fragment
 }

 private fun withQueryParameter(rawUrl:String,name:String,value:String):String {
  val clean=withoutQueryParameter(rawUrl,name)
  val hash=clean.indexOf('#')
  val base=if(hash>=0) clean.substring(0,hash) else clean
  val fragment=if(hash>=0) clean.substring(hash) else ""
  return base+(if(base.contains('?')) "&" else "?")+name+"="+java.net.URLEncoder.encode(value,"UTF-8")+fragment
 }
}