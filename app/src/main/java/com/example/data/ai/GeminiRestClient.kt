package com.example.data.ai

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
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
) : Exception(message, cause)

/** Satu bagian isi permintaan: teks atau gambar (base64). */
sealed interface GeminiPart {
    data class Text(val text: String) : GeminiPart
    data class InlineImage(val base64: String, val mimeType: String = "image/jpeg") : GeminiPart
}

/**
 * Klien REST langsung ke Gemini Developer API (generativelanguage.googleapis.com) memakai API key
 * dari Google AI Studio. Dipakai sebagai pengganti Firebase AI Logic, yang membutuhkan
 * google-services.json asli dari project Firebase yang sudah dikonfigurasi.
 *
 * Header X-Android-Package dan X-Android-Cert dikirim supaya API key bisa dibatasi ke aplikasi
 * ini (pembatasan "Android apps" di Google Cloud Console).
 */
class GeminiRestClient(
    private val apiKeyProvider: () -> String,
    private val androidPackage: String? = null,
    private val androidCertSha1: String? = null,
    private val models: List<String> = listOf(PRIMARY_MODEL, FALLBACK_MODEL),
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
    private val http: OkHttpClient = defaultHttpClient(),
) {
    /** Model yang terakhir berhasil; model berikutnya di [models] dicoba bila server menjawab 404. */
    @Volatile
    var activeModel: String = models.first()
        private set

    suspend fun generate(
        parts: List<GeminiPart>,
        systemInstruction: String? = null,
        responseSchema: JSONObject? = null,
        jsonOutput: Boolean = responseSchema != null,
    ): String = withContext(Dispatchers.IO) {
        val body = buildRequest(parts, systemInstruction, responseSchema, jsonOutput).toString()
        withModelFallback { model ->
            execute(request("$model:generateContent", body)).use { response ->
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
        if (jsonOutput) {
            val config = JSONObject().put("responseMimeType", "application/json")
            if (responseSchema != null) config.put("responseSchema", responseSchema)
            root.put("generationConfig", config)
        }
        return root
    }

    private inline fun <T> withModelFallback(call: (model: String) -> T): T {
        val start = models.indexOf(activeModel).coerceAtLeast(0)
        var lastError: GeminiApiException? = null
        for (model in models.drop(start)) {
            try {
                return call(model).also { activeModel = model }
            } catch (e: GeminiApiException) {
                if (e.status != 404) throw e
                lastError = e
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
                "API key Gemini belum diatur. Isi GEMINI_API_KEY di file .env (atau secret GitHub Actions) lalu build ulang.",
            )
        }
        val builder = Request.Builder()
            .url("$baseUrl/models/$path")
            .header("x-goog-api-key", key)
            .post(json.toRequestBody(JSON))
        androidPackage?.let { builder.header("X-Android-Package", it) }
        androidCertSha1?.let { builder.header("X-Android-Cert", it) }
        return builder.build()
    }

    private fun execute(request: Request): Response = try {
        http.newCall(request).execute()
    } catch (e: IOException) {
        throw GeminiApiException(0, "NETWORK", "Tidak dapat terhubung ke server AI: ${e.message}", e)
    }

    companion object {
        const val PRIMARY_MODEL = "gemini-3.8-flash"

        /** Alias Google yang selalu menunjuk ke Gemini Flash terbaru. */
        const val FALLBACK_MODEL = "gemini-flash-latest"

        private val JSON = "application/json; charset=utf-8".toMediaType()

        private fun defaultHttpClient() = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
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
