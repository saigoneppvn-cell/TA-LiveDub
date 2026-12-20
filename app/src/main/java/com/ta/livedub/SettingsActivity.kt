package com.ta.livedub
import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.*
class SettingsActivity:Activity() {
 override fun onCreate(savedInstanceState:Bundle?) {
  super.onCreate(savedInstanceState)
  val p=getSharedPreferences("livedub",MODE_PRIVATE)
  val box=LinearLayout(this).apply { orientation=1;gravity=Gravity.CENTER_HORIZONTAL;setPadding(28,40,28,24) }
  box.addView(TextView(this).apply{text="TA-LiveDub Settings";textSize=22f})
  val server=EditText(this).apply{hint="VieNeu server URL";setText(p.getString("server","http://192.168.1.100:8000"))}
  val key=EditText(this).apply{hint="Gemini API Key";setText(p.getString("key",""))}
  val voice=EditText(this).apply{hint="VieNeu voice (nam/bac/trung)";setText(p.getString("voice","nam"))}
  val lang=EditText(this).apply{hint="Source language (Auto/EN/JA/ZH/KO)";setText(p.getString("lang","Auto"))}
  box.addView(server);box.addView(key);box.addView(voice);box.addView(lang)
  box.addView(Button(this).apply{text="Save";setOnClickListener{
   p.edit().putString("server",server.text.toString()).putString("key",key.text.toString()).putString("voice",voice.text.toString()).putString("lang",lang.text.toString()).apply()
   Toast.makeText(this@SettingsActivity,"Saved",Toast.LENGTH_SHORT).show()
  }})
  setContentView(box)
 }
}
