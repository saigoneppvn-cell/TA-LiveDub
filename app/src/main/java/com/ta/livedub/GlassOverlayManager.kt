package com.ta.livedub

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView

object GlassOverlayManager {
    var onOriginalVolumeChanged: ((Int) -> Unit)? = null
    var onTtsVolumeChanged: ((Int) -> Unit)? = null
    var onVoiceChanged: ((String) -> Unit)? = null
    var onLanguageChanged: ((String) -> Unit)? = null
    var onGeminiKeySaved: ((String) -> Unit)? = null
    var onDownloadModelRequested: (() -> Unit)? = null
    var onToggleRequested: ((Boolean) -> Unit)? = null

    private var subtitle: TextView? = null
    private var panelContainer: ScrollView? = null
    private var panel: LinearLayout? = null
    private var layer: FrameLayout? = null
    private var host: Activity? = null
    private var toggleButton: TextView? = null
    private var panelToggleBtn: Button? = null
    private var modelStatusText: TextView? = null
    private var diagStatusText: TextView? = null
    private var downloadModelButton: Button? = null
    private var geminiKeyInput: EditText? = null
    private var lastSubtitleText: String = ""

    fun attach(a: Activity, s: DubSettings, modelReady: Boolean, onToggle: (Boolean) -> Unit) {
        onToggleRequested = onToggle
        val decor = a.window.decorView as? FrameLayout ?: return
        if (layer?.parent === decor) {
            updateGeminiKey(s.geminiKey)
            updateModelStatus(
                if (modelReady) "● Mô hình KorvaTTS sẵn sàng" else "Chưa có mô hình trên FlowTube",
                modelReady
            )
            return
        }
        host = a
        val root = FrameLayout(a)
        layer = root
        decor.addView(root, FrameLayout.LayoutParams(-1, -1))

        // 1. Subtitle bar at bottom
        subtitle = TextView(a).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(a, 14), dp(a, 8), dp(a, 14), dp(a, 8))
            background = glass("#9918201D", "#33FFFFFF", 16f)
            maxLines = 3
            visibility = View.GONE
        }
        root.addView(
            subtitle,
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                setMargins(dp(a, 24), 0, dp(a, 24), dp(a, 24))
            }
        )

        // 2. Settings panel (added BEFORE floating button so button stays on top)
        val contentPanel = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12))
        }
        panel = contentPanel

        val scroll = ScrollView(a).apply {
            background = glass("#F018201D", "#66FFFFFF", 20f)
            visibility = View.GONE
            elevation = dp(a, 10).toFloat()
            isClickable = true
            addView(contentPanel, FrameLayout.LayoutParams(-1, -2))
        }
        panelContainer = scroll

        // Header row with title and Close button
        val header = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(a, 8))
        }
        header.addView(TextView(a).apply {
            text = "TA-LiveDub"
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(Button(a).apply {
            text = "✕ Đóng"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = glass("#44FFFFFF", "#66FFFFFF", 12f)
            setPadding(dp(a, 10), dp(a, 2), dp(a, 10), dp(a, 2))
            minHeight = 0
            minimumHeight = 0
            setOnClickListener { openPanel(false) }
        }, LinearLayout.LayoutParams(-2, dp(a, 32)))
        contentPanel.addView(header)

        // Diagnostic status line
        val diag = TextView(a).apply {
            text = "Phụ đề: Đang chờ · Player: Đang chờ"
            setTextColor(Color.parseColor("#FF93C5FD"))
            textSize = 11f
            setPadding(0, 0, 0, dp(a, 8))
        }
        diagStatusText = diag
        contentPanel.addView(diag)

        // Dubbing ON/OFF button inside panel
        val pToggle = Button(a).apply {
            text = "▶ Bật lồng tiếng"
            textSize = 13f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = glass("#FF10B981", "#33FFFFFF", 12f)
            setOnClickListener {
                val next = toggleButton?.tag != true
                setToggleState(next)
                onToggleRequested?.invoke(next)
                if (next) openPanel(false)
            }
        }
        panelToggleBtn = pToggle
        contentPanel.addView(pToggle, LinearLayout.LayoutParams(-1, dp(a, 40)).apply {
            bottomMargin = dp(a, 10)
        })

        addSpinner(a, contentPanel, "Ngôn ngữ gốc", listOf("Auto", "EN", "JA", "ZH", "KO"), s.sourceLang) {
            onLanguageChanged?.invoke(it)
        }
        addSpinner(a, contentPanel, "Giọng KorvaTTS", KorvaModelManager.VOICES.keys.toList(), s.voice) {
            onVoiceChanged?.invoke(it)
        }
        addSlider(a, contentPanel, "Âm thanh gốc", s.originalVolume, 100) {
            onOriginalVolumeChanged?.invoke(it)
        }
        addSlider(a, contentPanel, "Âm thanh lồng tiếng", s.ttsVolume, 150) {
            onTtsVolumeChanged?.invoke(it)
        }

        contentPanel.addView(TextView(a).apply {
            text = "Gemini API Key"
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(0, dp(a, 8), 0, dp(a, 4))
        })
        val keyInput = EditText(a).apply {
            setSingleLine(true)
            textSize = 12f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#99FFFFFF"))
            hint = "Nhập Gemini API Key..."
            setText(s.geminiKey)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(dp(a, 10), dp(a, 8), dp(a, 10), dp(a, 8))
            background = glass("#33000000", "#44FFFFFF", 10f)
        }
        geminiKeyInput = keyInput
        contentPanel.addView(keyInput, LinearLayout.LayoutParams(-1, -2))

        val saveKeyBtn = Button(a).apply {
            text = "Lưu Gemini Key"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = glass("#FF0284C7", "#33FFFFFF", 10f)
            setPadding(dp(a, 8), dp(a, 4), dp(a, 8), dp(a, 4))
            setOnClickListener {
                onGeminiKeySaved?.invoke(keyInput.text.toString().trim())
            }
        }
        contentPanel.addView(saveKeyBtn, LinearLayout.LayoutParams(-1, dp(a, 36)).apply {
            topMargin = dp(a, 6)
        })

        val mStatus = TextView(a).apply {
            text = if (modelReady) "● Mô hình KorvaTTS sẵn sàng" else "Chưa có mô hình trên FlowTube"
            setTextColor(if (modelReady) Color.parseColor("#FF34D399") else Color.parseColor("#FFFBBF24"))
            textSize = 12f
            setPadding(0, dp(a, 10), 0, dp(a, 4))
        }
        modelStatusText = mStatus
        contentPanel.addView(mStatus)

        val dlBtn = Button(a).apply {
            text = if (modelReady) "Kiểm tra lại mô hình" else "Tải / Đồng bộ KorvaTTS"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = glass("#FF059669", "#33FFFFFF", 10f)
            setPadding(dp(a, 8), dp(a, 4), dp(a, 8), dp(a, 4))
            setOnClickListener {
                onDownloadModelRequested?.invoke()
            }
        }
        downloadModelButton = dlBtn
        contentPanel.addView(dlBtn, LinearLayout.LayoutParams(-1, dp(a, 36)).apply {
            topMargin = dp(a, 4)
        })

        root.addView(
            scroll,
            FrameLayout.LayoutParams(dp(a, 270), -2, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(a, 88)
                marginEnd = dp(a, 12)
                bottomMargin = dp(a, 24)
            }
        )

        // 3. Floating ♫ toggle pill (added LAST with higher elevation so it is always clickable)
        val button = TextView(a).apply {
            text = "♫"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            elevation = dp(a, 16).toFloat()
            background = glass("#801E2623", "#55FFFFFF", 18f)
            setOnClickListener {
                val on = tag != true
                setToggleState(on)
                onToggle(on)
            }
            setOnLongClickListener {
                togglePanel()
                true
            }
        }
        toggleButton = button
        val bp = FrameLayout.LayoutParams(dp(a, 56), dp(a, 40), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(a, 44)
            marginEnd = dp(a, 12)
        }
        root.addView(button, bp)

        button.setOnTouchListener(object : View.OnTouchListener {
            var x = 0f
            var y = 0f
            var sx = 0f
            var sy = 0f
            var moved = false
            var longPressed = false
            val handler = Handler(Looper.getMainLooper())
            val longPress = Runnable {
                longPressed = true
                togglePanel()
            }

            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        x = e.rawX; y = e.rawY; sx = v.x; sy = v.y
                        moved = false; longPressed = false
                        handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (kotlin.math.abs(e.rawX - x) > dp(a, 6) || kotlin.math.abs(e.rawY - y) > dp(a, 6)) {
                            moved = true
                        }
                        if (moved) {
                            handler.removeCallbacks(longPress)
                            v.x = (sx + e.rawX - x).coerceIn(0f, (root.width - v.width).toFloat())
                            v.y = (sy + e.rawY - y).coerceIn(0f, (root.height - v.height).toFloat())
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        handler.removeCallbacks(longPress)
                        if (!moved && !longPressed) v.performClick()
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        handler.removeCallbacks(longPress)
                    }
                }
                return true
            }
        })
    }

    private fun togglePanel() {
        val p = panelContainer ?: return
        p.visibility = if (p.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    fun openPanel(open: Boolean) {
        panelContainer?.visibility = if (open) View.VISIBLE else View.GONE
    }

    fun setToggleState(on: Boolean) {
        toggleButton?.apply {
            tag = on
            background = glass("#801E2623", if (on) "#FF10B981" else "#55FFFFFF", 18f)
        }
        panelToggleBtn?.apply {
            text = if (on) "⏹ Tắt lồng tiếng" else "▶ Bật lồng tiếng"
            background = glass(if (on) "#FFDC2626" else "#FF10B981", "#33FFFFFF", 12f)
        }
    }

    fun updateDiagnostics(subtitleInfo: String, playerConnected: Boolean) {
        diagStatusText?.text = "Phụ đề: $subtitleInfo · Player: ${if (playerConnected) "Đã kết nối" else "Chưa phát"}"
    }

    fun updateGeminiKey(key: String) {
        val input = geminiKeyInput ?: return
        if (input.text.toString() != key && key.isNotBlank()) {
            input.setText(key)
        }
    }

    fun updateModelStatus(text: String, ready: Boolean, busy: Boolean = false) {
        modelStatusText?.apply {
            this.text = text
            setTextColor(
                when {
                    ready -> Color.parseColor("#FF34D399")
                    busy -> Color.parseColor("#FF93C5FD")
                    else -> Color.parseColor("#FFFBBF24")
                }
            )
        }
        downloadModelButton?.apply {
            isEnabled = !busy
            this.text = when {
                busy -> "Đang xử lý…"
                ready -> "Mô hình đã sẵn sàng"
                else -> "Tải / Đồng bộ KorvaTTS"
            }
        }
    }

    private fun addSpinner(
        a: Activity,
        b: LinearLayout,
        title: String,
        items: List<String>,
        selected: String,
        changed: (String) -> Unit
    ) {
        b.addView(TextView(a).apply { text = title; setTextColor(Color.WHITE); textSize = 12f })
        val adapter = object : ArrayAdapter<String>(a, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(Color.WHITE)
                v.textSize = 14f
                return v
            }
        }
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        b.addView(Spinner(a).apply {
            this.adapter = adapter
            val initialIdx = items.indexOf(selected).coerceAtLeast(0)
            setSelection(initialIdx)
            var initialized = false
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) {}
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (!initialized) {
                        initialized = true
                        return
                    }
                    changed(items[position])
                }
            }
        })
    }

    private fun addSlider(a: Activity, b: LinearLayout, title: String, value: Int, max: Int, changed: (Int) -> Unit) {
        val label = TextView(a).apply { text = "$title: $value%"; setTextColor(Color.WHITE); textSize = 12f }
        b.addView(label)
        b.addView(SeekBar(a).apply {
            this.max = max
            progress = value
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seek: SeekBar?, v: Int, user: Boolean) {
                    label.text = "$title: $v%"
                    if (user) changed(v)
                }
                override fun onStartTrackingTouch(seek: SeekBar?) {}
                override fun onStopTrackingTouch(seek: SeekBar?) {}
            })
        })
    }

    fun show(text: String) {
        if (text == lastSubtitleText && subtitle?.visibility == (if (text.isBlank()) View.GONE else View.VISIBLE)) return
        lastSubtitleText = text
        subtitle?.apply {
            this.text = text
            visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        }
    }

    private fun glass(fill: String, stroke: String, r: Float) = GradientDrawable().apply {
        setColor(Color.parseColor(fill))
        cornerRadius = r
        setStroke(dp(host, 1), Color.parseColor(stroke))
    }

    private fun dp(a: Activity?, v: Int) = ((a?.resources?.displayMetrics?.density ?: 1f) * v).toInt()
}
