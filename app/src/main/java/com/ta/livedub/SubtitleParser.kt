package com.ta.livedub
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
data class Cue(val startMs: Long, val endMs: Long, val text: String, var vi: String? = null)
object SubtitleParser {
 private val http = OkHttpClient()
 fun fetch(url: String): List<Cue> {
  val u = if (url.contains("fmt=")) url.replace(Regex("fmt=[^&]+"), "fmt=json3") else "$url&fmt=json3"
  http.newCall(Request.Builder().url(u).build()).execute().use { r ->
   if (!r.isSuccessful) return emptyList()
   val events = JSONObject(r.body?.string().orEmpty()).optJSONArray("events") ?: return emptyList()
   return buildList {
    for (i in 0 until events.length()) {
     val e = events.optJSONObject(i) ?: continue
     val segs = e.optJSONArray("segs") ?: continue
     val t = buildString { for (j in 0 until segs.length()) append(segs.optJSONObject(j)?.optString("utf8").orEmpty()) }.replace("\\n"," ").trim()
     if (t.isNotBlank()) { val s=e.optLong("tStartMs"); add(Cue(s,s+e.optLong("dDurationMs",2500),t)) }
    }
   }.sortedBy { it.startMs }
  }
 }
}
