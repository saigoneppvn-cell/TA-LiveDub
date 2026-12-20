package com.ta.livedub
import android.app.Activity
import android.util.Log
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.net.URL

class MainHook : IXposedHookLoadPackage {
 override fun handleLoadPackage(p: XC_LoadPackage.LoadPackageParam) {
  if (p.packageName != "com.google.android.youtube") return
  Log.i("TA-LiveDub","Injected into YouTube")
  runCatching {
   XposedHelpers.findAndHookMethod(Activity::class.java,"onResume",object:XC_MethodHook(){
    override fun afterHookedMethod(param:MethodHookParam) {
     val a=param.thisObject as? Activity ?: return
     val n=a.javaClass.name
     if(n.contains("WatchWhileActivity",true)||n.contains("MainActivity",true)) a.runOnUiThread { DubController.attach(a) }
    }
   })
  }.onFailure { Log.w("TA-LiveDub","Activity hook failed",it) }

  runCatching {
   XposedHelpers.findAndHookMethod(URL::class.java,"openConnection",object:XC_MethodHook(){
    override fun beforeHookedMethod(param:MethodHookParam) { (param.thisObject as? URL)?.toString()?.let(::capture) }
   })
  }.onFailure { Log.w("TA-LiveDub","URL hook failed",it) }
  runCatching {
   XposedHelpers.findAndHookMethod(URL::class.java,"openConnection",java.net.Proxy::class.java,object:XC_MethodHook(){
    override fun beforeHookedMethod(param:MethodHookParam) { (param.thisObject as? URL)?.toString()?.let(::capture) }
   })
  }.onFailure { Log.i("TA-LiveDub","URL proxy hook unavailable") }

  // OkHttp is used by multiple YouTube services and is a second independent capture path.
  runCatching {
   XposedHelpers.findAndHookMethod("okhttp3.Request\$Builder",p.classLoader,"build",object:XC_MethodHook(){
    override fun afterHookedMethod(param:MethodHookParam) {
     val url=runCatching { XposedHelpers.callMethod(param.result,"url").toString() }.getOrNull()
     url?.let(::capture)
    }
   })
  }.onFailure { Log.i("TA-LiveDub","OkHttp hook not present") }

  // Cronet builders keep the requested URL in a String field on common YouTube builds.
  listOf("org.chromium.net.impl.CronetUrlRequestBuilderImpl","org.chromium.net.impl.CronetUrlRequest").forEach { name ->
   runCatching {
    val cls=XposedHelpers.findClassIfExists(name,p.classLoader) ?: return@runCatching
    cls.declaredConstructors.filter { ctor -> ctor.parameterTypes.any { it==String::class.java } }.forEach { ctor ->
     XposedBridge.hookMethod(ctor,object:XC_MethodHook(){
      override fun beforeHookedMethod(param:MethodHookParam) {
       param.args.filterIsInstance<String>().forEach(::capture)
      }
     })
    }
    cls.declaredMethods.filter { it.name=="build" || it.name=="start" }.forEach { method ->
     XposedBridge.hookMethod(method,object:XC_MethodHook(){
      override fun beforeHookedMethod(param:MethodHookParam) {
       var c:Class<*>?=param.thisObject.javaClass
       while(c!=null) {
        c.declaredFields.filter { it.type==String::class.java }.forEach { f ->
         runCatching { f.isAccessible=true; (f.get(param.thisObject) as? String)?.let(::capture) }
        }
        c=c.superclass
       }
      }
     })
    }
   }.onFailure { Log.i("TA-LiveDub","Cronet hook unavailable: $name") }
  }

  // Read the actual ExoPlayer clock; do not play subtitle audio as a blind sequential queue.
  listOf("com.google.android.exoplayer2.ExoPlayerImpl","androidx.media3.exoplayer.ExoPlayerImpl").forEach { name ->
   runCatching {
    XposedHelpers.findAndHookMethod(name,p.classLoader,"getCurrentPosition",object:XC_MethodHook(){
     override fun afterHookedMethod(param:MethodHookParam) {
      val pos=param.result as? Long ?: return
      DubController.registerPlayer(param.thisObject)
      val playing=runCatching { XposedHelpers.callMethod(param.thisObject,"isPlaying") as Boolean }.getOrDefault(false)
      DubController.onVideoPosition(pos,playing)
     }
    })
   }.onFailure { Log.i("TA-LiveDub","ExoPlayer clock hook unavailable: $name") }
  }


 }
 private fun capture(url:String) {
  if(url.contains("timedtext",true)) DubController.capture(url)
 }
}
