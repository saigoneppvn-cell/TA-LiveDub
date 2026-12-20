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
        hookFlowCaptionResolver(lpparam)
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
                        if (url != null && url.contains("timedtext", true)) {
                            val headers = runCatching { extractRequestHeaders(request) }.getOrDefault(emptyMap())
                            DubController.onSubtitleRequestCaptured(url, headers)
                            capture(url, "okhttp:Request.Builder.build")
                        } else if (url != null) capture(url, "okhttp:Request.Builder.build")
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
        // Parse Flow InnerTube caption metadata from the result already consumed by Flow.
        // Never read the response stream a second time.
        runCatching {
            val bodyClass = XposedHelpers.findClassIfExists("okhttp3.ResponseBody", p.classLoader)
            if (bodyClass != null) {
                XposedBridge.hookAllMethods(bodyClass, "string", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val body = param.result as? String ?: return
                        captureCaptionTracks(body, "okhttp:ResponseBody.string")
                    }
                })
                XposedBridge.hookAllMethods(bodyClass, "bytes", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val body = param.result as? ByteArray ?: return
                        if (body.size <= 8_000_000) captureCaptionTracks(String(body, Charsets.UTF_8), "okhttp:ResponseBody.bytes")
                    }
                })
                // Inspect a bounded Okio peek buffer without consuming Flow's original source.
                XposedBridge.hookAllMethods(bodyClass, "source", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val source = param.result ?: return
                        runCatching {
                            val peek = XposedHelpers.callMethod(source, "peek") ?: return@runCatching
                            // request() may return false at EOF for short bodies; the buffer can
                            // still contain useful bytes, so inspect it regardless of that result.
                            runCatching { XposedHelpers.callMethod(peek, "request", 512L * 1024L) }
                            val buffer = XposedHelpers.callMethod(peek, "getBuffer") ?: return@runCatching
                            val size = (XposedHelpers.callMethod(buffer, "size") as? Long) ?: 0L
                            if (size <= 0L || size > 8_000_000L) return@runCatching
                            // readUtf8() drains only the peek's private buffer, never Flow's source.
                            val text = XposedHelpers.callMethod(buffer, "readUtf8") as? String ?: return@runCatching
                            if (text.contains("captionTracks") || text.contains("timedtext")) {
                                captureCaptionTracks(text, "okhttp:ResponseBody.source")
                            }
                        }.onFailure { Log.i(TAG, "ResponseBody.source peek inspection skipped", it) }
                    }
                })
                Log.i(TAG, "OkHttp response caption parser hooks installed")
            } else Log.w(TAG, "OkHttp ResponseBody class not found")
        }.onFailure { Log.w(TAG, "OkHttp response hook failed", it) }
        Log.i(TAG, "OkHttp RealCall hook installed=$hooked")
    }

    private fun extractRequestHeaders(request: Any): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val headers = XposedHelpers.callMethod(request, "headers") ?: return result
        val count = (XposedHelpers.callMethod(headers, "size") as? Int) ?: return result
        val allowed = setOf("cookie", "authorization", "referer", "origin", "user-agent")
        for (i in 0 until count) {
            val name = XposedHelpers.callMethod(headers, "name", i)?.toString() ?: continue
            if (name.lowercase() !in allowed) continue
            val value = XposedHelpers.callMethod(headers, "value", i)?.toString() ?: continue
            result[name] = value
        }
        return result
    }

    private fun captureCaptionTracks(response: String, source: String) {
        if (!response.contains("captionTracks")) return
        runCatching {
            val root = org.json.JSONObject(response)
            val player = root.optJSONObject("playerResponse") ?: root
            val captions = player.optJSONObject("captions")
                ?.optJSONObject("playerCaptionsTracklistRenderer")
                ?: root.optJSONObject("captions")?.optJSONObject("playerCaptionsTracklistRenderer")
            val tracks = captions?.optJSONArray("captionTracks") ?: return
            for (i in 0 until tracks.length()) {
                val track = tracks.optJSONObject(i) ?: continue
                val url = track.optString("baseUrl").takeIf { it.startsWith("http") } ?: continue
                Log.i(TAG, "Caption track found lang=" + track.optString("languageCode") + " source=$source")
                DubController.onSubtitleUrlCaptured(url, "innerTube:$source")
            }
        }.onFailure { Log.w(TAG, "Could not parse captionTracks response", it) }
    }

    // Flow resolves YouTube caption metadata into ResolvedCaption objects before the player
    // requests subtitle bytes. Hook this native boundary: it works even when Flow changes its
    // HTTP stack (OkHttp, Cronet, Ktor, etc.).
    private fun hookFlowCaptionResolver(p: XC_LoadPackage.LoadPackageParam) {
        val resolver = runCatching {
            XposedHelpers.findClassIfExists("io.github.aedev.flow.player.stream.CaptionTrackResolver", p.classLoader)
        }.getOrNull()
        if (resolver == null) { Log.w(TAG, "Flow CaptionTrackResolver not found"); return }
        val methods = runCatching { resolver.declaredMethods.map { it.name }.distinct().filter { it.contains("resolve", true) || it.contains("track", true) } }.getOrDefault(emptyList())
        if (methods.isEmpty()) { Log.w(TAG, "No recognizable Flow caption resolver methods"); return }
        var installed = 0
        methods.forEach { methodName ->
            runCatching {
                XposedBridge.hookAllMethods(resolver, methodName, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val found = extractCaptionTracks(param.result)
                        if (found.isEmpty()) Log.i(TAG, "Flow resolver returned no extractable tracks method=" + methodName)
                        found.forEach { pair -> onCaptionUrl(pair.first, "Flow.CaptionTrackResolver." + methodName) }
                    }
                })
                installed++
            }.onFailure { Log.w(TAG, "Flow resolver hook failed method=" + methodName, it) }
        }
        Log.i(TAG, "Flow resolver hooks installed=" + installed + " methods=" + methods.joinToString())
    }

    private fun extractCaptionTracks(result: Any?): List<Pair<String, String>> {
        if (result == null) return emptyList()
        val found = linkedMapOf<String, String>()
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Any, Boolean>())
        fun visit(value: Any?, depth: Int) {
            if (value == null || depth > 4 || !seen.add(value)) return
            when {
                value is Iterable<*> -> value.forEach { visit(it, depth + 1) }
                value.javaClass.isArray -> for (i in 0 until java.lang.reflect.Array.getLength(value)) visit(java.lang.reflect.Array.get(value, i), depth + 1)
                value is String -> Unit
                else -> {
                    val url = readTrackString(value, listOf("getUrl", "url", "getBaseUrl", "baseUrl"))
                    if (!url.isNullOrBlank() && url.startsWith("http", true) && url.contains("timedtext", true)) {
                        val lang = readTrackString(value, listOf("getLanguageTag", "languageTag", "getLanguageCode", "languageCode")).orEmpty()
                        found[url] = lang
                    } else if (depth < 4) {
                        listOf("getTracks", "getCaptions", "getItems", "getResolvedCaptions", "getTrackList").forEach { getter ->
                            runCatching { XposedHelpers.callMethod(value, getter) }.getOrNull()?.let { visit(it, depth + 1) }
                        }
                        runCatching { value.javaClass.declaredFields.toList() }.getOrDefault(emptyList()).forEach { field ->
                            if (field.name.contains("track", true) || field.name.contains("caption", true) || field.name == "items")
                                runCatching { field.isAccessible = true; field.get(value) }.getOrNull()?.let { visit(it, depth + 1) }
                        }
                    }
                }
            }
        }
        visit(result, 0)
        return found.map { it.key to it.value }
    }

    private fun readTrackString(target: Any, names: List<String>): String? {
        names.forEach { name ->
            val methodValue = runCatching { XposedHelpers.callMethod(target, name) }.getOrNull()
            if (methodValue is String && methodValue.isNotBlank()) return methodValue
            val fieldName = name.removePrefix("get").replaceFirstChar { it.lowercase() }
            val fieldValue = runCatching {
                var type: Class<*>? = target.javaClass
                var field: java.lang.reflect.Field? = null
                while (type != null && field == null) { field = type.declaredFields.firstOrNull { it.name == name || it.name == fieldName }; type = type.superclass }
                field?.also { it.isAccessible = true }?.get(target)
            }.getOrNull()
            if (fieldValue is String && fieldValue.isNotBlank()) return fieldValue
        }
        return null
    }

    private fun onCaptionUrl(url: String, source: String) {
        if (url.isBlank()) return
        Log.i(TAG, "Subtitle URL captured via " + source)
        DubController.onSubtitleUrlCaptured(url, source)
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
        if (lower.contains("timedtext")) onCaptionUrl(url, source)
    }
}
