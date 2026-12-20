package com.ta.livedub

import android.app.Activity
import android.util.Log
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.net.URL

class MainHook : IXposedHookLoadPackage {
    companion object {
        private const val TAG = "TA-LiveDub"
        private val TARGETS = setOf("io.github.aedev.flow", "io.github.aedev.flow.nightly", "com.flow.youtube")
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName !in TARGETS) return
        Log.i(TAG, "Injected into Flow package=${lpparam.packageName}")
        hookActivityLifecycle(lpparam)
        hookOkHttp(lpparam)
        hookUrlConnection()
        hookPlayerClock(lpparam)
    }

    private fun hookActivityLifecycle(p: XC_LoadPackage.LoadPackageParam) {
        runCatching {
            XposedHelpers.findAndHookMethod(Activity::class.java, "onResume", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    val name = activity.javaClass.name
                    if (name == "io.github.aedev.flow.MainActivity" ||
                        name == "io.github.aedev.flow.nightly.MainActivity" ||
                        name == "com.flow.youtube.MainActivity" ||
                        name.endsWith(".MainActivity")) {
                        activity.runOnUiThread { DubController.attach(activity) }
                    }
                }
            })
        }.onFailure { Log.w(TAG, "Activity hook failed", it) }
    }

    private fun hookOkHttp(p: XC_LoadPackage.LoadPackageParam) {
        // Capture subtitle URLs when Flow constructs an OkHttp request. This is
        // independent of OkHttp's internal RealCall implementation/version.
        runCatching {
            val requestBuilder = XposedHelpers.findClassIfExists("okhttp3.Request\$Builder", p.classLoader)
            if (requestBuilder != null) {
                XposedBridge.hookAllMethods(requestBuilder, "build", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val request = param.result ?: return
                        val url = runCatching { XposedHelpers.callMethod(request, "url").toString() }.getOrNull()
                        if (url != null) capture(url, "okhttp:Request.Builder.build")
                    }
                })
                Log.i(TAG, "OkHttp Request.Builder hook installed")
            } else Log.w(TAG, "OkHttp Request.Builder class not found in Flow classloader")
        }.onFailure { Log.w(TAG, "OkHttp Request.Builder hook failed", it) }
        val classes = listOf("okhttp3.internal.connection.RealCall", "okhttp3.RealCall")
        var hooked = false
        classes.forEach { name ->
            runCatching {
                val cls = XposedHelpers.findClassIfExists(name, p.classLoader) ?: return@runCatching
                listOf("execute", "enqueue").forEach { method ->
                    XposedBridge.hookAllMethods(cls, method, object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            val request = runCatching { XposedHelpers.callMethod(param.thisObject, "request") }.getOrNull()
                            val url = request?.let { runCatching { XposedHelpers.callMethod(it, "url").toString() }.getOrNull() }
                            if (url != null) capture(url, "okhttp:$name.$method")
                        }
                    })
                }
                hooked = true
            }.onFailure { Log.i(TAG, "OkHttp class unavailable: $name") }
        }
        Log.i(TAG, "OkHttp RealCall hook installed=$hooked")
    }

    private fun hookUrlConnection() {
        listOf(emptyArray<Class<*>>(), arrayOf(java.net.Proxy::class.java)).forEach { args ->
            runCatching {
                if (args.isEmpty()) XposedHelpers.findAndHookMethod(URL::class.java, "openConnection", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) { (param.thisObject as? URL)?.toString()?.let { capture(it, "java.net.URL") } }
                }) else XposedHelpers.findAndHookMethod(URL::class.java, "openConnection", java.net.Proxy::class.java, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) { (param.thisObject as? URL)?.toString()?.let { capture(it, "java.net.URL.Proxy") } }
                })
            }.onFailure { Log.i(TAG, "URL hook unavailable", it) }
        }
    }

    private fun hookPlayerClock(p: XC_LoadPackage.LoadPackageParam) {
        var clockHooks = 0
        listOf("androidx.media3.exoplayer.ExoPlayerImpl", "com.google.android.exoplayer2.ExoPlayerImpl").forEach { name ->
            runCatching {
                val cls = XposedHelpers.findClassIfExists(name, p.classLoader) ?: return@runCatching
                XposedBridge.hookAllMethods(cls, "getCurrentPosition", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val pos = param.result as? Long ?: return
                        val player = param.thisObject
                        DubController.registerPlayer(player)
                        val playing = runCatching { XposedHelpers.callMethod(player, "isPlaying") as Boolean }.getOrDefault(false)
                        DubController.onVideoPosition(pos, playing)
                    }
                })
                clockHooks++
                Log.i(TAG, "Player clock hook installed: $name")
            }.onFailure { Log.i(TAG, "Player clock unavailable: $name", it) }
        }
        Log.i(TAG, "Player clock hooks installed=$clockHooks")
    }

    private fun capture(url: String, source: String) {
        val lower = url.lowercase()
        if ((lower.contains("/api/timedtext") || lower.contains("timedtext")) &&
            (lower.contains("fmt=json3") || lower.contains("fmt=srv3") || lower.contains("v="))) {
            Log.i(TAG, "Subtitle URL captured via $source")
            DubController.onSubtitleUrlCaptured(url, source)
        }
    }
}
