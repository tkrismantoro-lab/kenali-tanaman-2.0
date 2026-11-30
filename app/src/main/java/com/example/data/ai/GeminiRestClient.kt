package com.example.data.ai

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/** Gagal memanggil Gemini API; [status] adalah kode HTTP (0 bila tidak ada jawaban server). */
class GeminiApiException(
    val status: Int,
    val apiStatus: String,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    /** Server tidak menjawab sampai batas waktu (bukan masalah koneksi HP). */
    val isTimeout: Boolean
        get() = status == 0 && cause is java.io.InterruptedIOException
}

/** Satu bagian isi permintaan: teks atau gambar (base64). */
sealed interface GeminiPart {
    data class Text(val text: String) : GeminiPart
    data class InlineImage(val base64: String, val mimeType: String = "image/jpeg") : GeminiPart
}

/**
 * Klien REST untuk Gemini dengan format generateContent. Aplikasi memakainya lewat Firebase AI
 * Logic (firebasevertexai.googleapis.com), dengan API key Firebase plus token App Check di
 * [headersProvider]; tidak ada API key Gemini di dalam APK.
 *
 * Header X-Android-Package dan X-Android-Cert dikirim supaya API key bisa dibatasi ke aplikasi
 * ini (pembatasan "Android apps" di Google Cloud Console).
 *
 * Bila server sibuk (HTTP 500/502/503/504) permintaan diulang sekali dengan jeda, lalu dialihkan
 * ke model berikutnya di [models]; begitu juga bila model tidak menjawab sampai batas waktu.
 * Model yang sibuk/macet ditaruh di urutan belakang selama [cooldownMs]. Model yang menjawab 404
 * dilewati seterusnya.
 */
