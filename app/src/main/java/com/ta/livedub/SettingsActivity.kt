package com.ta.livedub

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class SettingsActivity : Activity() {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply { setColor(Color.rgb(25, 45, 39)); cornerRadius = dp(20).toFloat(); setStroke(dp(1), 0x33FFFFFF) }
        elevation = dp(3).toFloat()
    }
    private fun label(value: String, size: Float = 13f) = TextView(this).apply { text = value; textSize = size; setTextColor(Color.WHITE) }
    private fun addCard(root: LinearLayout, title: String): LinearLayout {
        val c = card()
        c.addView(label(title, 16f))
        root.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        return c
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
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(17,56,44), Color.rgb(9,24,20), Color.rgb(5,10,9)))
        }
        scroll.addView(root)
        root.addView(label("TA-LiveDub", 26f))
        root.addView(label("Flow subtitle translation & synchronized Vietnamese dubbing"))
        root.addView(label("● LSPatch Active").apply { setTextColor(0xFF6EE7B7.toInt()); setPadding(0, dp(8), 0, dp(18)) })

        val server = EditText(this).apply { setSingleLine(); hint = "VieNeu-TTS v3 Turbo Server URL"; setText(s.serverUrl) }
        val status = label("Chưa kiểm tra")
        val serverCard = addCard(root, "1. VieNeu-TTS Server")
        serverCard.addView(server)
        serverCard.addView(Button(this).apply {
            text = "Kiểm tra kết nối"
            setOnClickListener {
                status.text = "Đang kiểm tra..."
                thread {
                    val result = runCatching {
                        val endpoint = server.text.toString().trimEnd('/') + "/models"
                        val conn = URL(endpoint).openConnection() as HttpURLConnection
                        conn.connectTimeout = 4000; conn.readTimeout = 4000; conn.requestMethod = "GET"
                        val code = conn.responseCode; conn.disconnect()
                        if (code in 200..299) "Đã kết nối (HTTP $code)" else "Máy chủ trả về HTTP $code"
                    }.getOrElse { "Kết nối thất bại: ${it.message}" }
                    runOnUiThread { status.text = result }
                }
            }
        })
        serverCard.addView(status)

        val key = EditText(this).apply { hint = "Gemini API Key"; setSingleLine(); inputType = 129; setText(s.geminiKey) }
        val keyCard = addCard(root, "2. Gemini API Key")
        keyCard.addView(key)
        keyCard.addView(Button(this).apply { text = "Hiện / Ẩn"; setOnClickListener { key.inputType = if (key.inputType == 129) 1 else 129 } })

        val voice = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, listOf("nam", "bac", "trung"))
            setSelection(listOf("nam", "bac", "trung").indexOf(s.voice).coerceAtLeast(0))
        }
        val lang = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Auto", "EN", "JA", "ZH", "KO"))
            setSelection(listOf("Auto", "EN", "JA", "ZH", "KO").indexOf(s.sourceLang).coerceAtLeast(0))
        }
        val voiceCard = addCard(root, "3. Giọng đọc và ngôn ngữ")
        voiceCard.addView(label("Giọng VieNeu")); voiceCard.addView(voice)
        voiceCard.addView(label("Ngôn ngữ phụ đề")); voiceCard.addView(lang)

        fun volumeCard(title: String, value: Int, max: Int): Pair<LinearLayout, SeekBar> {
            val c = addCard(root, title)
            val valueLabel = label("$value%")
            val seek = SeekBar(this).apply { this.max = max; progress = value }
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) { valueLabel.text = "$progress%" }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
            c.addView(valueLabel); c.addView(seek)
            return c to seek
        }
        val original = volumeCard("4. Âm lượng âm thanh gốc", s.originalVolume, 100).second
        val dub = volumeCard("Âm lượng lồng tiếng (tối đa 150%)", s.ttsVolume, 150).second
        val overlay = Switch(this).apply { text = "Bật giao diện nổi"; setTextColor(Color.WHITE); isChecked = s.overlayEnabled }
        addCard(root, "5. Giao diện").addView(overlay)

        root.addView(Button(this).apply {
            text = "LƯU CẤU HÌNH"
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.rgb(16, 185, 129)); cornerRadius = dp(16).toFloat() }
            layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) }
            setOnClickListener {
                ConfigContract.saveToPrefs(this@SettingsActivity, DubSettings(
                    server.text.toString(), key.text.toString(),
                    listOf("nam", "bac", "trung")[voice.selectedItemPosition],
                    listOf("Auto", "EN", "JA", "ZH", "KO")[lang.selectedItemPosition],
                    original.progress, dub.progress, overlay.isChecked
                ))
                Toast.makeText(this@SettingsActivity, "Đã lưu cấu hình", Toast.LENGTH_SHORT).show()
            }
        })
        setContentView(scroll)
    }
}
