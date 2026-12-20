package com.ta.livedub
import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
object GlassOverlayManager {
 var onOriginalVolumeChanged:((Int)->Unit)?=null
 var onTtsVolumeChanged:((Int)->Unit)?=null
 var onVoiceChanged:((String)->Unit)?=null
 var onLanguageChanged:((String)->Unit)?=null
 private var subtitle:TextView?=null
 private var panel:LinearLayout?=null
 private var layer:FrameLayout?=null
 private var host:Activity?=null
 fun attach(a:Activity,s:DubSettings,onToggle:(Boolean)->Unit) {
  val decor=a.window.decorView as? FrameLayout?:return
  if(layer?.parent===decor) return
  host=a
  val root=FrameLayout(a); layer=root; decor.addView(root,FrameLayout.LayoutParams(-1,-1))
  val button=TextView(a).apply {
   text="♫"; textSize=22f; gravity=Gravity.CENTER; setTextColor(Color.WHITE); background=glass("#4D1E2623","#33FFFFFF",18f)
   setOnClickListener { val on=tag!=true; tag=on; background=glass("#4D1E2623",if(on)"#FF10B981" else "#33FFFFFF",18f); onToggle(on) }
   setOnLongClickListener { panel?.visibility=if(panel?.visibility==View.VISIBLE)View.GONE else View.VISIBLE; true }
  }
  val bp=FrameLayout.LayoutParams(dp(a,56),dp(a,40),Gravity.TOP or Gravity.END).apply { topMargin=dp(a,44); marginEnd=dp(a,12) }
  root.addView(button,bp)
  button.setOnTouchListener(object:View.OnTouchListener {
   var x=0f; var y=0f; var sx=0f; var sy=0f; var moved=false; var longPressed=false
   val handler=Handler(Looper.getMainLooper())
   val longPress=Runnable { longPressed=true; panel?.visibility=if(panel?.visibility==View.VISIBLE)View.GONE else View.VISIBLE }
   override fun onTouch(v:View,e:MotionEvent):Boolean {
    when(e.action) {
     MotionEvent.ACTION_DOWN->{x=e.rawX;y=e.rawY;sx=v.x;sy=v.y;moved=false;longPressed=false;handler.postDelayed(longPress,ViewConfiguration.getLongPressTimeout().toLong())}
     MotionEvent.ACTION_MOVE->{if(kotlin.math.abs(e.rawX-x)>dp(a,6)||kotlin.math.abs(e.rawY-y)>dp(a,6))moved=true;if(moved){handler.removeCallbacks(longPress);v.x=(sx+e.rawX-x).coerceIn(0f,(root.width-v.width).toFloat());v.y=(sy+e.rawY-y).coerceIn(0f,(root.height-v.height).toFloat())}}
     MotionEvent.ACTION_UP->{handler.removeCallbacks(longPress);if(!moved&&!longPressed)v.performClick()}
    }; return true
   }
  })
  subtitle=TextView(a).apply { setTextColor(Color.WHITE); textSize=15f; gravity=Gravity.CENTER; setPadding(dp(a,14),dp(a,8),dp(a,14),dp(a,8)); background=glass("#9918201D","#33FFFFFF",16f); maxLines=2; visibility=View.GONE }
  root.addView(subtitle,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM).apply { setMargins(dp(a,24),0,dp(a,24),dp(a,24)) })
  panel=LinearLayout(a).apply { orientation=1; setPadding(dp(a,14),dp(a,12),dp(a,14),dp(a,12)); background=glass("#E61E2623","#66FFFFFF",20f); visibility=View.GONE; elevation=dp(a,12).toFloat() }
  addSpinner(a,panel!!,"Ngôn ngữ gốc",listOf("Auto","EN","JA","ZH","KO"),s.sourceLang){onLanguageChanged?.invoke(it)}
  addSpinner(a,panel!!,"Giọng KorvaTTS",KorvaModelManager.VOICES.keys.toList(),s.voice){onVoiceChanged?.invoke(it)}
  addSlider(a,panel!!,"Âm thanh gốc",s.originalVolume,100){onOriginalVolumeChanged?.invoke(it)}
  addSlider(a,panel!!,"Âm thanh lồng tiếng",s.ttsVolume,150){onTtsVolumeChanged?.invoke(it)}
  root.addView(panel,FrameLayout.LayoutParams(dp(a,240),-2,Gravity.TOP or Gravity.END).apply { topMargin=dp(a,88); marginEnd=dp(a,12) })
 }
 private fun addSpinner(a:Activity,b:LinearLayout,title:String,items:List<String>,selected:String,changed:(String)->Unit) {
  b.addView(TextView(a).apply { text=title; setTextColor(Color.WHITE); textSize=12f })
  b.addView(Spinner(a).apply {
   adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,items); setSelection(items.indexOf(selected).coerceAtLeast(0))
   onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
    override fun onNothingSelected(parent:AdapterView<*>?) {}
    override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){changed(items[position])}
   }
  })
 }
 private fun addSlider(a:Activity,b:LinearLayout,title:String,value:Int,max:Int,changed:(Int)->Unit) {
  val label=TextView(a).apply { text="$title: $value%"; setTextColor(Color.WHITE); textSize=12f }; b.addView(label)
  b.addView(SeekBar(a).apply { this.max=max; progress=value
   setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
    override fun onProgressChanged(seek:SeekBar?,v:Int,user:Boolean){label.text="$title: $v%";if(user)changed(v)}
    override fun onStartTrackingTouch(seek:SeekBar?){}
    override fun onStopTrackingTouch(seek:SeekBar?){}
   })
  })
 }
 fun show(text:String){subtitle?.apply{text.let{this.text=it};visibility=if(text.isBlank())View.GONE else View.VISIBLE}}
 private fun glass(fill:String,stroke:String,r:Float)=GradientDrawable().apply { setColor(Color.parseColor(fill)); cornerRadius=r; setStroke(dp(host,1),Color.parseColor(stroke)) }
 private fun dp(a:Activity?,v:Int)=((a?.resources?.displayMetrics?.density?:1f)*v).toInt()
}