class GeminiRestClient(
    private val apiKeyProvider: () -> String,
    /** Header tambahan per permintaan (mis. X-Firebase-AppCheck). Dipanggil di thread latar belakang. */
    private val headersProvider: () -> Map<String, String> = { emptyMap() },
    private val androidPackage: String? = null,
    private val androidCertSha1: String? = null,
    private val models: List<String> = DEFAULT_MODELS,
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
    private val http: OkHttpClient = defaultHttpClient(),
    private val retryDelaysMs: List<Long> = listOf(1_500L),
    private val cooldownMs: Long = 5 * 60_000L,
    /** Batas waktu satu model untuk satu jawaban; lewat dari ini langsung dicoba model berikutnya. */
    private val perModelTimeoutMs: Long = 20_000L,
) {
    /** Model yang terakhir berhasil menjawab. */
    @Volatile
    var activeModel: String = models.first()
        private set

    /** Model yang dijawab 404 (tidak ada untuk API key ini); tidak dicoba lagi. */
    private val missingModels = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Model yang baru saja sibuk/macet -> waktu (ms) sampai boleh didahulukan lagi. */
    private val coolingUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Urutan model untuk permintaan ini: yang sedang "istirahat" dipindah ke belakang. */
    private fun modelOrder(): List<String> {
        val now = System.currentTimeMillis()
        val (cooling, ready) = models.filterNot { it in missingModels }
            .partition { (coolingUntil[it] ?: 0L) > now }
        return ready + cooling
    }

    /** Dimatikan otomatis bila server menolak pengaturan thinkingConfig. */
    @Volatile
    private var useThinkingConfig = true

    suspend fun generate(
        parts: List<GeminiPart>,
        systemInstruction: String? = null,
        responseSchema: JSONObject? = null,
        jsonOutput: Boolean = responseSchema != null,
    ): String = withContext(Dispatchers.IO) {
        try {
            generateOnce(parts, systemInstruction, responseSchema, jsonOutput)
        } catch (e: GeminiApiException) {
            if (!useThinkingConfig || e.status != 400 || !e.message.orEmpty().contains("thinking", ignoreCase = true)) {
                throw e
            }
            useThinkingConfig = false
            generateOnce(parts, systemInstruction, responseSchema, jsonOutput)
        }
    }

    private suspend fun generateOnce(
        parts: List<GeminiPart>,
        systemInstruction: String?,
        responseSchema: JSONObject?,
        jsonOutput: Boolean,
    ): String {
        val body = buildRequest(parts, systemInstruction, responseSchema, jsonOutput).toString()
        return withModelFallback { model ->
            execute(request("$model:generateContent", body), perModelTimeoutMs).use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw errorFrom(response.code, text)
                extractText(JSONObject(text))
            }
        }
    }

    /** Mengalirkan jawaban teks sedikit demi sedikit (Server-Sent Events). Tiap emisi adalah potongan baru. */
    fun generateStream(parts: List<GeminiPart>, systemInstruction: String? = null): Flow<String> = flow {
        val body = buildRequest(parts, systemInstruction, null, false).toString()
        val response = withModelFallback { model ->
            val response = execute(request("$model:streamGenerateContent?alt=sse", body))
            if (!response.isSuccessful) {
                val text = response.use { it.body?.string().orEmpty() }
                throw errorFrom(response.code, text)
            }
            response
        }
        response.use {
            val source = it.body?.source() ?: return@use
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                val chunk = extractText(JSONObject(data), allowEmpty = true)
                if (chunk.isNotEmpty()) emit(chunk)
            }
        }
    }.flowOn(Dispatchers.IO)

    internal fun buildRequest(
        parts: List<GeminiPart>,
        systemInstruction: String?,
        responseSchema: JSONObject?,
        jsonOutput: Boolean,
    ): JSONObject {
        val partsJson = JSONArray()
        parts.forEach { part ->
            when (part) {
                is GeminiPart.Text -> partsJson.put(JSONObject().put("text", part.text))
                is GeminiPart.InlineImage -> partsJson.put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject().put("mimeType", part.mimeType).put("data", part.base64),
                    ),
                )
            }
        }
        val root = JSONObject().put(
            "contents",
            JSONArray().put(JSONObject().put("role", "user").put("parts", partsJson)),
        )
        if (!systemInstruction.isNullOrBlank()) {
            root.put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))),
            )
        }
        val config = JSONObject()
        if (jsonOutput) {
            config.put("responseMimeType", "application/json")
            if (responseSchema != null) config.put("responseSchema", responseSchema)
        }
        // Berpikir seminimal mungkin. Uji 30 Nov 2026 (gemini-3.6-flash, foto tanaman): "minimal" menjawab
        // dalam 3-4 detik dengan hasil sama akuratnya, sedangkan "low" kadang macet sampai 60 detik.
        if (useThinkingConfig) config.put("thinkingConfig", JSONObject().put("thinkingLevel", THINKING_LEVEL))
        if (config.length() > 0) root.put("generationConfig", config)
        return root
    }

    private suspend inline fun <T> withModelFallback(call: (model: String) -> T): T {
        var lastError: GeminiApiException? = null
        for (model in modelOrder()) {
            var attempt = 0
            while (true) {
                try {
                    return call(model).also { activeModel = model }
                } catch (e: GeminiApiException) {
                    lastError = e
                    when {
                        e.status == 404 -> {
                            missingModels += model
                            break
                        }
                        e.isTimeout -> {
                            coolingUntil[model] = System.currentTimeMillis() + cooldownMs
                            break // model macet: langsung ganti ke model berikutnya
                        }
                        e.status in RETRYABLE -> {
                            if (attempt >= retryDelaysMs.size) {
                                coolingUntil[model] = System.currentTimeMillis() + cooldownMs
                                break // ganti ke model berikutnya
                            }
                            delay(retryDelaysMs[attempt])
                            attempt++
                        }
                        else -> throw e
                    }
                }
            }
        }
        throw lastError ?: GeminiApiException(404, "NOT_FOUND", "Model Gemini tidak ditemukan.")
    }

    private fun request(path: String, json: String): Request {
        val key = apiKeyProvider().trim()
        if (key.isEmpty()) {
            throw GeminiApiException(
                0,
                "NO_API_KEY",
                "Konfigurasi Firebase (google-services.json) tidak terbaca, jadi AI tidak bisa dipanggil.",
            )
        }
        val builder = Request.Builder()
            .url("$baseUrl/models/$path")
            .header("x-goog-api-key", key)
            .post(json.toRequestBody(JSON))
        headersProvider().forEach { (name, value) -> if (value.isNotEmpty()) builder.header(name, value) }
        androidPackage?.let { builder.header("X-Android-Package", it) }
        androidCertSha1?.let { builder.header("X-Android-Cert", it) }
        return builder.build()
    }

    /** Menjalankan permintaan; dibatalkan seketika bila coroutine dibatalkan (mis. batas waktu habis). */
    private suspend fun execute(request: Request, timeoutMs: Long? = null): Response = suspendCancellableCoroutine { cont ->
        val call = http.newCall(request)
        if (timeoutMs != null) call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onResponse(call: Call, response: Response) {
                    cont.resume(response) { _, value, _ -> value.close() }
                }

                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(
                            GeminiApiException(
                                0,
                                "NETWORK",
                                "${e.javaClass.simpleName}: ${e.message ?: "-"} [${request.url.host}]",
                                e,
                            ),
                        )
                    }
                }
            },
        )
    }

    companion object {
        /** Model stabil yang cepat dan akurat untuk identifikasi foto (diuji 30 Nov 2026: 4-5 detik). */
        const val PRIMARY_MODEL = "gemini-3.6-flash"

        /** Model terbaru; sering penuh ("high demand") sehingga hanya jadi cadangan. */
        const val FALLBACK_MODEL = "gemini-3.8-flash"

        /** Urutan model yang dicoba; model berikutnya dipakai bila sebelumnya penuh, macet, atau tidak ada. */
        val DEFAULT_MODELS = listOf(PRIMARY_MODEL, LITE_MODEL, FALLBACK_MODEL)

        /** Model ringan: sekitar 2 detik, cadangan pertama bila model utama lambat. */
        const val LITE_MODEL = "gemini-3.5-flash-lite"

        private const val THINKING_LEVEL = "minimal"

        private val RETRYABLE = setOf(500, 502, 503, 504)

        private val JSON = "application/json; charset=utf-8".toMediaType()

        private fun defaultHttpClient() = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .callTimeout(50, TimeUnit.SECONDS)
            .build()

        /** Teks jawaban: candidates[0].content.parts[].text, tanpa bagian "thought". */
        internal fun extractText(root: JSONObject, allowEmpty: Boolean = false): String {
            val blockReason = root.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
            if (blockReason.isNotEmpty()) {
                throw GeminiApiException(200, "BLOCKED", "Permintaan ditolak oleh filter keamanan AI ($blockReason).")
            }
            val candidate = root.optJSONArray("candidates")?.optJSONObject(0)
            val parts = candidate?.optJSONObject("content")?.optJSONArray("parts")
            val text = buildString {
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val part = parts.optJSONObject(i) ?: continue
                        if (part.optBoolean("thought", false)) continue
                        append(part.optString("text", ""))
                    }
                }
            }
            if (text.isEmpty() && !allowEmpty) {
                val reason = candidate?.optString("finishReason").orEmpty()
                throw GeminiApiException(
                    200,
                    "EMPTY",
                    if (reason.isNotEmpty() && reason != "STOP") {
                        "AI tidak memberi jawaban (alasan: $reason). Coba foto atau pertanyaan lain."
                    } else {
                        "AI mengembalikan respons kosong."
                    },
                )
            }
            return text
        }

        internal fun errorFrom(code: Int, body: String): GeminiApiException {
            val error = runCatching { JSONObject(body).optJSONObject("error") }.getOrNull()
            val message = error?.optString("message").orEmpty().ifBlank { body.take(300) }
            val status = error?.optString("status").orEmpty()
            return GeminiApiException(code, status, "HTTP $code $status: $message")
        }
    }
}
