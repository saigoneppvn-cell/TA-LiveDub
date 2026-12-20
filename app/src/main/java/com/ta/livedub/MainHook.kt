package com.ta.livedub
import android.app.Activity
import android.util.Log
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

class MainHook : IXposedHookLoadPackage {
 override fun handleLoadPackage(p: XC_LoadPackage.LoadPackageParam) {
  if (p.packageName != "com.google.android.youtube") return
  Log.i("TA-LiveDub", "Module loaded")
  XposedHelpers.findAndHookMethod(Activity::class.java, "onResume", object : XC_MethodHook() {
   override fun afterHookedMethod(param: MethodHookParam) {
    val a = param.thisObject as? Activity ?: return
    val n = a.javaClass.name
    if (n.contains("WatchWhileActivity", true) || n.contains("MainActivity", true))
     a.runOnUiThread { DubController.attach(a) }
   }
  })
  runCatching {
   XposedHelpers.findAndHookMethod("java.net.URL", p.classLoader, "openConnection", object : XC_MethodHook() {
    override fun beforeHookedMethod(param: MethodHookParam) {
     val u = param.thisObject?.toString() ?: return
     if (u.contains("timedtext", true)) DubController.capture(u)
    }
   })
  }.onFailure { Log.w("TA-LiveDub", "URL hook unavailable", it) }
 }
}
