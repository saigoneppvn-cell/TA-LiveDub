package com.ta.livedub

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.*
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

class SettingsActivity : Activity() {
    private val ink=Color.rgb(29,41,57)
    private val secondary=Color.rgb(105,122,142)
    private val blue=Color.rgb(0,122,255)
    private val success=Color.rgb(22,145,105)
    private val danger=Color.rgb(205,72,72)
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    private fun label(value:String,size:Float=14f,color:Int=ink)=TextView(this).apply{text=value;textSize=size;setTextColor(color)}
    private fun card(root:LinearLayout,title:String):LinearLayout {
        val c=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(20),dp(20),dp(20))
            background=GradientDrawable().apply{setColor(0xE8FFFFFF.toInt());cornerRadius=dp(26).toFloat();setStroke(dp(1),0xD9FFFFFF.toInt())}
            elevation=dp(2).toFloat()
        }
        c.addView(label(title,17f).apply{typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL);setPadding(0,0,0,dp(14))})
        root.addView(c,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(14)})
        return c
    }
    private fun button(text:String)=Button(this).apply{
        this.text=text;textSize=14f;isAllCaps=false;setTextColor(Color.WHITE)
        typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        background=GradientDrawable().apply{setColor(blue);cornerRadius=dp(18).toFloat()}
        minHeight=dp(50);stateListAnimator=null
    }
    private fun status(text:String)=label(text,13f,secondary).apply{setPadding(dp(2),dp(10),dp(2),0)}
    private fun gap(p:LinearLayout,h:Int=10){p.addView(View(this),LinearLayout.LayoutParams(1,dp(h)))}
    private fun edit(value:String,hint:String,secret:Boolean=false)=EditText(this).apply{
        setSingleLine(true);textSize=15f;setTextColor(ink);setHintTextColor(0xFF8295A8.toInt())
        this.hint=hint;setText(value);setPadding(dp(14),dp(12),dp(14),dp(12))
        background=GradientDrawable().apply{setColor(0xFFF9FCFF.toInt());cornerRadius=dp(17).toFloat();setStroke(dp(1),0xFFE1EBF5.toInt())}
        if(secret) inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor=Color.rgb(232,244,255);window.navigationBarColor=Color.rgb(241,247,253)
        window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val saved=ConfigContract.loadFromPrefs(this)
        val scroll=ScrollView(this).apply{clipToPadding=false;setPadding(0,0,0,dp(12));isFillViewport=true}
        val root=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(26),dp(18),dp(32))
            background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(Color.rgb(235,245,255),Color.rgb(246,250,255),Color.rgb(230,242,255)))
        }
        scroll.addView(root)
        root.addView(label("TA-LiveDub",32f).apply{typeface=Typeface.create("sans-serif",Typeface.BOLD)})
        root.addView(label("Dịch phụ đề · Lồng tiếng Việt đồng bộ",15f,secondary))
        root.addView(label("● LSPatch đang hoạt động",13f,success).apply{setPadding(0,dp(10),0,dp(22))})

        val manager=KorvaModelManager(this)
        val modelCard=card(root,"01  ·  KorvaTTS chạy trên thiết bị")
        modelCard.addView(label("Mô hình tiếng Việt · Không cần máy chủ TTS sau khi tải xong",13f,secondary))
        gap(modelCard,8)
        modelCard.addView(label("Dung lượng mô hình lớn (vài trăm MB). Nên dùng Wi‑Fi và chừa đủ bộ nhớ.",12f,secondary))
        val modelStatus=status(if(manager.ready()) "● Mô hình đã sẵn sàng · Có thể dùng ngoại tuyến" else "Chưa tải mô hình")
        modelCard.addView(modelStatus)
        val download=button(if(manager.ready()) "Kiểm tra / tải lại mô hình" else "Tải mô hình và 10 giọng đọc")
        gap(modelCard,10);modelCard.addView(download,LinearLayout.LayoutParams(-1,dp(50)))
        download.setOnClickListener {
            download.isEnabled=false;download.text="Đang chuẩn bị tải…";modelStatus.setTextColor(secondary)
            thread {
                val result=runCatching { runBlocking { manager.download { message -> runOnUiThread { modelStatus.text=message } } } }
                runOnUiThread {
                    if(result.isSuccess){modelStatus.text="● "+result.getOrNull().let{"Mô hình đã sẵn sàng · Dùng ngoại tuyến"};modelStatus.setTextColor(success);download.text="Mô hình đã tải"}
                    else{modelStatus.text="Tải thất bại · "+(result.exceptionOrNull()?.message?: "Lỗi không xác định");modelStatus.setTextColor(danger);download.text="Thử tải lại"}
                    download.isEnabled=true
                }
            }
        }

        val keyCard=card(root,"02  ·  Gemini API")
        keyCard.addView(label("Gemini chỉ dùng để dịch phụ đề; giọng đọc được tạo cục bộ.",13f,secondary))
        gap(keyCard,8)
        val geminiKey=edit(saved.geminiKey,"Nhập Gemini API Key",true);keyCard.addView(geminiKey)
        val geminiStatus=status("Trạng thái: Chưa kiểm tra");keyCard.addView(geminiStatus)
        val geminiCheck=button("Xác nhận kết nối Gemini")
        gap(keyCard,8);keyCard.addView(geminiCheck,LinearLayout.LayoutParams(-1,dp(50)))
        var detectedModel=saved.geminiModel
        geminiCheck.setOnClickListener {
            val key=geminiKey.text.toString().trim()
            if(key.isBlank()){geminiStatus.text="Thất bại: Chưa nhập Gemini API Key.";geminiStatus.setTextColor(danger);return@setOnClickListener}
            geminiCheck.isEnabled=false;geminiCheck.text="Đang xác thực…";geminiStatus.text="Đang kiểm tra generateContent…"
            thread {
                val result=runCatching{TranslationClient.discoverAndVerify(key)}
                runOnUiThread {
                    if(result.isSuccess){
                        detectedModel=result.getOrThrow()
                        ConfigContract.saveToPrefs(this@SettingsActivity,ConfigContract.loadFromPrefs(this@SettingsActivity).copy(geminiKey=key,geminiModel=detectedModel))
                        geminiStatus.text="Đã kết nối · "+detectedModel;geminiStatus.setTextColor(success)
                    }else{geminiStatus.text="Kết nối thất bại · "+(result.exceptionOrNull()?.message?:"Không xác định");geminiStatus.setTextColor(danger)}
                    geminiCheck.isEnabled=true;geminiCheck.text="Xác nhận kết nối Gemini"
                }
            }
        }

        val voiceCard=card(root,"03  ·  Giọng đọc KorvaTTS")
        voiceCard.addView(label("Chọn giọng đọc tiếng Việt",13f,secondary))
        val voiceIds=KorvaModelManager.VOICES.keys.toList()
        val voiceNames=KorvaModelManager.VOICES.values.toList()
        val voiceSpinner=Spinner(this).apply{
            adapter=ArrayAdapter(this@SettingsActivity,android.R.layout.simple_spinner_dropdown_item,voiceNames)
            setSelection(voiceIds.indexOf(saved.voice).coerceAtLeast(0))
            backgroundTintList=ColorStateList.valueOf(blue)
        }
        gap(voiceCard,6);voiceCard.addView(voiceSpinner)
        val preview=button("Nghe thử giọng đọc")
        gap(voiceCard,8);voiceCard.addView(preview,LinearLayout.LayoutParams(-1,dp(48)))
        val previewStatus=status("Cần tải mô hình trước khi nghe thử.")
        voiceCard.addView(previewStatus)
        val audio=TtsAudioPlayer(this)
        preview.setOnClickListener {
            if(!manager.ready()){previewStatus.text="Hãy tải mô hình KorvaTTS trước.";previewStatus.setTextColor(danger);return@setOnClickListener}
            preview.isEnabled=false;preview.text="Đang tạo giọng đọc…";previewStatus.text="Đang tổng hợp câu thử bằng mô hình trên máy."
            val voiceId=voiceIds[voiceSpinner.selectedItemPosition]
            thread {
                val file=runCatching{runBlocking{audio.prepare("Xin chào, đây là giọng đọc thử của TA LiveDub.",voiceId)}}
                runOnUiThread {
                    if(file.isSuccess&&file.getOrNull()!=null){audio.play(file.getOrNull(),100);previewStatus.text="Đã tạo âm thanh thử.";previewStatus.setTextColor(success)}
                    else{previewStatus.text="Tạo giọng đọc thất bại · "+(file.exceptionOrNull()?.message?:"Kiểm tra mô hình.");previewStatus.setTextColor(danger)}
                    preview.isEnabled=true;preview.text="Nghe thử giọng đọc"
                }
            }
        }

        val languages=listOf("Auto","EN","JA","ZH","KO")
        val languageCard=card(root,"04  ·  Ngôn ngữ phụ đề")
        val lang=Spinner(this).apply{
            adapter=ArrayAdapter(this@SettingsActivity,android.R.layout.simple_spinner_dropdown_item,languages)
            setSelection(languages.indexOf(saved.sourceLang).coerceAtLeast(0))
            backgroundTintList=ColorStateList.valueOf(blue)
        }
        languageCard.addView(lang)

        fun volume(title:String,value:Int,max:Int):SeekBar{
            val c=card(root,title);val valueText=label("$value%",15f,blue);c.addView(valueText)
            val bar=SeekBar(this).apply{this.max=max;progress=value;progressTintList=ColorStateList.valueOf(blue);thumbTintList=ColorStateList.valueOf(blue)}
            c.addView(bar)
            bar.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(seek:SeekBar?,p:Int,fromUser:Boolean){valueText.text="$p%"}
                override fun onStartTrackingTouch(seek:SeekBar?){}
                override fun onStopTrackingTouch(seek:SeekBar?){}
            })
            return bar
        }
        val original=volume("05  ·  Âm lượng video gốc",saved.originalVolume,100)
        val dub=volume("Âm lượng giọng lồng tiếng",saved.ttsVolume,150)
        val overlayCard=card(root,"06  ·  Giao diện nổi")
        val overlay=Switch(this).apply{text="Bật giao diện nổi";textSize=14f;setTextColor(ink);isChecked=saved.overlayEnabled;thumbTintList=ColorStateList.valueOf(blue)}
        overlayCard.addView(overlay)
        val save=button("Lưu cấu hình")
        root.addView(save,LinearLayout.LayoutParams(-1,dp(54)).apply{topMargin=dp(4)})
        save.setOnClickListener {
            ConfigContract.saveToPrefs(this@SettingsActivity,DubSettings(
                serverUrl=saved.serverUrl,geminiKey=geminiKey.text.toString().trim(),geminiModel=detectedModel,
                voice=voiceIds[voiceSpinner.selectedItemPosition],sourceLang=languages[lang.selectedItemPosition],
                originalVolume=original.progress,ttsVolume=dub.progress,overlayEnabled=overlay.isChecked,
                vieneuApiKey=saved.vieneuApiKey
            ))
            Toast.makeText(this@SettingsActivity,"Đã lưu cấu hình",Toast.LENGTH_SHORT).show()
        }
        setContentView(scroll)
    }
}
