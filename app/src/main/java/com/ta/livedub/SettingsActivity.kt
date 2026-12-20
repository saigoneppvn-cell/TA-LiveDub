package com.ta.livedub

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

class SettingsActivity : Activity() {
    private val ink = Color.rgb(28, 48, 69)
    private val secondary = Color.rgb(91, 112, 133)
    private val blue = Color.rgb(0, 122, 255)
    private val paleBlue = Color.rgb(229, 242, 255)
    private val success = Color.rgb(22, 145, 105)
    private val danger = Color.rgb(205,  sixty(),  seventy())
    private fun sixty() =  seventy()
    private fun seventy() =  seventyValue()
    private fun seventyValue() = 72
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun glassCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = GradientDrawable().apply {
            setColor(0xEFFFFFFF.toInt())
            cornerRadius = dp(24).toFloat()
            setStroke(dp(1), 0xBFFFFFFF.toInt())
        }
        elevation = dp(5).toFloat()
    }

    private fun label(value: String, size: Float = 14f, color: Int = ink) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
        }

    private fun sectionTitle(value: String) = label(value, 18f, ink).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(0, 0, 0, dp(12))
    }

    private fun addCard(root: LinearLayout, title: String): LinearLayout {
        val c = glassCard()
        c.addView(sectionTitle(title))
        root.addView(c, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(14)
        })
        return c
    }

    private fun edit(value: String, hintText: String, secret: Boolean = false) =
        EditText(this).apply {
            setSingleLine(true)
            textSize = 15f
            setTextColor(ink)
            setHintTextColor(0xFF8295A8.toInt())
            hint = hintText
            setText(value)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(0xFFF5F9FD.toInt())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0xFFD8E5F1.toInt())
            }
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

    private fun actionButton(textValue: String) = Button(this).apply {
        text = textValue
        textSize = 14f
        isAllCaps = false
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            setColor(blue)
            cornerRadius = dp(15).toFloat()
        }
        minHeight = dp(50)
        stateListAnimator = null
    }

    private fun statusLabel(value: String) = label(value, 13f, secondary).apply {
        setPadding(dp(2), dp(10), dp(2), 0)
    }

    private fun addGap(parent: LinearLayout, height: Int = 10) {
        parent.addView(View(this), LinearLayout.LayoutParams(1, dp(height)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(232, 244, 255)
        window.navigationBarColor = Color.rgb(241, 247, 253)
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val s = ConfigContract.loadFromPrefs(this)
        val scroll = ScrollView(this).apply {
            clipToPadding = false
            setPadding(0, 0, 0, dp(12))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(28))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(222, 239, 255), Color.rgb(239, 247, 255), Color.rgb(230, 243, 255))
            )
        }
        scroll.addView(root)

        root.addView(label("TA-LiveDub", 30f, ink).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        root.addView(label("Dịch phụ đề và lồng tiếng Việt đồng bộ", 14f, secondary))
        root.addView(label("● LSPatch đang hoạt động", 13f, success).apply {
            setPadding(0, dp(10), 0, dp(22))
        })

        val server = edit(s.serverUrl, "Ví dụ: http://192.168.1.100:8000/v1")
        val vieneuKey = edit(s.vieneuApiKey, "VieNeu API key (vn_sk_…)", true)
        val serverStatus = statusLabel("Trạng thái máy chủ: Chưa kiểm tra")
        val serverCard = addCard(root, "01  ·  Máy chủ VieNeu TTS")
        serverCard.addView(label("Địa chỉ máy chủ", 13f, secondary))
        addGap(serverCard, 6)
        serverCard.addView(server)
        addGap(serverCard)
        serverCard.addView(label("API key VieNeu", 13f, secondary))
        addGap(serverCard, 6)
        serverCard.addView(vieneuKey)
        addGap(serverCard, 12)
        val serverButton = actionButton("Kiểm tra kết nối")
        serverCard.addView(serverButton, LinearLayout.LayoutParams(-1, dp(50)))
        serverCard.addView(serverStatus)

        serverButton.setOnClickListener {
            val base = server.text.toString().trim().trimEnd('/')
            val apiKey = vieneuKey.text.toString().trim()
            if (base.isBlank()) {
                serverStatus.text = "Thất bại: Chưa nhập địa chỉ máy chủ."
                serverStatus.setTextColor(danger)
                return@setOnClickListener
            }
            serverButton.isEnabled = false
            serverButton.text = "Đang kiểm tra…"
            serverStatus.text = "Đang kết nối tới máy chủ…"
            serverStatus.setTextColor(secondary)
            thread {
                val result = runCatching {
                    val endpoint = if (base.endsWith("/v1", true)) "$base/models" else "$base/v1/models"
                    val conn = URL(endpoint).openConnection() as HttpURLConnection
                    conn.connectTimeout = 7000
                    conn.readTimeout = 7000
                    conn.requestMethod = "GET"
                    if (apiKey.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $apiKey")
                    val code = conn.responseCode
                    conn.disconnect()
                    if (code in 200..299) "Kết nối thành công · HTTP $code"
                    else "Máy chủ phản hồi HTTP $code. Hãy kiểm tra endpoint hoặc API key."
                }.getOrElse {
                    when (it) {
                        is SocketTimeoutException -> "Hết thời gian chờ. Kiểm tra máy chủ và cùng mạng Wi‑Fi."
                        else -> "Không thể kết nối: ${it.message ?: "Kiểm tra IP, cổng 8000 và tường lửa."}"
                    }
                }
                runOnUiThread {
                    serverStatus.text = result
                    serverStatus.setTextColor(if (result.startsWith("Kết nối thành công")) success else danger)
                    serverButton.text = "Kiểm tra kết nối"
                    serverButton.isEnabled = true
                }
            }
        }

        val geminiKey = edit(s.geminiKey, "Nhập Gemini API Key", true)
        val keyCard = addCard(root, "02  ·  Gemini API")
        keyCard.addView(label("Dùng để dịch nội dung phụ đề", 13f, secondary))
        addGap(keyCard, 7)
        keyCard.addView(geminiKey)
        val geminiStatus = statusLabel("Trạng thái: Chưa kiểm tra")
        val geminiCheckButton = actionButton("Xác nhận kết nối Gemini")
        addGap(keyCard, 12)
        keyCard.addView(geminiCheckButton, LinearLayout.LayoutParams(-1, dp(50)))
        keyCard.addView(geminiStatus)
        geminiCheckButton.setOnClickListener {
            val key = geminiKey.text.toString().trim()
            if (key.isBlank()) {
                geminiStatus.text = "Thất bại: Chưa nhập Gemini API Key."
                geminiStatus.setTextColor(danger)
                return@setOnClickListener
            }
            geminiCheckButton.text = "Đang xác thực…"
            geminiCheckButton.isEnabled = false
            geminiStatus.text = "Đang xác thực API key và quyền truy cập model…"
            geminiStatus.setTextColor(secondary)
            thread {
                val result = runCatching {
                    val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=" +
                        URLEncoder.encode(key, "UTF-8")
                    val payload = JSONObject()
                        .put("contents", JSONArray().put(JSONObject()
                            .put("parts", JSONArray().put(JSONObject().put("text", "Reply with OK.")))))
                    val conn = URL(endpoint).openConnection() as HttpURLConnection
                    conn.connectTimeout = 10000
                    conn.readTimeout = 15000
                    conn.requestMethod = "POST"
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    val response = (if (code in 200..299) conn.inputStream else conn.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    conn.disconnect()
                    if (code in 200..299) "Kết nối thành công · Gemini API đã phản hồi."
                    else {
                        val detail = runCatching {
                            JSONObject(response).optJSONObject("error")?.optString("message").orEmpty()
                        }.getOrDefault("")
                        "Kết nối thất bại · HTTP $code${if (detail.isNotBlank()) ": $detail" else ""}"
                    }
                }.getOrElse { "Kết nối thất bại · ${it.message ?: "Không thể kết nối Google Gemini."}" }
                runOnUiThread {
                    geminiStatus.text = result
                    geminiStatus.setTextColor(if (result.startsWith("Kết nối thành công")) success else danger)
                    geminiCheckButton.text = "Xác nhận kết nối Gemini"
                    geminiCheckButton.isEnabled = true
                }
            }
        }

        val voice = edit(s.voice, "Voice ID theo máy chủ VieNeu")
        val voiceCard = addCard(root, "03  ·  Giọng đọc và ngôn ngữ")
        voiceCard.addView(label("Voice ID", 13f, secondary))
        addGap(voiceCard, 6)
        voiceCard.addView(voice)
        addGap(voiceCard, 12)
        voiceCard.addView(label("Ngôn ngữ phụ đề", 13f, secondary))
        addGap(voiceCard, 6)
        val languages = listOf("Auto", "EN", "JA", "ZH", "KO")
        val lang = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, languages)
            setSelection(languages.indexOf(s.sourceLang).coerceAtLeast(0))
            backgroundTintList = ColorStateList.valueOf(blue)
        }
        voiceCard.addView(lang)

        fun volumeCard(title: String, value: Int, max: Int): SeekBar {
            val c = addCard(root, title)
            val valueLabel = label("$value%", 15f, blue)
            c.addView(valueLabel)
            val seek = SeekBar(this).apply {
                this.max = max
                progress = value
                progressTintList = ColorStateList.valueOf(blue)
                thumbTintList = ColorStateList.valueOf(blue)
                progressBackgroundTintList = ColorStateList.valueOf(0xFFD5E5F5.toInt())
            }
            c.addView(seek)
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    valueLabel.text = "$progress%"
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
            return seek
        }

        val original = volumeCard("04  ·  Âm lượng âm thanh gốc", s.originalVolume, 100)
        val dub = volumeCard("Âm lượng lồng tiếng", s.ttsVolume, 150)

        val overlayCard = addCard(root, "05  ·  Giao diện nổi")
        val overlay = Switch(this).apply {
            text = "Bật giao diện nổi"
            textSize = 14f
            setTextColor(ink)
            isChecked = s.overlayEnabled
            thumbTintList = ColorStateList.valueOf(blue)
            trackTintList = ColorStateList.valueOf(0x887DAEDC.toInt())
        }
        overlayCard.addView(overlay)

        val saveButton = actionButton("Lưu cấu hình")
        root.addView(saveButton, LinearLayout.LayoutParams(-1, dp(54)).apply {
            topMargin = dp(4)
        })
        saveButton.setOnClickListener {
            ConfigContract.saveToPrefs(this@SettingsActivity, DubSettings(
                serverUrl = server.text.toString().trim(),
                geminiKey = geminiKey.text.toString().trim(),
                voice = voice.text.toString().trim().ifBlank { "Mai Anh" },
                sourceLang = languages[lang.selectedItemPosition],
                originalVolume = original.progress,
                ttsVolume = dub.progress,
                overlayEnabled = overlay.isChecked,
                vieneuApiKey = vieneuKey.text.toString().trim()
            ))
            Toast.makeText(this@SettingsActivity, "Đã lưu cấu hình", Toast.LENGTH_SHORT).show()
        }

        setContentView(scroll)
    }
}
