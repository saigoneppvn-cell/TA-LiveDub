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
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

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
                if (name.isBlank()) continue
                if (name !in candidates) candidates += name
            }
            // No preferred model family or hard-coded model name: preserve Google's returned order.
            if (candidates.isEmpty()) {
                throw IllegalStateException("Google không trả về model nào hỗ trợ generateContent.")
            }
            candidates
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
        val cleanModel = model.removePrefix("models/").trim()
        val base = if (context.packageName == "com.ta.livedub") {
            ConfigContract.loadFromPrefs(context)
        } else {
            ModuleSettings.current
        }
        val updated = base.copy(geminiKey = key, geminiModel = cleanModel)
        ModuleSettings.current = updated
        ConfigContract.saveFromHostApp(context, updated)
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

    private fun translationText(body: String): String {
        val root = JSONObject(body)
        val candidates = root.optJSONArray("candidates")
            ?: throw IllegalStateException(
                root.optJSONObject("promptFeedback")?.optString("blockReason")
                    ?.takeIf { !it.isNullOrBlank() }
                    ?.let { "Gemini chặn nội dung: $it" }
                    ?: "Gemini không trả về candidates: ${body.take(500)}"
            )
        if (candidates.length() == 0) throw IllegalStateException("Gemini trả về danh sách bản dịch rỗng.")
        val content = candidates.optJSONObject(0)?.optJSONObject("content")
            ?: throw IllegalStateException("Gemini không trả về nội dung bản dịch.")
        val parts = content.optJSONArray("parts") ?: JSONArray()
        val translated = buildString {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                append(part.optString("text"))
            }
        }.trim()
        if (translated.isBlank()) throw IllegalStateException("Gemini trả về nội dung trống.")
        return translated
    }

    private fun translateWithModel(model: String, key: String, prompt: String): String {
        generate(model, key, prompt).use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw apiError(response.code, body)
            return translationText(body)
        }
    }

    fun translate(context: Context, text: String, key: String, lang: String): String {
        require(key.isNotBlank()) { "Chưa có Gemini API key. Mở bảng ♫ hoặc Cài đặt để nhập key." }
        require(text.isNotBlank()) { "Phụ đề đầu vào đang trống." }
        val prompt = if (lang.isBlank() || lang.equals("Auto", ignoreCase = true)) {
            "Auto-detect the source language of this subtitle and translate it into concise, natural Vietnamese for voice dubbing. Preserve proper names and specialist terminology. Return only the Vietnamese translation. Text: $text"
        } else {
            "Translate this subtitle from $lang into concise, natural Vietnamese for voice dubbing. Preserve proper names and specialist terminology. Return only the Vietnamese translation. Text: $text"
        }
        var model = ModuleSettings.current.geminiModel.ifBlank {
            ConfigContract.loadFromProvider(context).geminiModel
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
        } catch (e: Exception) {
            android.util.Log.e("TA-LiveDub", "Gemini translation failed", e)
            throw e
        }
    }
}
