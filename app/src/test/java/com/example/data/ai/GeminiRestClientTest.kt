package com.example.data.ai

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Menjalankan GeminiRestClient terhadap server HTTP lokal yang meniru Gemini API. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GeminiRestClientTest {
    private val requests = mutableListOf<Triple<String, Map<String, String>, JSONObject>>()
    private var availableModels = setOf(GeminiRestClient.PRIMARY_MODEL)
    private var forced: Pair<Int, String>? = null
    private val busyResponses = mutableMapOf<String, Int>()
    private var rejectThinking = false
    private var hang = false
    private val hangModels = mutableSetOf<String>()
    private var server: HttpServer? = null

    private fun client(
        key: String = "test-key",
        http: okhttp3.OkHttpClient = okhttp3.OkHttpClient(),
        perModelTimeoutMs: Long = 20_000L,
    ): GeminiRestClient {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/v1beta/models/") { ex ->
            val path = ex.requestURI.path.removePrefix("/v1beta/models/")
            val headers = mapOf(
                "key" to ex.requestHeaders.getFirst("x-goog-api-key").orEmpty(),
                "pkg" to ex.requestHeaders.getFirst("X-Android-Package").orEmpty(),
                "cert" to ex.requestHeaders.getFirst("X-Android-Cert").orEmpty(),
                "appcheck" to ex.requestHeaders.getFirst("X-Firebase-AppCheck").orEmpty(),
                "appid" to ex.requestHeaders.getFirst("X-Firebase-AppId").orEmpty(),
            )
            requests.add(Triple(path + (ex.requestURI.query?.let { "?$it" } ?: ""), headers, JSONObject(String(ex.requestBody.readBytes()))))
            val model = path.substringBefore(':')
            val f = forced
            val busyLeft = busyResponses[model] ?: 0
            val thinking = requests.last().third.optJSONObject("generationConfig")?.has("thinkingConfig") == true
            when {
                hang || model in hangModels -> Thread.sleep(10_000)
                f != null -> ex.reply(f.first, f.second)
                rejectThinking && thinking -> ex.reply(
                    400,
                    """{"error":{"code":400,"message":"Unknown name \"thinkingConfig\"","status":"INVALID_ARGUMENT"}}""",
                )
                busyLeft != 0 -> {
                    if (busyLeft > 0) busyResponses[model] = busyLeft - 1
                    ex.reply(
                        503,
                        """{"error":{"code":503,"message":"This model is currently experiencing high demand.","status":"UNAVAILABLE"}}""",
                    )
                }
                model !in availableModels -> ex.reply(
                    404,
                    """{"error":{"code":404,"message":"models/$model is not found","status":"NOT_FOUND"}}""",
                )
                path.endsWith(":streamGenerateContent") -> ex.reply(
                    200,
                    "data: " + answer("Halo ") + "\r\n\r\n" + "data: " + answer("dunia") + "\r\n\r\n",
                    "text/event-stream",
                )
                else -> ex.reply(200, answer("""{"common_name":"Cabai"}""", withThought = true))
            }
        }
        s.executor = java.util.concurrent.Executors.newCachedThreadPool() // satu model macet tidak menahan yang lain
        s.start()
        server = s
        return GeminiRestClient(
            apiKeyProvider = { key },
            headersProvider = { mapOf("X-Firebase-AppCheck" to "token-123", "X-Firebase-AppId" to "1:1:android:1", "X-Empty" to "") },
            androidPackage = "com.aistudio.kenalitanaman.kxmpzq",
            androidCertSha1 = "ABCDEF",
            models = listOf(GeminiRestClient.PRIMARY_MODEL, GeminiRestClient.FALLBACK_MODEL),
            baseUrl = "http://127.0.0.1:${s.address.port}/v1beta",
            retryDelaysMs = listOf(10L),
            http = http,
            perModelTimeoutMs = perModelTimeoutMs,
        )
    }

    private fun answer(text: String, withThought: Boolean = false): String {
        val parts = org.json.JSONArray()
        if (withThought) parts.put(JSONObject().put("text", "berpikir...").put("thought", true))
        parts.put(JSONObject().put("text", text))
        return JSONObject().put(
            "candidates",
            org.json.JSONArray().put(
                JSONObject().put("content", JSONObject().put("role", "model").put("parts", parts))
                    .put("finishReason", "STOP"),
            ),
        ).toString()
    }

    private fun HttpExchange.reply(status: Int, body: String, type: String = "application/json") {
        val bytes = body.toByteArray()
        responseHeaders.add("Content-Type", type)
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    @After
    fun stop() {
        server?.stop(0)
    }

    @Test
    fun sendsImageSchemaAndHeadersAndSkipsThoughts() = runBlocking {
        val schema = JSONObject().put("type", "OBJECT")
        val text = client().generate(
            listOf(GeminiPart.InlineImage("QUJD"), GeminiPart.Text("Tanaman apa ini?")),
            systemInstruction = "Kamu ahli botani",
            responseSchema = schema,
        )
        assertEquals("""{"common_name":"Cabai"}""", text)

        val (path, headers, body) = requests.single()
        assertEquals("${GeminiRestClient.PRIMARY_MODEL}:generateContent", path)
        assertEquals("test-key", headers["key"])
        assertEquals("com.aistudio.kenalitanaman.kxmpzq", headers["pkg"])
        assertEquals("ABCDEF", headers["cert"])
        assertEquals("token-123", headers["appcheck"])
        assertEquals("1:1:android:1", headers["appid"])
        val parts = body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertEquals("image/jpeg", parts.getJSONObject(0).getJSONObject("inlineData").getString("mimeType"))
        assertEquals("QUJD", parts.getJSONObject(0).getJSONObject("inlineData").getString("data"))
        assertEquals("Tanaman apa ini?", parts.getJSONObject(1).getString("text"))
        assertEquals("Kamu ahli botani", body.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
        assertEquals("application/json", body.getJSONObject("generationConfig").getString("responseMimeType"))
        assertEquals("OBJECT", body.getJSONObject("generationConfig").getJSONObject("responseSchema").getString("type"))
        assertEquals("minimal", body.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))
    }

    @Test
    fun fallsBackToLatestFlashOn404AndRemembersIt() = runBlocking {
        availableModels = setOf(GeminiRestClient.FALLBACK_MODEL)
        val client = client()
        client.generate(listOf(GeminiPart.Text("a")))
        client.generate(listOf(GeminiPart.Text("b")))
        assertEquals(GeminiRestClient.FALLBACK_MODEL, client.activeModel)
        assertEquals(
            listOf(GeminiRestClient.PRIMARY_MODEL, GeminiRestClient.FALLBACK_MODEL, GeminiRestClient.FALLBACK_MODEL),
            requests.map { it.first.substringBefore(':') },
        )
        assertFalse(requests.first().third.getJSONObject("generationConfig").has("responseMimeType"))
    }

    @Test
    fun retriesWhenBusyThenSwitchesModel() = runBlocking {
        availableModels = setOf(GeminiRestClient.PRIMARY_MODEL, GeminiRestClient.FALLBACK_MODEL)
        busyResponses[GeminiRestClient.PRIMARY_MODEL] = 1
        val client = client()
        client.generate(listOf(GeminiPart.Text("a")))
        assertEquals(listOf(GeminiRestClient.PRIMARY_MODEL, GeminiRestClient.PRIMARY_MODEL), requests.map { it.first.substringBefore(':') })

        requests.clear()
        busyResponses[GeminiRestClient.PRIMARY_MODEL] = -1 // selalu sibuk
        client.generate(listOf(GeminiPart.Text("b")))
        assertEquals(
            listOf(GeminiRestClient.PRIMARY_MODEL, GeminiRestClient.PRIMARY_MODEL, GeminiRestClient.FALLBACK_MODEL),
            requests.map { it.first.substringBefore(':') },
        )
        assertEquals(GeminiRestClient.FALLBACK_MODEL, client.activeModel)

        // Model yang baru sibuk diistirahatkan: permintaan berikutnya langsung ke model cadangan.
        requests.clear()
        client.generate(listOf(GeminiPart.Text("c")))
        assertEquals(listOf(GeminiRestClient.FALLBACK_MODEL), requests.map { it.first.substringBefore(':') })
    }

    @Test
    fun reportsBusyWhenEveryModelIsBusy() = runBlocking {
        availableModels = setOf(GeminiRestClient.PRIMARY_MODEL, GeminiRestClient.FALLBACK_MODEL)
        busyResponses[GeminiRestClient.PRIMARY_MODEL] = -1
        busyResponses[GeminiRestClient.FALLBACK_MODEL] = -1
        try {
            client().generate(listOf(GeminiPart.Text("a")))
            fail("expected error")
        } catch (e: GeminiApiException) {
            assertEquals(503, e.status)
        }
        assertEquals(4, requests.size)
    }

    @Test
    fun dropsThinkingConfigWhenServerRejectsIt() = runBlocking {
        rejectThinking = true
        val client = client()
        assertEquals("""{"common_name":"Cabai"}""", client.generate(listOf(GeminiPart.Text("a"))))
        client.generate(listOf(GeminiPart.Text("b")))
        assertEquals(
            listOf(true, false, false),
            requests.map { it.third.optJSONObject("generationConfig")?.has("thinkingConfig") == true },
        )
    }

    @Test
    fun switchesModelWhenOneHangs() = runBlocking {
        availableModels = setOf(GeminiRestClient.PRIMARY_MODEL, GeminiRestClient.FALLBACK_MODEL)
        hangModels += GeminiRestClient.PRIMARY_MODEL
        val client = client(perModelTimeoutMs = 1_000L)
        assertEquals("""{"common_name":"Cabai"}""", client.generate(listOf(GeminiPart.Text("a"))))
        assertEquals(GeminiRestClient.FALLBACK_MODEL, client.activeModel)
        assertEquals(
            listOf(GeminiRestClient.PRIMARY_MODEL, GeminiRestClient.FALLBACK_MODEL),
            requests.map { it.first.substringBefore(':') },
        )
    }

    @Test
    fun timeoutCancelsHangingRequestQuickly() = runBlocking {
        hang = true
        val client = client()
        val started = System.currentTimeMillis()
        val result: String? = kotlinx.coroutines.withTimeoutOrNull(500L) { client.generate(listOf(GeminiPart.Text("a"))) }
        assertEquals(null, result)
        assertTrue(System.currentTimeMillis() - started < 3_000)
    }

    @Test
    fun streamsSseChunks() = runBlocking {
        val chunks = client().generateStream(listOf(GeminiPart.Text("hai"))).toList()
        assertEquals(listOf("Halo ", "dunia"), chunks)
        assertEquals("${GeminiRestClient.PRIMARY_MODEL}:streamGenerateContent?alt=sse", requests.single().first)
    }

    @Test
    fun reportsApiErrorsAndMissingKey() = runBlocking {
        forced = 400 to """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}"""
        try {
            client().generate(listOf(GeminiPart.Text("a")))
            fail("expected error")
        } catch (e: GeminiApiException) {
            assertEquals(400, e.status)
            assertTrue(e.message!!.contains("API key not valid"))
        }

        try {
            GeminiRestClient(apiKeyProvider = { " " }).generate(listOf(GeminiPart.Text("a")))
            fail("expected error")
        } catch (e: GeminiApiException) {
            assertEquals("NO_API_KEY", e.apiStatus)
        }
    }
}
