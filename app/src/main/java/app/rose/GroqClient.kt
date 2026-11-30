package app.rose

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

object GroqClient {
    /** code = رمز HTTP، أو -1 إذا كان الرد فارغاً */
    class HttpError(val code: Int, msg: String) : IOException(msg)

    @Volatile var lastTtsError: String = ""

    private const val BASE = "https://api.groq.com/openai/v1"
    private val JSON = "application/json".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()

    private fun req(path: String, key: String) = Request.Builder()
        .url("$BASE/$path").header("Authorization", "Bearer $key")

    private fun errMsg(body: String): String = try {
        JSONObject(body).getJSONObject("error").optString("message").ifBlank { body.take(150) }
    } catch (e: Exception) { body.take(150) }

    /** فحص المفتاح وجلب قائمة النماذج المتاحة له */
    fun listModels(key: String): List<String> {
        http.newCall(req("models", key).get().build()).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw HttpError(r.code, errMsg(s))
            val a = JSONObject(s).getJSONArray("data")
            return (0 until a.length()).map { a.getJSONObject(it).getString("id") }.sorted()
        }
    }

    /** صوت (WAV) -> نص */
    fun transcribe(wav: ByteArray): String {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", Prefs.sttModel())
            .addFormDataPart("language", Prefs.str("stt_lang", "ar").ifBlank { "ar" })
            .addFormDataPart("temperature", "0")
            .addFormDataPart("response_format", "json")
            .addFormDataPart("file", "a.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .build()
        http.newCall(req("audio/transcriptions", Prefs.voiceKey()).post(body).build()).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw HttpError(r.code, errMsg(s))
            return JSONObject(s).optString("text")
        }
    }

    private data class Try(val model: String, val effort: String?, val format: String?, val tools: JSONArray? = null)

    private fun plan(model: String): List<Try> = when {
        model.startsWith("openai/gpt-oss") -> listOf(Try(model, "low", null), Try(model, null, null))
        model.contains("qwen") -> listOf(Try(model, "none", null), Try(model, null, "hidden"), Try(model, null, null))
        else -> listOf(Try(model, null, null))
    }

    /** محادثة: vision=true يستخدم نموذج ومفتاح الكاميرا. النماذج الاحتياطية تُجرَّب تلقائياً. */
    fun chat(messages: JSONArray, vision: Boolean): String {
        val models = if (vision) listOf(Prefs.visionModel(), Defaults.VISION_MODEL)
                     else listOf(Prefs.chatModel(), Defaults.CHAT_MODEL, Defaults.LLAMA_MODEL)
        return run(models.distinct().flatMap { plan(it) }, messages, if (vision) Prefs.visionKey() else Prefs.chatKey())
    }

    /** بحث في الويب: gpt-oss مع browser_search (أو نموذج بحث مدمج مثل compound) */
    fun search(messages: JSONArray): String {
        val tools = JSONArray().put(JSONObject().put("type", "browser_search"))
        val attempts = listOf(Prefs.searchModel(), Defaults.SEARCH_MODEL).distinct().flatMap { m ->
            plan(m).map { if (m.startsWith("openai/gpt-oss")) it.copy(tools = tools) else it }
        }
        return run(attempts, messages, Prefs.chatKey())
    }

    private fun run(attempts: List<Try>, messages: JSONArray, key: String): String {
        var err: IOException? = null
        for (t in attempts) {
            try { return once(t, messages, key) }
            catch (e: HttpError) { err = e; if (e.code != -1 && e.code !in 400..404) throw e }
        }
        throw err ?: IOException("no attempt")
    }

    private fun once(t: Try, messages: JSONArray, key: String): String {
        val j = JSONObject().put("model", t.model).put("messages", messages)
            .put("temperature", 0.8).put("max_completion_tokens", 1500)
        if (t.effort != null) j.put("reasoning_effort", t.effort)
        if (t.format != null) j.put("reasoning_format", t.format)
        if (t.tools != null) j.put("tools", t.tools)
        http.newCall(req("chat/completions", key).post(j.toString().toRequestBody(JSON)).build()).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw HttpError(r.code, errMsg(s))
            val c = JSONObject(s).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").optString("content")
                .replace(Regex("(?s)<think>.*?</think>"), "").trim()
            if (c.isBlank()) throw HttpError(-1, "رد فارغ من النموذج ${t.model}")
            return c
        }
    }

    /** نص -> صوت عربي (WAV)؛ يرمي استثناء عند الفشل (للمعاينة) */
    fun speechOrThrow(text: String, voice: String = Prefs.ttsVoice()): ByteArray {
        val j = JSONObject().put("model", Prefs.ttsModel()).put("voice", voice)
            .put("input", text).put("response_format", "wav")
        http.newCall(req("audio/speech", Prefs.voiceKey()).post(j.toString().toRequestBody(JSON)).build()).execute().use { r ->
            if (!r.isSuccessful) throw HttpError(r.code, errMsg(r.body?.string() ?: ""))
            return r.body?.bytes() ?: throw HttpError(-1, "رد صوتي فارغ")
        }
    }

    fun speech(text: String): ByteArray? = try { speechOrThrow(text) }
        catch (e: IOException) { lastTtsError = e.message ?: ""; null }
}
