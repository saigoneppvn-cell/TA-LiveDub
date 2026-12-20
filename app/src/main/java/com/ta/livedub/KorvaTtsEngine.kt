package com.ta.livedub

import ai.onnxruntime.*
import android.content.Context
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.Normalizer
import java.util.concurrent.TimeUnit
import kotlin.math.*
import kotlin.random.Random

class KorvaModelManager(context: Context) {
    companion object {
        const val BASE = "https://huggingface.co/dogenthq/KorvaTTS/resolve/main"
        val VOICES = linkedMapOf(
            "bao_kim" to "Bảo Kim · Nữ", "khanh_vy" to "Khánh Vy · Nữ",
            "ngoc_huyen" to "Ngọc Huyền · Nữ", "phuong_linh" to "Phương Linh · Nữ",
            "quynh_nhu" to "Quỳnh Như · Nữ", "gia_bao" to "Gia Bảo · Nam",
            "hoang_nam" to "Hoàng Nam · Nam", "huu_dat" to "Hữu Đạt · Nam",
            "quang_huy" to "Quang Huy · Nam", "thanh_phong" to "Thanh Phong · Nam")
        val CORE = listOf("duration_predictor.onnx","text_encoder.onnx","vector_estimator.onnx","vocoder.onnx","tts.json","unicode_indexer.json")
    }
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "korvatts")
    val onnx = File(root, "onnx")
    val voices = File(root, "voice_styles")
    private val http = OkHttpClient.Builder().connectTimeout(30,TimeUnit.SECONDS).readTimeout(180,TimeUnit.SECONDS).build()
    fun ready() = CORE.all { File(onnx,it).let { f -> f.isFile && f.length()>0 } } &&
        VOICES.keys.all { File(voices,"$it.json").let { f -> f.isFile && f.length()>0 } }

    suspend fun syncFromProviderIfNeeded(progress:(String)->Unit = {}): Boolean = withContext(Dispatchers.IO) {
        if (ready()) return@withContext true
        if (appContext.packageName == "com.ta.livedub") return@withContext false
        val coroutineContext = currentCoroutineContext()
        onnx.mkdirs(); voices.mkdirs()
        val paths = CORE.map { "onnx/$it" } + VOICES.keys.map { "voice_styles/$it.json" }
        var copiedAll = true
        for ((i, p) in paths.withIndex()) {
            coroutineContext.ensureActive()
            val dst = File(root, p)
            if (dst.isFile && dst.length() > 0) continue
            val uri = android.net.Uri.parse("content://${ConfigContract.AUTHORITY}/korvatts/$p")
            val ok = runCatching {
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    progress("Đang đồng bộ ${(i + 1)}/${paths.size} · ${dst.name}")
                    val part = File(dst.parentFile, dst.name + ".part")
                    part.delete()
                    FileOutputStream(part).use { out ->
                        val buf = ByteArray(131072)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                        out.fd.sync()
                    }
                    part.length() > 0 && part.renameTo(dst)
                } ?: false
            }.getOrDefault(false)
            if (!ok) {
                copiedAll = false
                break
            }
        }
        copiedAll && ready()
    }

    suspend fun download(progress:(String)->Unit) = withContext(Dispatchers.IO) {
        val coroutineContext = currentCoroutineContext()
        onnx.mkdirs(); voices.mkdirs()
        val paths = CORE.map { "onnx/$it" } + VOICES.keys.map { "voice_styles/$it.json" }
        paths.forEachIndexed { i,p ->
            coroutineContext.ensureActive()
            val dst=File(root,p)
            if (dst.isFile && dst.length()>0) progress("Đã có "+(i+1)+"/"+paths.size+" · "+dst.name)
            else {
                progress("Đang tải "+(i+1)+"/"+paths.size+" · "+dst.name)
                val part=File(dst.parentFile,dst.name+".part")
                val offset=if(part.exists()) part.length() else 0L
                val rb=Request.Builder().url("$BASE/$p").header("User-Agent","TA-LiveDub")
                if(offset>0) rb.header("Range","bytes=$offset-")
                http.newCall(rb.build()).execute().use { res ->
                    check(res.isSuccessful) { "Tải $p lỗi HTTP "+res.code }
                    val body=res.body ?: error("Không có dữ liệu tải về")
                    val append=res.code==206 && offset>0
                    if(!append) part.delete()
                    body.byteStream().use { input -> FileOutputStream(part,append).use { out ->
                        val buf=ByteArray(131072)
                        while(true) {
                            coroutineContext.ensureActive()
                            val n=input.read(buf); if(n<0) break
                            out.write(buf,0,n)
                        }
                        out.fd.sync()
                    } }
                }
                check(part.length()>0 && part.renameTo(dst)) { "Không thể lưu "+dst.name }
            }
        }
        check(ready()) { "Bộ mô hình chưa đầy đủ. Hãy tải lại." }
        progress("Đã tải xong mô hình và 10 giọng đọc.")
    }
}

