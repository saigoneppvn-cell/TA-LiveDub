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
    private val excludedTerms = listOf("embedding", "imagen", "veo", "tts", "audio")

    private fun encodedKey(key: String) = URLEncoder.encode(key, "UTF-8")

    private fun apiError(code: Int, body: String): GeminiApiException {
        val detail = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: body.take(700).ifBlank { "Google không trả về thông tin lỗi." }
        return GeminiApiException(code, detail)
    }

    private fun availableModels(key: String): List<String> {
        require(key.isNotBlank()) { "Chưa nhập Gemini API key." }
        val request = Request.Builder()
            .url("$BASE_URL/models?key=${encodedKey(key)}")
            .get()
            .build()
        return http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw apiError(response.code, body)
            val array = JSONObject(body).optJSONArray("models") ?: JSONArray()
            val candidates = mutableListOf<String>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val methods = item.optJSONArray("supportedGenerationMethods") ?: JSONArray()
                val supportsGenerate = (0 until methods.length()).any {
                    methods.optString(it) == "generateContent"
                }
                if (!supportsGenerate) continue
                val name = item.optString("name").removePrefix("models/").trim()
                if (name.isBlank() || excludedTerms.any { name.contains(it, ignoreCase = true) }) continue
                if (name !in candidates) candidates += name
            }
            // Prefer common fast text models, but retain every other compatible model as fallback.
            val ordered = candidates.sortedWith(compareBy<String> {
                when {
                    it.contains("flash", true) && !it.contains("lite", true) -> 0
                    it.contains("flash-lite", true) -> 1
                    it.contains("pro", true) -> 2
                    else -> 3
                }
            })
            if (ordered.isEmpty()) {
                throw IllegalStateException("Google không trả về model nào hỗ trợ generateContent.")
            }
            ordered
        }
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

    /**
     * Try every compatible model in order. The first generateContent response with HTTP 200
     * is returned and becomes the model saved for subsequent subtitle translations.
     */
    @Throws(Exception::class)
    private fun firstWorkingModel(key: String, prompt: String): String {
        val candidates = availableModels(key)
        var lastError: Exception? = null
        for (model in candidates) {
            try {
                generate(model, key, prompt).use { response ->
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful) return model
                    lastError = apiError(response.code, body)
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("Không có model Gemini nào phản hồi thành công.")
    }

    private fun firstWorkingTranslation(
        key: String,
        prompt: String,
        skipModel: String = ""
    ): Pair<String, String> {
        val candidates = availableModels(key).filterNot { it == skipModel }
        var lastError: Exception? = null
        for (model in candidates) {
            try {
                generate(model, key, prompt).use { response ->
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful) return model to translationText(body)
                    lastError = apiError(response.code, body)
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("Không có model Gemini nào phản hồi thành công.")
    }

    /** Discover by testing each listed model until the first HTTP 200. */
    @Throws(Exception::class)
    fun discoverAndVerify(key: String): String =
        firstWorkingModel(key, "Reply with OK.")

    private fun saveSelectedModel(context: Context, key: String, model: String) {
        val current = ConfigContract.loadFromPrefs(context)
        ConfigContract.saveToPrefs(context, current.copy(
            geminiKey = key,
            geminiModel = model.removePrefix("models/").trim()
        ))
        ModuleSettings.current = ConfigContract.loadFromPrefs(context)
    }

    private fun isModelUnavailable(error: GeminiApiException): Boolean {
        if (error.httpCode == 404) return true
        val message = error.message.orEmpty().lowercase()
        return message.contains("model") && (
            message.contains("not found") ||
            message.contains("not available") ||
            message.contains("not supported") ||
            message.contains("no longer")
        )
    }

    private fun translationText(body: String): String =
        JSONObject(body).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
            .getString("text").trim()

    private fun translateWithModel(model: String, key: String, prompt: String): String {
        generate(model, key, prompt).use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw apiError(response.code, body)
            return translationText(body)
        }
    }

    fun translate(context: Context, text: String, key: String, lang: String): String {
        if (key.isBlank()) return text
        val prompt = "Translate this subtitle into concise natural Vietnamese for dubbing. Preserve names and specialist terminology. Source language: $lang. Return only the Vietnamese translation. Text: $text"
        var model = ModuleSettings.current.geminiModel.ifBlank {
            ConfigContract.loadFromPrefs(context).geminiModel
        }
        return try {
            if (model.isBlank()) {
                val (workingModel, translated) = firstWorkingTranslation(key, prompt)
                saveSelectedModel(context, key, workingModel)
                return translated
            }
            try {
                translateWithModel(model, key, prompt)
            } catch (first: GeminiApiException) {
                if (!isModelUnavailable(first)) throw first
                // Model removed/unavailable: fetch the list again and try every other candidate.
                val (replacement, translated) = firstWorkingTranslation(key, prompt, skipModel = model)
                saveSelectedModel(context, key, replacement)
                translated
            }
        } catch (_: Exception) {
            text
        }
    }
}
