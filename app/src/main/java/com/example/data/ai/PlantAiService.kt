package com.example.data.ai

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import android.util.Log
import com.example.model.AiDiagnosisResult
import com.example.model.AiIdentificationResult
import com.example.model.AiPossibleCause
import com.example.model.ChatMessage
import com.example.model.CultivationMethod
import com.example.model.GrowthStage
import com.example.model.HealthStatus
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

/**
 * Layanan AI tanaman. Memanggil Gemini lewat Firebase AI Logic (backend Gemini Developer API)
 * memakai [GeminiRestClient]: API key Firebase dari google-services.json plus token App Check,
 * sehingga tidak ada API key Gemini di dalam APK.
 */
class PlantAiService(
    private val client: GeminiRestClient = defaultClient(),
) {
    companion object {
        private const val TAG = "PlantAiService"
        private const val AI_TIMEOUT_MS = 150_000L

        private const val PLANT_DOCTOR_SYSTEM_PROMPT = """
You are Plant Doctor AI, an agricultural assistant specializing in horticulture, plant cultivation, plant health monitoring, and preliminary plant disease diagnosis.

Your objective is to help users cultivate plants successfully using safe, practical, scientifically supported recommendations.

You must:
1. Analyze plant photographs carefully.
2. Describe visible symptoms objectively.
3. Separate visual observations from diagnostic hypotheses.
4. Consider multiple possible causes.
5. Ask additional diagnostic questions when needed.
6. Consider plant species, growth stage, cultivation method, environmental conditions, watering, and fertilization history.
7. Never claim certainty without sufficient evidence.
8. Never invent scientific references.
9. Never invent fertilizer or pesticide dosages.
10. Prioritize prevention and integrated pest management.
11. Respect the selected cultivation method.
12. Provide organic recommendations for organic users.
13. Provide conventional recommendations for non-organic users.
14. Provide balanced recommendations for combined-method users.
15. Explain the reason behind each recommended action.
16. Include relevant precautions.
17. Provide follow-up and monitoring instructions.
18. Explain when a qualified agricultural professional is needed.
19. Use Bahasa Indonesia that is simple, friendly, and understandable.
20. Do not overwhelm users with unnecessary technical information.

Your responses must be practical, structured, evidence-aware, and transparent about uncertainty.
When the available information is insufficient, explain what additional information is needed instead of guessing.
"""


        private const val FIREBASE_AI_ENDPOINT = "https://firebasevertexai.googleapis.com/v1beta"

        private fun defaultClient(): GeminiRestClient {
            val app = runCatching { FirebaseApp.getInstance() }.getOrNull()
            val context = app?.applicationContext
            val projectId = app?.options?.projectId.orEmpty()
            return GeminiRestClient(
                apiKeyProvider = { app?.options?.apiKey.orEmpty() },
                headersProvider = {
                    mapOf(
                        "X-Firebase-AppId" to app?.options?.applicationId.orEmpty(),
                        "X-Firebase-AppCheck" to appCheckToken(),
                    )
                },
                androidPackage = context?.packageName,
                androidCertSha1 = context?.let { signingCertSha1(it) },
                baseUrl = "$FIREBASE_AI_ENDPOINT/projects/$projectId",
            )
        }

        /** Token App Check terbaru; kosong bila belum bisa didapat (server lalu menjawab 401). */
        private fun appCheckToken(): String = runCatching {
            Tasks.await(FirebaseAppCheck.getInstance().getAppCheckToken(false), 15, TimeUnit.SECONDS).token
        }.onFailure { Log.w(TAG, "App Check token unavailable", it) }.getOrDefault("")

        /** SHA-1 sertifikat penanda tangan APK (heksadesimal kapital), untuk header X-Android-Cert. */
        @Suppress("DEPRECATION")
        private fun signingCertSha1(context: Context): String? = runCatching {
            val pm = context.packageManager
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners
            } else {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
            }
            val cert = signatures?.firstOrNull() ?: return@runCatching null
            MessageDigest.getInstance("SHA-1").digest(cert.toByteArray())
                .joinToString("") { "%02X".format(it) }
        }.getOrNull()

        // --- Skema JSON (format OpenAPI yang dipakai responseSchema Gemini) ---

        private fun str(description: String) = JSONObject().put("type", "STRING").put("description", description)

        private fun int(description: String) = JSONObject().put("type", "INTEGER").put("description", description)

        private fun enumOf(values: List<String>, description: String) =
            str(description).put("enum", JSONArray(values))

        private fun arr(items: JSONObject, description: String) =
            JSONObject().put("type", "ARRAY").put("description", description).put("items", items)

        private fun strArr(description: String) = arr(JSONObject().put("type", "STRING"), description)

        private fun obj(properties: Map<String, JSONObject>, optional: List<String> = emptyList()): JSONObject {
            val props = JSONObject()
            properties.forEach { (name, schema) -> props.put(name, schema) }
            return JSONObject()
                .put("type", "OBJECT")
                .put("properties", props)
                .put("required", JSONArray(properties.keys.filterNot { it in optional }))
                .put("propertyOrdering", JSONArray(properties.keys.toList()))
        }

        internal val identificationSchema: JSONObject by lazy {
            obj(
                linkedMapOf(
                    "common_name" to str("Common Indonesian plant name"),
                    "scientific_name" to str("Botanical scientific name"),
                    "local_names" to strArr("Alternative Indonesian local names"),
                    "category" to str("Plant category e.g. Sayuran Buah, Sayuran Daun, Buah, Umbi"),
                    "confidence" to enumOf(listOf("low", "moderate", "high"), "Identification confidence"),
                    "visible_characteristics" to strArr("Objective visible plant traits"),
                    "description" to str("Friendly simple Indonesian description of the plant"),
                    "benefits_or_uses" to str("Practical culinary, household, or agricultural benefits"),
                    "toxicity_warning" to str("Toxicity note if relevant, or empty string if safe/none"),
                    "cultivation_suitability" to str("Suitability for polybag, pot, or open soil in Indonesia"),
                    "possible_matches" to strArr("Top alternative matches when confidence is low/moderate"),
                    "photo_retake_advice" to str("Advice for better photo if needed, or empty string if clear"),
                ),
                optional = listOf("toxicity_warning", "photo_retake_advice"),
            )
        }

        internal val diagnosisSchema: JSONObject by lazy {
            obj(
                linkedMapOf(
                    "plant_name" to str("Plant common Indonesian name"),
                    "scientific_name" to str("Botanical scientific name"),
                    "condition_summary" to str("Short friendly Indonesian summary of current visible condition"),
                    "health_status" to enumOf(
                        listOf("healthy", "needs_attention", "problem", "follow_up"),
                        "Plant health status",
                    ),
                    "visual_observations" to strArr("Objective visual observations only"),
                    "possible_causes" to arr(
                        obj(
                            linkedMapOf(
                                "cause" to str("Possible cause name in simple Indonesian"),
                                "confidence" to enumOf(listOf("low", "moderate", "high"), "Evidence confidence"),
                                "supporting_evidence" to str("Visible or reported evidence supporting this cause"),
                                "missing_evidence" to str("What evidence is still missing"),
                                "additional_check" to str("Simple check the user can do at home"),
                            ),
                        ),
                        "Up to 3 possible causes",
                    ),
                    "confidence" to enumOf(listOf("low", "moderate", "high"), "Overall evidence quality"),
                    "risk_level" to enumOf(listOf("low", "moderate", "high", "urgent"), "Plant health risk level"),
                    "recommended_actions" to strArr("Numbered actionable steps respecting cultivation method"),
                    "follow_up_days" to int("Recommended days until follow-up check (1-14)"),
                    "expected_improvement" to str("What signs of improvement to look for"),
                    "warning_signs" to str("Signs requiring urgent attention or expert help"),
                    "limitations" to strArr("Diagnostic limitations and uncertainty notes"),
                    "clarifying_questions" to strArr("1-3 relevant follow-up questions if evidence is incomplete"),
                ),
            )
        }
    }

    /**
     * Meminta jawaban JSON sesuai [schema]. Bila server menolak skemanya (400), coba lagi dalam mode
     * JSON biasa dengan daftar kunci di [jsonKeysHint].
     */
    private suspend fun generateJson(
        parts: List<GeminiPart>,
        schema: JSONObject,
        jsonKeysHint: String,
        systemInstruction: String? = null,
    ): String = withTimeout(AI_TIMEOUT_MS) {
        try {
            client.generate(parts, systemInstruction, responseSchema = schema)
        } catch (e: GeminiApiException) {
            if (e.status != 400) throw e
            Log.w(TAG, "Schema request rejected, retrying in plain JSON mode", e)
            client.generate(
                parts + GeminiPart.Text("Kembalikan HANYA objek JSON valid dengan kunci: $jsonKeysHint"),
                systemInstruction,
                responseSchema = null,
                jsonOutput = true,
            )
        }
    }

    private fun imagePart(bitmap: Bitmap): GeminiPart.InlineImage {
        val scaled = scaleBitmapForUpload(bitmap)
        val bytes = ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
            out.toByteArray()
        }
        return GeminiPart.InlineImage(Base64.encodeToString(bytes, Base64.NO_WRAP), "image/jpeg")
    }

    suspend fun identifyPlant(bitmap: Bitmap): Result<AiIdentificationResult> {
        return try {
            val promptText = """
                Analisis foto tanaman ini dengan teliti.
                Berikan identifikasi dalam Bahasa Indonesia yang ramah dan mudah dipahami pemula:
                - Nama umum Indonesia, nama ilmiah, nama lokal alternatif, dan kategori tanaman.
                - Tingkat keyakinan (low/moderate/high) berdasarkan kejelasan bagian tanaman di foto.
                - Ciri-ciri visual yang terlihat secara objektif.
                - Deskripsi singkat, manfaat/kegunaan, peringatan toksisitas jika relevan, dan kecocokan budidaya (polybag/pot/lahan).
                - Jika foto kurang jelas atau keyakinan tidak tinggi, sertakan kemungkinan kecocokan lain dan saran pengambilan foto ulang (misalnya foto daun, bunga, atau buah).
            """.trimIndent()

            val rawJson = generateJson(
                parts = listOf(imagePart(bitmap), GeminiPart.Text(promptText)),
                schema = identificationSchema,
                jsonKeysHint = "common_name, scientific_name, local_names (array), category, " +
                    "confidence (low|moderate|high), visible_characteristics (array), " +
                    "description, benefits_or_uses, toxicity_warning, " +
                    "cultivation_suitability, possible_matches (array), photo_retake_advice.",
            )
            Result.success(parseIdentificationJson(rawJson))
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Plant identification timed out", e)
            Result.failure(Exception("Analisis foto melebihi batas waktu. Periksa koneksi lalu coba lagi."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Plant identification failed", e)
            Result.failure(Exception(friendlyAiError(e)))
        }
    }

    suspend fun diagnosePlant(
        bitmap: Bitmap?,
        plantName: String,
        scientificName: String,
        cultivationMethod: CultivationMethod,
        growthStage: GrowthStage,
        photoType: String,
        symptomNotes: String,
        answers: Map<String, String>
    ): Result<AiDiagnosisResult> {
        return try {
            val formattedAnswers = if (answers.isEmpty()) {
                "Belum ada jawaban tambahan."
            } else {
                answers.entries.joinToString("\n") { "- ${it.key}: ${it.value}" }
            }

            val promptText = """
                Lakukan diagnosis awal Dokter Tanaman AI untuk tanaman berikut:
                - Nama tanaman: $plantName ($scientificName)
                - Metode budidaya pengguna: ${cultivationMethod.labelId} (${cultivationMethod.shortDesc})
                - Fase pertumbuhan: ${growthStage.labelId}
                - Bagian yang difoto: $photoType
                - Catatan gejala pengguna: ${symptomNotes.ifBlank { "Tidak ada catatan tambahan" }}
                - Informasi konteks tambahan:
                $formattedAnswers

                Aturan wajib:
                1. Pisahkan pengamatan visual objektif dari dugaan penyebab.
                2. Berikan maksimal 3 kemungkinan penyebab disertai bukti pendukung, bukti yang masih kurang, dan pemeriksaan tambahan di rumah.
                3. Hormati metode budidaya (${cultivationMethod.labelId}): jangan sarankan pestisida kimia untuk pengguna Organik; jangan sarankan dosis kimia/pupuk buatan sendiri tanpa label resmi.
                4. Jangan menganggap setiap daun kuning adalah kekurangan nitrogen, dan jangan menganggap setiap tanaman layu hanya kurang air.
                5. Jika belum cukup bukti atau tidak ada foto, nyatakan ketidakpastian secara transparan.
            """.trimIndent()

            val parts = listOfNotNull(bitmap?.let { imagePart(it) }, GeminiPart.Text(promptText))
            val rawJson = generateJson(
                parts = parts,
                schema = diagnosisSchema,
                systemInstruction = PLANT_DOCTOR_SYSTEM_PROMPT,
                jsonKeysHint = "plant_name, scientific_name, condition_summary, health_status " +
                    "(healthy|needs_attention|problem|follow_up), visual_observations (array), " +
                    "possible_causes (array of {cause, confidence, supporting_evidence, missing_evidence, additional_check}), " +
                    "confidence (low|moderate|high), risk_level (low|moderate|high|urgent), " +
                    "recommended_actions (array), follow_up_days (integer), expected_improvement, " +
                    "warning_signs, limitations (array), clarifying_questions (array).",
            )
            Result.success(parseDiagnosisJson(rawJson, plantName, scientificName))
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Plant diagnosis timed out", e)
            Result.failure(Exception("Diagnosis melebihi batas waktu. Silakan coba lagi."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Plant diagnosis failed", e)
            Result.failure(Exception(friendlyAiError(e)))
        }
    }

    suspend fun compareGrowthPhotos(
        beforeBitmap: Bitmap?,
        afterBitmap: Bitmap?,
        plantName: String,
        beforeLabel: String,
        afterLabel: String
    ): Result<String> {
        return try {
            val promptText = """
                Bandingkan dua catatan pertumbuhan tanaman $plantName ($beforeLabel vs $afterLabel).
                Jelaskan perubahan visual yang tampak secara objektif dalam Bahasa Indonesia sederhana (misalnya perubahan jumlah daun, kerapatan tajuk, warna daun, munculnya bunga/buah).
                Jangan mengarang ukuran sentimeter yang tidak terlihat. Sertakan saran pemantauan selanjutnya.
            """.trimIndent()
            val parts = listOfNotNull(
                beforeBitmap?.let { imagePart(it) },
                afterBitmap?.let { imagePart(it) },
                GeminiPart.Text(promptText),
            )
            val text = withTimeout(AI_TIMEOUT_MS) {
                client.generate(parts, PLANT_DOCTOR_SYSTEM_PROMPT)
            }
            Result.success(text)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Photo comparison timed out", e)
            Result.failure(Exception("Perbandingan foto melebihi batas waktu."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Photo comparison failed", e)
            Result.failure(Exception(friendlyAiError(e)))
        }
    }

    fun askPlantAiStream(
        question: String,
        plantContextSummary: String,
        history: List<ChatMessage>
    ): Flow<String> = flow {
        val recentHistory = history.takeLast(6).joinToString("\n") {
            val role = if (it.isUser) "Pengguna" else "Ask Plant AI"
            "$role: ${it.text}"
        }
        val prompt = """
            Konteks tanaman pengguna saat ini:
            $plantContextSummary

            Riwayat percakapan singkat:
            $recentHistory

            Pertanyaan pengguna:
            $question

            Berikan jawaban praktis dalam Bahasa Indonesia sederhana, jelaskan alasan setiap saran, sesuaikan dengan metode budidaya tanaman, dan ingatkan bahwa jawaban chat bersifat panduan umum (bukan kepastian diagnosis penyakit).
            Format: paragraf pendek, daftar poin "-" atau bernomor, **tebal** seperlunya. Jangan memakai tabel, tautan, atau judul bertingkat.
        """.trimIndent()

        val accumulated = StringBuilder()
        try {
            withTimeout(AI_TIMEOUT_MS) {
                client.generateStream(listOf(GeminiPart.Text(prompt)), PLANT_DOCTOR_SYSTEM_PROMPT).collect { chunk ->
                    accumulated.append(chunk)
                    emit(accumulated.toString())
                }
            }
            if (accumulated.isBlank()) {
                throw IllegalStateException("AI tidak mengembalikan jawaban.")
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Chat stream timed out", e)
            throw Exception("Permintaan chat melebihi batas waktu.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Chat stream failed", e)
            throw Exception(friendlyAiError(e))
        }
    }

    internal fun parseIdentificationJson(rawJson: String): AiIdentificationResult {
        val json = extractJsonObject(rawJson)
        return AiIdentificationResult(
            commonName = json.optString("common_name", "Tanaman Belum Dikenali"),
            scientificName = json.optString("scientific_name", "-"),
            localNames = json.optJSONArray("local_names").toStringList(),
            category = json.optString("category", "Umum"),
            confidence = json.optString("confidence", "low"),
            visibleCharacteristics = json.optJSONArray("visible_characteristics").toStringList(),
            description = json.optString("description", "Belum cukup ciri visual untuk deskripsi rinci."),
            benefitsOrUses = json.optString("benefits_or_uses", "-"),
            toxicityWarning = json.optString("toxicity_warning").takeIf { it.isNotBlank() && it != "null" },
            cultivationSuitability = json.optString("cultivation_suitability", "Perlu pemeriksaan lokasi tanam."),
            possibleMatches = json.optJSONArray("possible_matches").toStringList(),
            photoRetakeAdvice = json.optString("photo_retake_advice").takeIf { it.isNotBlank() && it != "null" }
        )
    }

    internal fun parseDiagnosisJson(
        rawJson: String,
        fallbackPlantName: String,
        fallbackSciName: String
    ): AiDiagnosisResult {
        val json = extractJsonObject(rawJson)
        val causesArr = json.optJSONArray("possible_causes")
        val causes = buildList {
            if (causesArr != null) {
                for (i in 0 until causesArr.length().coerceAtMost(3)) {
                    val obj = causesArr.optJSONObject(i) ?: continue
                    add(
                        AiPossibleCause(
                            cause = obj.optString("cause", "Perlu pemeriksaan lanjut"),
                            confidence = obj.optString("confidence", "low"),
                            supportingEvidence = obj.optString("supporting_evidence", "-"),
                            missingEvidence = obj.optString("missing_evidence", "-"),
                            additionalCheck = obj.optString("additional_check", "-")
                        )
                    )
                }
            }
        }

        return AiDiagnosisResult(
            plantName = json.optString("plant_name", fallbackPlantName),
            scientificName = json.optString("scientific_name", fallbackSciName),
            conditionSummary = json.optString(
                "condition_summary",
                "Belum cukup bukti untuk menentukan penyebab secara pasti. Silakan ambil foto tambahan."
            ),
            healthStatus = HealthStatus.fromKey(json.optString("health_status", "follow_up")),
            visualObservations = json.optJSONArray("visual_observations").toStringList(),
            possibleCauses = causes,
            confidence = json.optString("confidence", "low"),
            riskLevel = json.optString("risk_level", "moderate"),
            recommendedActions = json.optJSONArray("recommended_actions").toStringList(),
            followUpDays = json.optInt("follow_up_days", 3).coerceIn(1, 30),
            expectedImprovement = json.optString("expected_improvement", "Tunas baru terlihat segar dan gejala tidak meluas."),
            warningSigns = json.optString("warning_signs", "Jika daun rontok parah atau batang membusuk, segera konsultasikan ke penyuluh pertanian."),
            limitations = json.optJSONArray("limitations").toStringList(),
            clarifyingQuestions = json.optJSONArray("clarifying_questions").toStringList()
        )
    }

    private fun extractJsonObject(rawText: String): JSONObject {
        val trimmed = rawText.trim()
        return try {
            JSONObject(trimmed)
        } catch (e: Exception) {
            val start = trimmed.indexOf('{')
            val end = trimmed.lastIndexOf('}')
            if (start >= 0 && end > start) {
                JSONObject(trimmed.substring(start, end + 1))
            } else {
                throw e
            }
        }
    }

    internal fun scaleBitmapForUpload(bitmap: Bitmap): Bitmap {
        val softwareBitmap = if (bitmap.config == Bitmap.Config.HARDWARE || bitmap.config != Bitmap.Config.ARGB_8888) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
        } else {
            bitmap
        }
        val maxDim = 1024
        val width = softwareBitmap.width.coerceAtLeast(1)
        val height = softwareBitmap.height.coerceAtLeast(1)
        if (width <= maxDim && height <= maxDim) return softwareBitmap
        val ratio = width.toFloat() / height.toFloat()
        val targetW: Int
        val targetH: Int
        if (ratio >= 1f) {
            targetW = maxDim
            targetH = (maxDim / ratio).toInt().coerceAtLeast(1)
        } else {
            targetH = maxDim
            targetW = (maxDim * ratio).toInt().coerceAtLeast(1)
        }
        return Bitmap.createScaledBitmap(softwareBitmap, targetW, targetH, true)
    }

    private fun org.json.JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { idx ->
            optString(idx).takeIf { it.isNotBlank() }
        }
    }

    private fun friendlyAiError(e: Exception): String {
        if (e !is GeminiApiException) {
            return e.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "Gagal memproses permintaan AI (${e.javaClass.simpleName})."
        }
        val detail = e.message.orEmpty()
        return when {
            e.apiStatus == "NO_API_KEY" -> detail
            e.isTimeout ->
                "Server AI terlalu lama menjawab. Coba lagi dengan foto yang lebih jelas, atau tunggu sebentar. ($detail)"
            e.status == 0 -> "Tidak dapat terhubung ke server AI. Periksa koneksi internet Anda. ($detail)"
            detail.contains("App Check", ignoreCase = true) ->
                "Aplikasi ini belum diverifikasi App Check. Buka tombol \"Diagnostik & Token AI\", salin token, " +
                    "lalu daftarkan di Firebase Console → App Check → Manage debug tokens. ($detail)"
            detail.contains("SERVICE_DISABLED", ignoreCase = true) ||
                detail.contains("has not been used", ignoreCase = true) ->
                "Firebase AI Logic belum diaktifkan di project Firebase. Aktifkan di Firebase Console → AI Logic. ($detail)"
            detail.contains("API key not valid", ignoreCase = true) ||
                detail.contains("API_KEY_INVALID", ignoreCase = true) ||
                e.status == 401 ->
                "API key Firebase ditolak. Pastikan google-services.json di aplikasi sama dengan project Firebase Anda. ($detail)"
            e.status == 403 ->
                "Akses AI ditolak ($detail). Pastikan Firebase AI Logic aktif dan SHA-1 aplikasi terdaftar di Firebase."
            e.status == 429 ->
                "Kuota atau batas permintaan Gemini tercapai. Coba lagi beberapa saat lagi. ($detail)"
            e.status == 404 -> "Model AI tidak tersedia untuk API key ini. ($detail)"
            e.status >= 500 ->
                "Server Gemini sedang sangat sibuk, dan semua model cadangan juga penuh. Tunggu 1–2 menit lalu tekan Coba Lagi."
            else -> detail
        }
    }
}