class KorvaTtsEngine(private val manager:KorvaModelManager):AutoCloseable {
    private val env=OrtEnvironment.getEnvironment()
    private var dp:OrtSession?=null; private var te:OrtSession?=null
    private var ve:OrtSession?=null; private var vc:OrtSession?=null
    private var indexer=IntArray(0)
    private var rate=44100; private var baseChunk=512; private var compress=6; private var latentDim=24
    private val styles=HashMap<String,Style>()
    private val inferenceSteps = 12
    suspend fun initialize()=withContext(Dispatchers.IO) {
        check(manager.ready()) { "Chưa tải mô hình KorvaTTS trong Cài đặt." }
        if(dp!=null) return@withContext
        val cfg=JSONObject(File(manager.onnx,"tts.json").readText())
        rate=cfg.getJSONObject("ae").getInt("sample_rate")
        baseChunk=cfg.getJSONObject("ae").getInt("base_chunk_size")
        compress=cfg.getJSONObject("ttl").getInt("chunk_compress_factor")
        latentDim=cfg.getJSONObject("ttl").getInt("latent_dim")
        val a=JSONArray(File(manager.onnx,"unicode_indexer.json").readText())
        indexer=IntArray(a.length()){a.getInt(it)}
        val opt=OrtSession.SessionOptions().apply{setIntraOpNumThreads(3)}
        try {
            dp=env.createSession(File(manager.onnx,"duration_predictor.onnx").absolutePath,opt)
            te=env.createSession(File(manager.onnx,"text_encoder.onnx").absolutePath,opt)
            ve=env.createSession(File(manager.onnx,"vector_estimator.onnx").absolutePath,opt)
            vc=env.createSession(File(manager.onnx,"vocoder.onnx").absolutePath,opt)
        } catch(t:Throwable){closeSessions();throw t} finally{opt.close()}
    }
    suspend fun synthesize(text:String,voice:String):Pair<FloatArray,Int> = withContext(Dispatchers.IO) {
        val coroutineContext = currentCoroutineContext()
        initialize()
        require(voice in KorvaModelManager.VOICES){"Giọng đọc không hợp lệ"}
        require(text.isNotBlank()){"Phụ đề trống"}
        val style=styles.getOrPut(voice){loadStyle(File(manager.voices,"$voice.json"))}
        val parts=ArrayList<FloatArray>()
        val chunks=chunks(text)
        chunks.forEachIndexed{i,c->
            coroutineContext.ensureActive()
            val ids=encode(c)
            if(ids.isNotEmpty()) parts.add(infer(ids,style))
            if(i<chunks.lastIndex) parts.add(FloatArray((rate*.3f).toInt()))
        }
        val result=FloatArray(parts.sumOf{it.size}); var at=0
        parts.forEach{it.copyInto(result,at);at+=it.size}
        check(result.isNotEmpty() && result.any{abs(it)>1e-6f}){"Model không tạo được âm thanh"}
        result to rate
    }
    private fun infer(ids:LongArray,s:Style):FloatArray {
        val d=dp?:error("Duration session missing"); val e=te?:error("Encoder missing")
        val v=ve?:error("Estimator missing"); val w=vc?:error("Vocoder missing")
        val n=ids.size
        val ti=longTensor(ids,longArrayOf(1,n.toLong()))
        val tm=floatTensor(FloatArray(n){1f},longArrayOf(1,1,n.toLong()))
        val sd=floatTensor(s.dp,longArrayOf(1,8,16)); val st=floatTensor(s.ttl,longArrayOf(1,50,256))
        try {
            val dur=run(d,mapOf("text_ids" to ti,"style_dp" to sd,"text_mask" to tm)).first()/1.05f
            require(dur.isFinite() && dur in .08f..90f){"Duration không hợp lệ"}
            val emb=run(e,mapOf("text_ids" to ti,"style_ttl" to st,"text_mask" to tm))
            val samples=(dur*rate).toInt()
            val stepSize=baseChunk*compress
            val length=ceil(samples.toDouble()/stepSize).toInt().coerceAtLeast(1)
            val channels=latentDim*compress
            val lm=floatTensor(FloatArray(length){1f},longArrayOf(1,1,length.toLong()))
            val et=floatTensor(emb,longArrayOf(1,256,n.toLong()))
            try {
                var latent=FloatArray(channels*length){gaussian()}
                for(i in 0 until inferenceSteps){
                    val noise=floatTensor(latent,longArrayOf(1,channels.toLong(),length.toLong()))
                    val cur=floatTensor(floatArrayOf(i.toFloat()),longArrayOf(1))
                    val total=floatTensor(floatArrayOf(inferenceSteps.toFloat()),longArrayOf(1))
                    try { latent=run(v,mapOf("noisy_latent" to noise,"text_emb" to et,"style_ttl" to st,
                        "latent_mask" to lm,"text_mask" to tm,"current_step" to cur,"total_step" to total)) }
                    finally{noise.close();cur.close();total.close()}
                }
                val lt=floatTensor(latent,longArrayOf(1,channels.toLong(),length.toLong()))
                try { val audio=run(w,mapOf("latent" to lt)); return audio.copyOfRange(0,min(audio.size,samples)) }
                finally{lt.close()}
            } finally{lm.close();et.close()}
        } finally{ti.close();tm.close();sd.close();st.close()}
    }
    private fun run(s:OrtSession,m:Map<String,OnnxTensor>)=s.run(m).use{flatten(it[0].value)}
    private fun flatten(x:Any?):FloatArray=when(x){
        is FloatArray->x
        is Array<*>->x.flatMap{flatten(it).asIterable()}.toFloatArray()
        else->error("Unsupported ONNX output "+(x?.javaClass?.name?:"null"))
    }
    private fun floatTensor(x:FloatArray,shape:LongArray)=OnnxTensor.createTensor(env,java.nio.FloatBuffer.wrap(x),shape)
    private fun longTensor(x:LongArray,shape:LongArray)=OnnxTensor.createTensor(env,java.nio.LongBuffer.wrap(x),shape)
    private fun encode(input:String):LongArray {
        var t=Normalizer.normalize(input,Normalizer.Form.NFKD)
        t=t.replace(Regex("[\\uD83C-\\uDBFF][\\uDC00-\\uDFFF]")," ")
            .replace('–','-').replace('‑','-').replace('—','-').replace('_',' ')
            .replace('“','"').replace('”','"').replace('‘','\'').replace('’','\'')
            .replace('[',' ').replace(']',' ').replace('|',' ').replace('/',' ').replace('#',' ')
            .replace("→"," ").replace("←"," ").replace("@"," at ")
            .replace("e.g.,","for example, ").replace("i.e.,","that is, ")
            .replace(Regex("[♥☆♡©\\\\]"),"").replace(Regex("\\s+")," ").trim()
        if(t.isNotEmpty() && t.last() !in ".!?;:,'\\\" )]}…。」』】〉》›»") t+="."
        val tagged="<vi>$t</vi>"
        return tagged.mapNotNull{val c=it.code;if(c<indexer.size&&indexer[c]>=0)indexer[c].toLong() else null}.toLongArray()
    }
    private fun loadStyle(f:File):Style {
        check(f.isFile){"Missing voice style "+f.name}
        val j=JSONObject(f.readText())
        fun arr(k:String,size:Int):FloatArray{
            val o=j.getJSONObject(k);val dims=o.getJSONArray("dims")
            var count=1;for(i in 0 until dims.length())count*=dims.getInt(i)
            require(count==size){"Invalid "+k+" dimensions"}
            val out=ArrayList<Float>(size);append(o.getJSONArray("data"),out)
            require(out.size==size){"Incomplete "+k}
            return out.toFloatArray()
        }
        return Style(arr("style_ttl",12800),arr("style_dp",128))
    }
    private fun append(a:JSONArray,out:MutableList<Float>){for(i in 0 until a.length())when(val x=a.get(i)){is JSONArray->append(x,out);is Number->out.add(x.toFloat())}}
    private fun chunks(text:String):List<String>{
        val result=ArrayList<String>();var current=StringBuilder()
        for(sentence in text.trim().split(Regex("(?<=[.!?])\\s+"))){
            var rest=sentence.trim()
            while(rest.length>300){val cut=rest.lastIndexOf(' ',300).takeIf{it>0}?:300
                if(current.isNotEmpty()){result.add(current.toString());current=StringBuilder()}
                result.add(rest.substring(0,cut).trim());rest=rest.substring(cut).trim()}
            if(current.length+rest.length+1>300&&current.isNotEmpty()){result.add(current.toString());current=StringBuilder()}
            if(rest.isNotBlank()){if(current.isNotEmpty())current.append(' ');current.append(rest)}
        }
        if(current.isNotEmpty())result.add(current.toString())
        return result
    }
    private fun gaussian():Float{val a=Random.nextDouble().coerceAtLeast(1e-7);val b=Random.nextDouble();return(sqrt(-2*ln(a))*cos(2*Math.PI*b)).toFloat()}
    override fun close(){closeSessions();styles.clear();indexer=IntArray(0)}
    private fun closeSessions(){runCatching{dp?.close()};runCatching{te?.close()};runCatching{ve?.close()};runCatching{vc?.close()};dp=null;te=null;ve=null;vc=null}
    private data class Style(val ttl:FloatArray,val dp:FloatArray)
}
