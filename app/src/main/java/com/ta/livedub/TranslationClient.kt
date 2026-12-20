package com.ta.livedub

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class GeminiApiException(val httpCode: Int, detail: String) :
    Exception("HTTP $httpCode: $detail")

object TranslationClient {
    private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()
    private val excludedTerms = listOf(
        "embedding", "imagen", "veo", "tts", "audio", "whisper",
        "aqa", "robotics", "computer-use", "learnlm"
    )

    private data class ModelCandidate(val name: String) {
        val isPreview = name.lowercase().let { it.contains("preview") || it.contains("exp") }
    }

    private fun encodedKey(key: String) = URLEncoder.encode(key, "UTF-8")

    private fun apiError(code: Int, body: String): GeminiApiException {
        val detail = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: body.take(700).ifBlank { "Google không trả về thông tin lỗi." }
        return GeminiApiException(code, detail)
    }

    private fun versionParts(name: String): List<Int> =
        Regex("[0-9]+").findAll(name).map { it.value.toIntOrNull() ?: 0 }.toList()

    private fun compareVersions(a: String, b: String): Int {
        val av = versionParts(a)
        val bv = versionParts(b)
        for (i in 0 until maxOf(av.size, bv.size)) {
            val x = av.getOrElse(i) { 0 }
            val y = bv.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun newest(items: List<ModelCandidate>): ModelCandidate? =
        items.sortedWith(Comparator { a, b ->
            if (a.isPreview != b.isPreview) {
                if (a.isPreview) 1 else -1
            } else compareVersions(b.name, a.name)
        }).firstOrNull()

    private fun selectModel(models: List<ModelCandidate>): String {
        if (models.isEmpty()) {
            throw IllegalStateException("Không tìm thấy model Gemini phù hợp có generateContent.")
        }
        val flash = models.filter {
            val n = it.name.lowercase()
            n.contains("gemini-") && n.contains("flash") && !n.contains("flash-lite")
        }
        val lite = models.filter { it.name.lowercase().contains("flash-lite") }
        val pro = models.filter {
            val n = it.name.lowercase()
            n.contains("gemini-") && n.contains("pro")
        }
        return (newest(flash) ?: newest(lite) ?: newest(pro) ?: models.first()).name
    }

    private fun generate(model: String, key: String, prompt: String): okhttp3.Response {
        val normalized = model.removePrefix("models/").trim()
        val payload = JSONObject()
            .put("contents", JSONArray().put(JSONObject()
                .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
        val request = Request.Builder()
            .url("$BASE_URL/models/$normalized:generateContent?key=${encodedKey(key)}")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return http.newCall(request).execute()
    }

    /** Lists models for this API key, filters, ranks and verifies the selected model. */
    @Throws(Exception::class)
    fun discoverAndVerify(key: String): String {
        require(key.isNotBlank()) { "Chưa nhập Gemini API key." }
        val listRequest = Request.Builder()
            .url("$BASE_URL/models?key=${encodedKey(key)}")
            .get()
            .build()
        val available = http.newCall(listRequest).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw apiError(response.code, body)
            val array = JSONObject(body).optJSONArray("models") ?: JSONArray()
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val methods = item.optJSONArray("supportedGenerationMethods") ?: JSONArray()
                    val supported = (0 until methods.length()).any {
                        methods.optString(it) == "generateContent"
                    }
                    if (!supported) continue
                    val name = item.optString("name").removePrefix("models/").trim()
                    if (name.isBlank()) continue
                    if (excludedTerms.any { name.lowercase().contains(it) }) continue
                    add(ModelCandidate(name))
                }
            }
        }
        val selected = selectModel(available)
        generate(selected, key, "Reply with OK.").use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw apiError(response.code, body)
        }
        return selected
    }

    private fun saveSelectedModel(context: Context, key: String, model: String) {
        val current = ConfigContract.loadFromPrefs(context)
        ConfigContract.saveToPrefs(context, current.copy(
            geminiKey = key,
            geminiModel = model.removePrefix("models/").trim()
        ))
        ModuleSettings.current = ConfigContract.loadFromPrefs(context)
    }

    fun translate(context: Context, text: String, key: String, lang: String): String {
        if (key.isBlank()) return text
        val prompt = "Translate this subtitle into concise natural Vietnamese for dubbing. Preserve names and specialist terminology. Source language: $lang. Return only the Vietnamese translation. Text: $text"
        var model = ModuleSettings.current.geminiModel.ifBlank {
            ConfigContract.loadFromPrefs(context).geminiModel
        }
        return try {
            if (model.isBlank()) {
                model = discoverAndVerify(key)
                saveSelectedModel(context, key, model)
            }
            try {
                generate(model, key, prompt).use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw apiError(response.code, body)
                    JSONObject(body).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                        .getString("text").trim()
                }
            } catch (first: GeminiApiException) {
                if (first.httpCode != 404) throw first
                // Rediscover once and retry the translation exactly once.
                model = discoverAndVerify(key)
                saveSelectedModel(context, key, model)
                generate(model, key, prompt).use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw apiError(response.code, body)
                    JSONObject(body).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                        .getString("text").trim()
                }
            }
        } catch (_: Exception) {
            text
        }
    }
}
