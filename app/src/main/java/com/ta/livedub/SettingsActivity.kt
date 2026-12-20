package com.ta.livedub
import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.*
class SettingsActivity:Activity() {
 override fun onCreate(savedInstanceState:Bundle?) { super.onCreate(savedInstanceState)
  val p=getSharedPreferences("livedub",MODE_PRIVATE)
  val box=LinearLayout(this).apply { orientation=1; gravity=Gravity.CENTER_HORIZONTAL; setPadding(28,40,28,24) }
  box.addView(TextView(this).apply { text="TA-LiveDub Settings"; textSize=22f })
  val server=EditText(this).apply { hint="VieNeu server URL"; setText(p.getString("server","")) }
  val key=EditText(this).apply { hint="Gemini API Key"; setText(p.getString("key","")) }
  box.addView(server); box.addView(key)
  box.addView(Button(this).apply { text="Save"; setOnClickListener { p.edit().putString("server",server.text.toString()).putString("key",key.text.toString()).apply(); Toast.makeText(this@SettingsActivity,"Saved",Toast.LENGTH_SHORT).show() } })
  box.addView(TextView(this).apply { text="Cấu hình cross-process cần được nối vào module trong bước tích hợp kế tiếp."; textSize=12f })
  setContentView(box)
 }
}
