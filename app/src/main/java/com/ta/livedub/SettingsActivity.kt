package com.ta.livedub

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.*
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

class SettingsActivity : Activity() {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply {
            setColor(Color.rgb(25, 45, 39)); cornerRadius = dp(20).toFloat()
            setStroke(dp(1), 0x33FFFFFF)
        }
        elevation = dp(3).toFloat()
    }
    private fun label(value: String, size: Float = 13f) = TextView(this).apply {
        text = value; textSize = size; setTextColor(Color.WHITE)
    }
    private fun addCard(root: LinearLayout, title: String): LinearLayout {
        val c = card()
        c.addView(label(title, 16f))
        root.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        return c
    }
    private fun edit(value: String, hintText: String, secret: Boolean = false) = EditText(this).apply {
        setSingleLine()
        hint = hintText
        setText(value)
        if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(17, 56, 44)
        window.navigationBarColor = Color.rgb(5, 10, 9)
        val s = ConfigContract.loadFromPrefs(this)
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(28), dp(18), dp(24))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(17,56,44), Color.rgb(9,24,20), Color.rgb(5,10,9)))
        }
        scroll.addView(root)
        root.addView(label("TA-LiveDub", 26f))
        root.addView(label("Flow subtitle translation & synchronized Vietnamese dubbing"))
        root.addView(label("● LSPatch Active").apply {
            setTextColor(0xFF6EE7B7.toInt()); setPadding(0, dp(8), 0, dp(18))
        })

        val server = edit(s.serverUrl, "Base URL: http://host:8000/v1")
        val vieneuKey = edit(s.vieneuApiKey, "VieNeu API key (vn_sk_…)", true)
        val status = label("Chưa kiểm tra")
        val serverCard = addCard(root, "1. VieNeu TTS Server")
        serverCard.addView(server)
        serverCard.addView(vieneuKey)
        serverCard.addView(Button(this).apply {
            text = "Kiểm tra kết nối"
            setOnClickListener {
                status.text = "Đang kiểm tra..."
                thread {
                    val result = runCatching {
                        val base = server.text.toString().trim().trimEnd('/')
                        val endpoint = if (base.endsWith("/v1", true)) "$base/models" else "$base/v1/models"
                        val conn = URL(endpoint).openConnection() as HttpURLConnection
                        conn.connectTimeout = 5000
                        conn.readTimeout = 5000
                        conn.requestMethod = "GET"
                        if (vieneuKey.text.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${vieneuKey.text}")
                        val code = conn.responseCode
                        conn.disconnect()
                        if (code in 200..299) "Kết nối thành công (HTTP $code)"
                        else "Máy chủ trả về HTTP $code"
                    }.getOrElse { "Kết nối thất bại: ${it.message}" }
                    runOnUiThread { status.text = result }
                }
            }
        })
        serverCard.addView(status)

        val geminiKey = edit(s.geminiKey, "Gemini API Key", true)
        val keyCard = addCard(root, "2. Gemini API Key (dịch phụ đề)")
        keyCard.addView(geminiKey)
        val geminiStatus = label("Trạng thái: Chưa kiểm tra").apply {
            setTextColor(0xFFFFD166.toInt())
            setPadding(0, dp(8), 0, 0)
        }
        lateinit var geminiCheckButton: Button
        geminiCheckButton = Button(this).apply {
            text = "XÁC NHẬN KẾT NỐI GEMINI"
            setOnClickListener {
                val key = geminiKey.text.toString().trim()
                if (key.isBlank()) {
                    geminiStatus.text = "KẾT NỐI THẤT BẠI — Chưa nhập Gemini API Key"
                    geminiStatus.setTextColor(0xFFFF6B6B.toInt())
                    return@setOnClickListener
                }
                text = "ĐANG KIỂM TRA..."
                isEnabled = false
                geminiStatus.text = "Trạng thái: Đang xác thực API key và quyền dùng model..."
                geminiStatus.setTextColor(0xFFFFD166.toInt())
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
                        if (code in 200..299) {
                            "KẾT NỐI THÀNH CÔNG — Gemini API key hợp lệ, model gemini-2.0-flash phản hồi."
                        } else {
                            val detail = runCatching {
                                JSONObject(response).optJSONObject("error")?.optString("message").orEmpty()
                            }.getOrDefault("")
                            "KẾT NỐI THẤT BẠI — HTTP $code${if (detail.isNotBlank()) ": $detail" else ""}"
                        }
                    }.getOrElse { "KẾT NỐI THẤT BẠI — ${it.message ?: "Không thể kết nối tới Google Gemini"}" }
                    runOnUiThread {
                        geminiStatus.text = result
                        geminiStatus.setTextColor(
                            if (result.startsWith("KẾT NỐI THÀNH CÔNG")) 0xFF6EE7B7.toInt()
                            else 0xFFFF6B6B.toInt()
                        )
                        geminiCheckButton.text = "XÁC NHẬN KẾT NỐI GEMINI"
                        geminiCheckButton.isEnabled = true
                    }
                }
            }
        }
        keyCard.addView(geminiCheckButton)
        keyCard.addView(geminiStatus)

        val voice = edit(s.voice, "Voice ID đúng theo máy chủ VieNeu")
        val voiceCard = addCard(root, "3. Giọng đọc và ngôn ngữ")
        voiceCard.addView(label("Voice ID (lấy từ danh sách giọng của máy chủ)"))
        voiceCard.addView(voice)
        val lang = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Auto", "EN", "JA", "ZH", "KO"))
            setSelection(listOf("Auto", "EN", "JA", "ZH", "KO").indexOf(s.sourceLang).coerceAtLeast(0))
        }
        voiceCard.addView(label("Ngôn ngữ phụ đề"))
        voiceCard.addView(lang)

        fun volumeCard(title: String, value: Int, max: Int): SeekBar {
            val c = addCard(root, title)
            val valueLabel = label("$value%")
            val seek = SeekBar(this).apply { this.max = max; progress = value }
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    valueLabel.text = "$progress%"
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
            c.addView(valueLabel); c.addView(seek)
            return seek
        }
        val original = volumeCard("4. Âm lượng âm thanh gốc", s.originalVolume, 100)
        val dub = volumeCard("Âm lượng lồng tiếng (tối đa 150%)", s.ttsVolume, 150)
        val overlay = Switch(this).apply {
            text = "Bật giao diện nổi"; setTextColor(Color.WHITE); isChecked = s.overlayEnabled
        }
        addCard(root, "5. Giao diện").addView(overlay)

        root.addView(Button(this).apply {
            text = "LƯU CẤU HÌNH"
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.rgb(16, 185, 129)); cornerRadius = dp(16).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) }
            setOnClickListener {
                ConfigContract.saveToPrefs(this@SettingsActivity, DubSettings(
                    serverUrl = server.text.toString(),
                    geminiKey = geminiKey.text.toString(),
                    voice = voice.text.toString().trim().ifBlank { "Mai Anh" },
                    sourceLang = listOf("Auto", "EN", "JA", "ZH", "KO")[lang.selectedItemPosition],
                    originalVolume = original.progress,
                    ttsVolume = dub.progress,
                    overlayEnabled = overlay.isChecked,
                    vieneuApiKey = vieneuKey.text.toString()
                ))
                Toast.makeText(this@SettingsActivity, "Đã lưu cấu hình", Toast.LENGTH_SHORT).show()
            }
        })
        setContentView(scroll)
    }
}
