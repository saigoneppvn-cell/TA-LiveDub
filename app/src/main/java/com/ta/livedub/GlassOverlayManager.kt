package com.ta.livedub
import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

object GlassOverlayManager {
 var onToggle:((Boolean)->Unit)?=null
 private var subtitle:TextView?=null
 private var attached:FrameLayout?=null
 fun attach(a:Activity) {
  val decor=a.window.decorView as? FrameLayout ?: return
  if(attached?.parent===decor) return
  val layer=FrameLayout(a); attached=layer
  decor.addView(layer,FrameLayout.LayoutParams(-1,-1))
  val b=TextView(a).apply {
   text="♫"; textSize=22f; gravity=Gravity.CENTER; setTextColor(Color.WHITE)
   background=glass("#4D1E2623","#33FFFFFF",18f)
   setOnClickListener { val on=tag!=true; tag=on; background=glass("#4D1E2623",if(on)"#FF10B981" else "#33FFFFFF",18f); onToggle?.invoke(on) }
  }
  val bp=FrameLayout.LayoutParams(56,40,Gravity.TOP or Gravity.END); bp.topMargin=44; bp.marginEnd=12; layer.addView(b,bp)
  val s=TextView(a).apply { setTextColor(-1); textSize=15f; gravity=Gravity.CENTER; setPadding(14,8,14,8); background=glass("#9918201D","#33FFFFFF",16f); maxLines=2; visibility=View.GONE }
  subtitle=s
  val sp=FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM); sp.setMargins(24,0,24,24); layer.addView(s,sp)
 }
 fun show(text:String){ subtitle?.apply { this.text=text; visibility=if(text.isBlank()) View.GONE else View.VISIBLE } }
 private fun glass(fill:String,stroke:String,r:Float)=GradientDrawable().apply { setColor(Color.parseColor(fill)); cornerRadius=r; setStroke(1,Color.parseColor(stroke)) }
}
