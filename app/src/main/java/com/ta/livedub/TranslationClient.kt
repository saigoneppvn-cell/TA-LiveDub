package com.ta.livedub
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
object TranslationClient {
 const val MODEL_ID = "gemini-3.8-flash"
 private val http=OkHttpClient.Builder().connectTimeout(8,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS).build()
 fun translate(text:String,key:String,lang:String):String {
  if(key.isBlank()) return text
  val prompt="Translate this subtitle into concise natural Vietnamese for dubbing. Preserve names and specialist terminology. Source language: $lang. Return only the Vietnamese translation. Text: $text"
  val body=JSONObject().put("contents",JSONArray().put(JSONObject().put("parts",JSONArray().put(JSONObject().put("text",prompt)))))
  val req=Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/$MODEL_ID:generateContent?key=$key")
   .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
  return runCatching { http.newCall(req).execute().use { r ->
   if(!r.isSuccessful) return text
   JSONObject(r.body?.string().orEmpty()).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text").trim()
  }}.getOrDefault(text)
 }
}
