package com.example.data.remote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.TextPart
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

data class AiGeneratedProductDraft(
    val namaProduk: String,
    val kategori: String,
    val hargaBeli: Long,
    val hargaJual: Long,
    val stok: Int,
    val satuan: String,
    val kodeBarcode: String,
    val deskripsiSingkat: String,
    val imagePrompt: String
)

/**
 * Generates structured single/multi product metadata (via gemini-4-hydrogen + gemini-3.5-flash-lite failover)
 * and commercial product photography (via gemini-nano-banana-2.1 + gemini-3.1-flash-lite-image failover)
 * through Firebase AI Logic.
 */
class AiProductGenerator(
    private val context: Context,
    private val backendSessionProvider: (suspend () -> PrivateApiClient.BackendAiSession?)? = null
) {

    companion object {
        private const val TAG = "AiProductGenerator"
        private const val PRIMARY_TIMEOUT_MS = 35_000L
        private const val FALLBACK_TIMEOUT_MS = 45_000L
        private const val PRIMARY_IMAGE_TIMEOUT_MS = 60_000L
        private const val FALLBACK_IMAGE_TIMEOUT_MS = 60_000L

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:404|429|500|502|503|504)\\b")
        private val AUTH_ABORT_HTTP_STATUS_REGEX = Regex("\\b(?:401|403)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded",
            "not found",
            "temporarily"
        )

        internal fun extractJsonObject(raw: String): String {
            val trimmed = raw.trim()
            val start = trimmed.indexOf('{')
            val end = trimmed.lastIndexOf('}')
            return if (start >= 0 && end > start) {
                trimmed.substring(start, end + 1)
            } else {
                trimmed
            }
        }

        internal fun parseSingleProductJsonObj(
            obj: JSONObject,
            fallbackName: String,
            indexOffset: Int = 0
        ): AiGeneratedProductDraft {
            val rawBarcode = obj.optString("kode_barcode", "").filter { it.isDigit() }
            val fallbackBarcode = "899${(System.currentTimeMillis() + indexOffset).toString().takeLast(10)}"
            val barcode = if (rawBarcode.length >= 8) rawBarcode.take(13) else fallbackBarcode
            val hargaBeli = obj.optLong("harga_beli", 10_000L).coerceAtLeast(500L)
            val hargaJual = obj.optLong("harga_jual", hargaBeli + 5_000L).coerceAtLeast(hargaBeli)
            val nama = obj.optString("nama_produk", fallbackName.take(40)).ifBlank { fallbackName.take(40) }
            return AiGeneratedProductDraft(
                namaProduk = nama,
                kategori = obj.optString("kategori", "Umum").ifBlank { "Umum" },
                hargaBeli = hargaBeli,
                hargaJual = hargaJual,
                stok = obj.optInt("stok_awal", 20).coerceAtLeast(1),
                satuan = obj.optString("satuan", "pcs").ifBlank { "pcs" },
                kodeBarcode = barcode,
                deskripsiSingkat = obj.optString("deskripsi_singkat", ""),
                imagePrompt = obj.optString(
                    "image_prompt",
                    "Professional studio product photograph of $nama, centered, soft clean commercial lighting, neutral light gray studio background, sharp focus, no text overlay"
                ).ifBlank {
                    "Professional studio product photograph of $nama, centered, soft clean commercial lighting, neutral light gray studio background, sharp focus, no text overlay"
                }
            )
        }

        internal fun parseMultipleProductsJson(
            rawText: String,
            fallbackPrompt: String
        ): List<AiGeneratedProductDraft> {
            val trimmed = rawText.trim()
            if (trimmed.isBlank()) {
                throw IllegalStateException("Model AI mengembalikan respons kosong.")
            }

            // Support { "products": [...] }, bare JSON array [...], or single {...}
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                return (0 until arr.length()).mapNotNull { idx ->
                    arr.optJSONObject(idx)?.let { parseSingleProductJsonObj(it, fallbackPrompt, idx) }
                }
            }

            val jsonText = extractJsonObject(trimmed)
            val obj = JSONObject(jsonText)
            val arr = obj.optJSONArray("products")
            if (arr != null && arr.length() > 0) {
                val items = (0 until arr.length()).mapNotNull { idx ->
                    arr.optJSONObject(idx)?.let { parseSingleProductJsonObj(it, fallbackPrompt, idx) }
                }
                if (items.isNotEmpty()) return items
            }

            if (obj.has("nama_produk")) {
                return listOf(parseSingleProductJsonObj(obj, fallbackPrompt, 0))
            }

            throw IllegalStateException("Daftar produk AI tidak ditemukan dalam respons JSON.")
        }
    }

    private val productSchema = Schema.obj(
        properties = mapOf(
            "nama_produk" to Schema.string(description = "Nama produk komersial singkat dan jelas dalam Bahasa Indonesia"),
            "kategori" to Schema.string(description = "Kategori produk seperti Makanan, Minuman, Snack, Sembako, Elektronik, Pakaian, Alat Tulis, Lainnya"),
            "harga_beli" to Schema.integer(description = "Estimasi harga modal/HPP dalam Rupiah (angka bulat tanpa titik/Rp)"),
            "harga_jual" to Schema.integer(description = "Estimasi harga jual retail yang wajar dalam Rupiah, lebih tinggi dari harga_beli"),
            "stok_awal" to Schema.integer(description = "Saran jumlah stok awal minimal 10"),
            "satuan" to Schema.string(description = "Satuan pendek seperti pcs, cup, btl, box, kg, pack"),
            "kode_barcode" to Schema.string(description = "Kode barcode numerik 13 digit dimulai dengan 899"),
            "deskripsi_singkat" to Schema.string(description = "Deskripsi singkat 1 kalimat mengenai produk"),
            "image_prompt" to Schema.string(description = "Detailed studio product photography prompt in English describing the product cleanly on a soft neutral backdrop")
        ),
        optionalProperties = listOf("deskripsi_singkat")
    )

    private val multiProductSchema = Schema.obj(
        properties = mapOf(
            "products" to Schema.array(
                items = productSchema,
                description = "Daftar produk katalog POS lengkap sesuai permintaan pengguna"
            )
        )
    )

    private fun structuredConfig(level: ThinkingLevel, schema: Schema = productSchema, maxTokens: Int = 4096) =
        generationConfig {
            responseMimeType = "application/json"
            responseSchema = schema
            maxOutputTokens = maxTokens
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        }

    private val primaryTextModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = structuredConfig(ThinkingLevel.LOW, productSchema, 4096)
        )
    }

    private val fallbackTextModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = structuredConfig(ThinkingLevel.MINIMAL, productSchema, 4096)
        )
    }

    private val primaryMultiTextModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = structuredConfig(ThinkingLevel.LOW, multiProductSchema, 8192)
        )
    }

    private val fallbackMultiTextModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = structuredConfig(ThinkingLevel.MINIMAL, multiProductSchema, 8192)
        )
    }

    private val primaryImageModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    private val primaryImageTextModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.TEXT, ResponseModality.IMAGE)
            }
        )
    }

    private val fallbackImageModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.1-flash-lite-image",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    private val tertiaryImageModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3-pro-image",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.TEXT, ResponseModality.IMAGE)
            }
        )
    }

    private val simpleTextPrimaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                maxOutputTokens = 120
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val simpleTextFallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                maxOutputTokens = 120
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private val directApiKey: String
        get() = BuildConfig.GEMINI_API_KEY
            .trim()
            .takeIf { it.isNotEmpty() && !it.equals("CONFIGURE_IN_SECRETS_PANEL", ignoreCase = true) }
            .orEmpty()

    private fun isFirebaseInitialized(): Boolean =
        runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)

    private suspend fun resolveActiveBackendSession(): PrivateApiClient.BackendAiSession? {
        val session = runCatching { backendSessionProvider?.invoke() }.getOrNull() ?: return null
        if (session.baseUrl.isBlank() || session.authToken.isBlank()) return null
        return session
    }

    private fun isProxyRateLimitError(err: Throwable): Boolean {
        val apiErr = err as? PrivateApiException ?: return false
        return apiErr.statusCode == 429 || apiErr.errorCode.equals("RATE_LIMITED", ignoreCase = true)
    }

    private fun encodeBitmapJpegBase64(bitmap: Bitmap?): String? {
        bitmap ?: return null
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun fullErrorChainMessage(err: Throwable): String {
        return generateSequence(err) { it.cause }
            .take(6)
            .mapNotNull { it.message?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
            .joinToString(" | ")
    }

    private fun isTransientAiFailure(e: Exception, allow400Failover: Boolean = false): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        val message = fullErrorChainMessage(e).lowercase()
        if ("app check" in message || AUTH_ABORT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
            return false
        }
        if (!allow400Failover && NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
            return false
        }
        if (allow400Failover && (
                "400" in message ||
                    "invalid argument" in message ||
                    "unsupported" in message ||
                    "response_modalities" in message ||
                    "tidak menghasilkan foto" in message
            )
        ) {
            return true
        }
        if (e is ServerException) {
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
            TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryTimeoutMs: Long,
        fallbackTimeoutMs: Long,
        extraModels: List<GenerativeModel> = emptyList(),
        allow400Failover: Boolean = false,
        block: suspend (GenerativeModel) -> T
    ): T {
        val candidates = buildList {
            add(primary to primaryTimeoutMs)
            add(fallback to fallbackTimeoutMs)
            extraModels.forEach { add(it to fallbackTimeoutMs) }
        }
        var lastErr: Exception? = null
        for ((index, pair) in candidates.withIndex()) {
            val (model, timeoutMs) = pair
            val hasNext = index < candidates.lastIndex
            try {
                return withTimeout(timeoutMs) { block(model) }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                lastErr = e
                if (!hasNext) throw e
                Log.w(TAG, "AI model #${index + 1} timed out after ${timeoutMs}ms; failing over", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastErr = e
                if (!hasNext || !isTransientAiFailure(e, allow400Failover = allow400Failover)) {
                    Log.e(TAG, "AI model #${index + 1} failed (hasNext=$hasNext)", e)
                    throw e
                }
                Log.w(TAG, "AI model #${index + 1} hit recoverable error; failing over", e)
            }
        }
        throw lastErr ?: IllegalStateException("Gagal menghubungi model AI.")
    }

    fun formatAiError(err: Throwable, isImageStep: Boolean = false): String {
        Log.e(TAG, "AI product error (isImageStep=$isImageStep)", err)
        val raw = fullErrorChainMessage(err)
        val lower = raw.lowercase()
        val detail = raw.take(160).takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        val isGenuineNetworkDrop = err is java.net.UnknownHostException ||
            err is java.net.ConnectException ||
            err is java.net.NoRouteToHostException ||
            err is javax.net.ssl.SSLException ||
            "unable to resolve host" in lower ||
            "failed to connect" in lower ||
            "network is unreachable" in lower ||
            "connection reset" in lower ||
            "broken pipe" in lower ||
            "no address associated with hostname" in lower
        return when {
            err is TimeoutCancellationException ||
                err is RequestTimeoutException ||
                err is java.net.SocketTimeoutException ||
                "timeout" in lower ||
                "timed out" in lower ||
                "deadline exceeded" in lower -> {
                if (isImageStep) {
                    "Waktu pembuatan foto AI habis. Coba tekan Buat Foto / Buat Ulang lagi."
                } else {
                    "Waktu pembuatan detail produk AI habis. Silakan coba lagi."
                }
            }
            "app check" in lower || "403" in lower || "attestation" in lower || "forbidden" in lower || "permission_denied" in lower -> {
                if (directApiKey.isEmpty()) {
                    "Akses layanan AI / App Check ditolak (403). Isi gemini_api_key di server api/config.php atau GEMINI_API_KEY di panel Secrets."
                } else {
                    "Akses API Key Gemini ditolak (403). Pastikan API Key aktif untuk Gemini / Vertex AI dan tidak dibatasi IP/aplikasi$detail"
                }
            }
            "api key not valid" in lower || "api_key_invalid" in lower || "401" in lower || "unauthenticated" in lower -> {
                "GEMINI_API_KEY tidak valid atau sesi telah berakhir$detail"
            }
            "terlalu banyak" in lower || "rate_limited" in lower -> {
                raw.ifBlank { "Terlalu banyak permintaan AI dalam waktu singkat. Tunggu beberapa saat lalu coba lagi." }
            }
            err is QuotaExceededException || "quota" in lower || "billing" in lower || "blaze" in lower || "resource_exhausted" in lower || "429" in lower -> {
                if (isImageStep) {
                    if (directApiKey.isEmpty()) {
                        "Kuota / akses model foto AI terbatas (Firebase gambar perlu paket Blaze). Isi gemini_api_key di server atau GEMINI_API_KEY di Secrets."
                    } else {
                        "Kuota Gemini / Vertex AI penuh atau memerlukan aktivasi billing$detail"
                    }
                } else {
                    "Kuota AI sementara penuh (429/Quota)$detail"
                }
            }
            "ai_proxy_not_configured" in lower || "belum dikonfigurasi" in lower || PrivateApiClient.isMissingOptionalResourceError(err) -> {
                "Layanan AI belum dikonfigurasi. Isi GEMINI_API_KEY di panel Secrets AI Studio atau gemini_api_key di api/config.php server$detail"
            }
            isGenuineNetworkDrop -> {
                "Koneksi internet tidak stabil atau terputus saat menghubungi layanan AI$detail"
            }
            "not found" in lower || "404" in lower -> {
                "Model atau endpoint foto AI tidak tersedia$detail"
            }
            raw.isNotBlank() -> raw
            else -> if (isImageStep) "Gagal membuat foto produk AI." else "Gagal membuat detail produk AI."
        }
    }

    suspend fun generateProductMetadata(
        userPrompt: String,
        referenceUri: Uri? = null
    ): AiGeneratedProductDraft = withContext(Dispatchers.IO) {
        val refBitmap = referenceUri?.let { decodeScaledBitmap(it, 1024) }
        val instruction = buildString {
            appendLine("Kamu adalah asisten katalog POS UMKM Indonesia.")
            appendLine("Buatkan detail produk lengkap berdasarkan deskripsi pengguna: \"$userPrompt\".")
            if (refBitmap != null) {
                appendLine("Perhatikan juga gambar referensi yang dilampirkan untuk menentukan nama, kategori, dan prompt foto produk yang akurat.")
            }
            appendLine("Pastikan harga_beli dan harga_jual realistis untuk pasar Indonesia dan harga_jual > harga_beli.")
            appendLine("Kembalikan HANYA 1 objek JSON dengan field: nama_produk, kategori, harga_beli (integer), harga_jual (integer), stok_awal (integer), satuan, kode_barcode (13 digit dimulai 899), deskripsi_singkat, image_prompt (English).")
        }

        val backendSession = resolveActiveBackendSession()
        val apiKey = directApiKey
        val hasFirebase = isFirebaseInitialized()
        var proxyText: String? = null
        var proxyErr: Exception? = null
        if (backendSession != null) {
            try {
                proxyText = PrivateApiClient.generateAiJsonViaProxy(
                    session = backendSession,
                    instruction = instruction,
                    referenceImageBase64 = encodeBitmapJpegBase64(refBitmap),
                    maxOutputTokens = 4096,
                    temperature = 0.4,
                    responseMimeType = "application/json"
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isProxyRateLimitError(e)) throw e
                proxyErr = e
                Log.w(TAG, "Backend AI proxy metadata failed, trying client fallback", e)
            }
        }

        val rawText = when {
            !proxyText.isNullOrBlank() -> proxyText
            hasFirebase -> {
                try {
                    runWithFallback(
                        primary = primaryTextModel,
                        fallback = fallbackTextModel,
                        primaryTimeoutMs = PRIMARY_TIMEOUT_MS,
                        fallbackTimeoutMs = FALLBACK_TIMEOUT_MS
                    ) { model ->
                        val sb = StringBuilder()
                        val flow = if (refBitmap != null) {
                            model.generateContentStream(
                                content {
                                    image(refBitmap)
                                    text(instruction)
                                }
                            )
                        } else {
                            model.generateContentStream(instruction)
                        }
                        flow.collect { chunk ->
                            sb.append(chunk.text.orEmpty())
                        }
                        sb.toString()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (firebaseErr: Exception) {
                    if (apiKey.isNotEmpty()) {
                        Log.w(TAG, "Firebase metadata generation failed, falling back to Direct Gemini REST", firebaseErr)
                        generateJsonViaDirectGeminiRest(instruction, apiKey, refBitmap, maxTokens = 4096)
                    } else {
                        throw firebaseErr
                    }
                }
            }
            apiKey.isNotEmpty() -> {
                generateJsonViaDirectGeminiRest(instruction, apiKey, refBitmap, maxTokens = 4096)
            }
            proxyErr != null -> throw proxyErr
            else -> throw IllegalStateException(
                "GEMINI_API_KEY belum dikonfigurasi di server (api/config.php) maupun di panel Secrets AI Studio."
            )
        }

        val jsonText = extractJsonObject(rawText)
        if (jsonText.isBlank()) {
            throw IllegalStateException("Model AI mengembalikan respons kosong.")
        }
        parseSingleProductJsonObj(JSONObject(jsonText), userPrompt, 0)
    }

    suspend fun generateMultipleProductsMetadata(
        userPrompt: String,
        desiredCount: Int = 0, // 0 = otomatis dari deskripsi (3-5 produk)
        referenceUri: Uri? = null
    ): List<AiGeneratedProductDraft> = withContext(Dispatchers.IO) {
        val refBitmap = referenceUri?.let { decodeScaledBitmap(it, 1024) }
        val countInstruction = if (desiredCount > 0) {
            "Buatkan TEPAT $desiredCount produk berbeda dalam array JSON 'products'."
        } else {
            "Deteksi semua produk yang disebutkan pengguna. Jika hanya 1 jenis umum atau daftar paket/menu, buatkan 1 sampai 5 varian produk terpisah yang relevan dalam array JSON 'products'."
        }
        val instruction = buildString {
            appendLine("Kamu adalah asisten katalog POS UMKM Indonesia.")
            appendLine(countInstruction)
            appendLine("Permintaan pengguna: \"$userPrompt\".")
            if (refBitmap != null) {
                appendLine("Gunakan gambar referensi terlampir untuk mengenali produk/menu yang terlihat.")
            }
            appendLine("Untuk setiap item di array 'products':")
            appendLine("- Pastikan nama_produk unik dan spesifik dalam Bahasa Indonesia.")
            appendLine("- Pastikan harga_beli dan harga_jual realistis (harga_jual > harga_beli).")
            appendLine("- Berikan kode_barcode numerik 13 digit unik dimulai dengan 899.")
            appendLine("- Berikan satuan (pcs/cup/btl/box/kg/pack), stok_awal (minimal 10), deskripsi_singkat.")
            appendLine("- Berikan image_prompt bahasa Inggris khusus untuk foto produk studio masing-masing item.")
            appendLine("Kembalikan HANYA JSON format: {\"products\": [...]}.")
        }

        val backendSession = resolveActiveBackendSession()
        val apiKey = directApiKey
        val hasFirebase = isFirebaseInitialized()
        var proxyText: String? = null
        var proxyErr: Exception? = null
        if (backendSession != null) {
            try {
                proxyText = PrivateApiClient.generateAiJsonViaProxy(
                    session = backendSession,
                    instruction = instruction,
                    referenceImageBase64 = encodeBitmapJpegBase64(refBitmap),
                    maxOutputTokens = 8192,
                    temperature = 0.4,
                    responseMimeType = "application/json"
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isProxyRateLimitError(e)) throw e
                proxyErr = e
                Log.w(TAG, "Backend AI proxy multi-product failed, trying client fallback", e)
            }
        }

        val rawText = when {
            !proxyText.isNullOrBlank() -> proxyText
            hasFirebase -> {
                try {
                    runWithFallback(
                        primary = primaryMultiTextModel,
                        fallback = fallbackMultiTextModel,
                        primaryTimeoutMs = PRIMARY_TIMEOUT_MS,
                        fallbackTimeoutMs = FALLBACK_TIMEOUT_MS
                    ) { model ->
                        val sb = StringBuilder()
                        val flow = if (refBitmap != null) {
                            model.generateContentStream(
                                content {
                                    image(refBitmap)
                                    text(instruction)
                                }
                            )
                        } else {
                            model.generateContentStream(instruction)
                        }
                        flow.collect { chunk ->
                            sb.append(chunk.text.orEmpty())
                        }
                        sb.toString()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (firebaseErr: Exception) {
                    if (apiKey.isNotEmpty()) {
                        Log.w(TAG, "Firebase multi-product generation failed, falling back to Direct Gemini REST", firebaseErr)
                        generateJsonViaDirectGeminiRest(instruction, apiKey, refBitmap, maxTokens = 8192)
                    } else {
                        throw firebaseErr
                    }
                }
            }
            apiKey.isNotEmpty() -> {
                generateJsonViaDirectGeminiRest(instruction, apiKey, refBitmap, maxTokens = 8192)
            }
            proxyErr != null -> throw proxyErr
            else -> throw IllegalStateException(
                "GEMINI_API_KEY belum dikonfigurasi di server (api/config.php) maupun di panel Secrets AI Studio."
            )
        }

        val drafts = parseMultipleProductsJson(rawText, userPrompt)
        if (desiredCount > 0 && drafts.size > desiredCount) {
            drafts.take(desiredCount)
        } else {
            drafts
        }
    }

    suspend fun generateManualCatalogPhoto(
        productName: String,
        category: String = "",
        isCustomPrompt: Boolean = false
    ): Pair<Bitmap, File> = withContext(Dispatchers.IO) {
        val cleanName = productName.trim()
        require(cleanName.isNotEmpty()) { "Nama Produk tidak boleh kosong." }

        val backendSession = resolveActiveBackendSession()
        val apiKey = directApiKey
        val hasFirebase = isFirebaseInitialized()
        if (backendSession == null && apiKey.isEmpty() && !hasFirebase) {
            throw IllegalStateException(
                "GEMINI_API_KEY belum dikonfigurasi. Isi gemini_api_key di server atau GEMINI_API_KEY di panel Secrets agar Buat Foto AI dapat digunakan."
            )
        }

        val englishVisualDesc = if (isCustomPrompt) {
            cleanName
        } else {
            translateProductNameToEnglishVisualPrompt(
                productName = cleanName,
                category = category,
                forceDirectRestOnly = apiKey.isNotEmpty(),
                backendSession = backendSession
            )
        }
        val catalogPrompt = "$englishVisualDesc, commercial product photography, isolated on clean solid white background, bright studio lighting, centered, sharp focus, no text, no watermark"

        val bitmap = generateImageWithResilientFallback(
            promptToUse = catalogPrompt,
            apiKey = apiKey,
            refBitmap = null,
            hasFirebase = hasFirebase,
            backendSession = backendSession
        )
        val savedFile = saveBitmapSquare300Jpeg(bitmap, "ai_prd")
        bitmap to savedFile
    }

    suspend fun generateProductImage(
        imagePrompt: String,
        referenceUri: Uri? = null
    ): Pair<Bitmap, File> = withContext(Dispatchers.IO) {
        val refBitmap = referenceUri?.let { decodeScaledBitmap(it, 1024) }
        val cleanPrompt = imagePrompt.trim().ifBlank { "Indonesian retail store product" }
        val promptToUse = if (refBitmap != null) {
            "Create a clean, commercial e-commerce studio product photograph based on the attached reference image and description: $cleanPrompt. Isolated on clean solid white background, bright studio lighting, centered, sharp focus, no text, no watermark."
        } else {
            "$cleanPrompt, commercial product photography, isolated on clean solid white background, bright studio lighting, centered, sharp focus, no text, no watermark"
        }

        val backendSession = resolveActiveBackendSession()
        val apiKey = directApiKey
        val hasFirebase = isFirebaseInitialized()
        if (backendSession == null && apiKey.isEmpty() && !hasFirebase) {
            throw IllegalStateException(
                "GEMINI_API_KEY belum dikonfigurasi di server maupun di panel Secrets AI Studio dan FirebaseApp belum aktif."
            )
        }

        val bitmap = generateImageWithResilientFallback(
            promptToUse = promptToUse,
            apiKey = apiKey,
            refBitmap = refBitmap,
            hasFirebase = hasFirebase,
            backendSession = backendSession
        )

        val savedFile = saveBitmapToLocalImages(bitmap, "ai_prd")
        bitmap to savedFile
    }

    private data class DirectGeminiEndpoint(
        val name: String,
        val baseUrl: String,
        val useRoleUser: Boolean
    )

    private fun buildDirectEndpoints(apiKey: String): List<DirectGeminiEndpoint> {
        val vertexV1 = DirectGeminiEndpoint(
            name = "VertexExpress-v1",
            baseUrl = "https://aiplatform.googleapis.com/v1/publishers/google/models",
            useRoleUser = true
        )
        val vertexV1Beta1 = DirectGeminiEndpoint(
            name = "VertexExpress-v1beta1",
            baseUrl = "https://aiplatform.googleapis.com/v1beta1/publishers/google/models",
            useRoleUser = true
        )
        val geminiDevV1Beta = DirectGeminiEndpoint(
            name = "GeminiDev-v1beta",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/models",
            useRoleUser = false
        )
        return if (apiKey.startsWith("AQ.", ignoreCase = true)) {
            listOf(vertexV1, vertexV1Beta1, geminiDevV1Beta)
        } else {
            listOf(geminiDevV1Beta, vertexV1)
        }
    }

    private fun isEndpointAuthRejection(statusCode: Int, message: String): Boolean {
        val lower = message.lowercase()
        return statusCode == 401 ||
            statusCode == 403 ||
            "api key not valid" in lower ||
            "api_key_invalid" in lower ||
            "unauthenticated" in lower ||
            "permission_denied" in lower
    }

    private suspend fun generateImageWithResilientFallback(
        promptToUse: String,
        apiKey: String,
        refBitmap: Bitmap?,
        hasFirebase: Boolean,
        backendSession: PrivateApiClient.BackendAiSession? = null
    ): Bitmap {
        var proxyErr: Exception? = null
        if (backendSession != null) {
            try {
                val imgBytes = PrivateApiClient.generateAiImageViaProxy(
                    session = backendSession,
                    prompt = promptToUse,
                    referenceImageBase64 = encodeBitmapJpegBase64(refBitmap)
                )
                val decoded = BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size)
                if (decoded != null) return decoded
                throw IllegalStateException("Gagal mendekode gambar dari proxy AI server.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isProxyRateLimitError(e)) throw e
                val apiErr = e as? PrivateApiException
                val isUnconfiguredProxy = PrivateApiClient.isMissingOptionalResourceError(e) ||
                    apiErr?.errorCode.equals("AI_PROXY_NOT_CONFIGURED", ignoreCase = true)
                if (!isUnconfiguredProxy) {
                    proxyErr = e
                }
                Log.w(TAG, "Backend AI image proxy failed (unconfigured=$isUnconfiguredProxy), trying client fallback", e)
            }
        }

        if (apiKey.isNotEmpty()) {
            return try {
                generateImageViaDirectGeminiApi(promptToUse, apiKey, refBitmap)
            } catch (e: CancellationException) {
                throw e
            } catch (directErr: Exception) {
                if (hasFirebase) {
                    Log.w(TAG, "Direct Gemini/Vertex image generation failed, trying Firebase AI fallback", directErr)
                    try {
                        generateBitmapViaFirebaseAi(promptToUse, refBitmap)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (fbErr: Exception) {
                        val combined = listOfNotNull(
                            directErr.message?.takeIf { it.isNotBlank() },
                            fbErr.message?.takeIf { it.isNotBlank() }?.let { "Firebase: $it" }
                        ).distinct().joinToString(" | ")
                        throw IllegalStateException(
                            combined.ifBlank { "Gagal membuat foto produk AI." },
                            directErr
                        )
                    }
                } else {
                    throw directErr
                }
            }
        }
        if (hasFirebase) {
            return try {
                generateBitmapViaFirebaseAi(promptToUse, refBitmap)
            } catch (e: CancellationException) {
                throw e
            } catch (fbErr: Exception) {
                throw fbErr
            }
        }
        throw proxyErr ?: IllegalStateException("Tidak ada penyedia pembuatan foto AI yang tersedia.")
    }

    private fun generateJsonViaDirectGeminiRest(
        instruction: String,
        apiKey: String,
        referenceBitmap: Bitmap?,
        maxTokens: Int
    ): String {
        val models = listOf("gemini-2.5-flash", "gemini-2.5-flash-lite")
        var lastError: Exception? = null
        val jsonMediaType = "application/json; charset=utf-8".toMediaType()
        val endpoints = buildDirectEndpoints(apiKey)

        for (endpoint in endpoints) {
            var endpointAuthRejected = false
            for (modelId in models) {
                try {
                    val url = "${endpoint.baseUrl}/$modelId:generateContent"
                    val partsArr = JSONArray()
                    if (referenceBitmap != null) {
                        val refBaos = ByteArrayOutputStream()
                        referenceBitmap.compress(Bitmap.CompressFormat.JPEG, 85, refBaos)
                        val refB64 = Base64.encodeToString(refBaos.toByteArray(), Base64.NO_WRAP)
                        partsArr.put(
                            JSONObject().put(
                                "inlineData",
                                JSONObject().apply {
                                    put("mimeType", "image/jpeg")
                                    put("data", refB64)
                                }
                            )
                        )
                    }
                    partsArr.put(JSONObject().put("text", instruction))

                    val contentObj = JSONObject().apply {
                        if (endpoint.useRoleUser) put("role", "user")
                        put("parts", partsArr)
                    }
                    val payload = JSONObject().apply {
                        put("contents", JSONArray().put(contentObj))
                        put("generationConfig", JSONObject().apply {
                            put("responseMimeType", "application/json")
                            put("temperature", 0.4)
                            put("maxOutputTokens", maxTokens)
                        })
                    }.toString()

                    val request = Request.Builder()
                        .url(url)
                        .addHeader("x-goog-api-key", apiKey)
                        .post(payload.toRequestBody(jsonMediaType))
                        .build()

                    httpClient.newCall(request).execute().use { response ->
                        val bodyStr = response.body?.string().orEmpty()
                        if (!response.isSuccessful) {
                            val msg = extractGoogleApiErrorMessage(response.code, bodyStr)
                            endpointAuthRejected = isEndpointAuthRejection(response.code, msg)
                            throw IllegalStateException("HTTP ${response.code}: $msg")
                        }
                        val root = JSONObject(bodyStr)
                        val text = root.optJSONArray("candidates")
                            ?.optJSONObject(0)
                            ?.optJSONObject("content")
                            ?.optJSONArray("parts")
                            ?.optJSONObject(0)
                            ?.optString("text")
                            .orEmpty()
                            .trim()
                        if (text.isNotBlank()) return text
                    }
                } catch (e: Exception) {
                    lastError = e
                    Log.w(TAG, "Direct JSON generation (${endpoint.name}/$modelId) failed, trying next", e)
                    if (endpointAuthRejected) break
                }
            }
        }
        throw lastError ?: IllegalStateException("Gagal membuat detail produk AI dengan Gemini REST.")
    }

    private suspend fun translateProductNameToEnglishVisualPrompt(
        productName: String,
        category: String,
        forceDirectRestOnly: Boolean = false,
        backendSession: PrivateApiClient.BackendAiSession? = null
    ): String {
        val instruction = buildString {
            append("Translate this Indonesian POS product name into a concise English visual description ")
            append("(maximum 20 words) for a studio product catalog photo. ")
            append("Return ONLY the plain English visual description with no quotes or extra explanation.\n")
            append("Product name: ").append(productName)
            if (category.isNotBlank()) {
                append("\nCategory: ").append(category.trim())
            }
        }
        val apiKey = directApiKey
        val translated = runCatching {
            val fromProxy = if (backendSession != null) {
                runCatching {
                    PrivateApiClient.generateAiJsonViaProxy(
                        session = backendSession,
                        instruction = instruction,
                        maxOutputTokens = 80,
                        temperature = 0.3,
                        responseMimeType = "text/plain"
                    )
                }.getOrNull().orEmpty()
            } else ""
            when {
                fromProxy.isNotBlank() -> fromProxy
                apiKey.isNotEmpty() -> translateViaDirectGeminiRest(instruction, apiKey)
                !forceDirectRestOnly && isFirebaseInitialized() -> {
                    runWithFallback(
                        primary = simpleTextPrimaryModel,
                        fallback = simpleTextFallbackModel,
                        primaryTimeoutMs = 15_000L,
                        fallbackTimeoutMs = 15_000L
                    ) { model ->
                        model.generateContent(instruction).text.orEmpty()
                    }
                }
                else -> ""
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            Log.w(TAG, "Stage 1 translation failed, falling back to product name", err)
        }.getOrNull().orEmpty()

        val cleaned = translated
            .replace("\"", "")
            .replace("'", "")
            .replace("\n", " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .take(20)
            .joinToString(" ")
        return cleaned.ifBlank { productName }
    }

    private fun translateViaDirectGeminiRest(instruction: String, apiKey: String): String {
        val models = listOf("gemini-2.5-flash-lite")
        var lastError: Exception? = null
        val jsonMediaType = "application/json; charset=utf-8".toMediaType()
        val endpoints = buildDirectEndpoints(apiKey)

        for (endpoint in endpoints) {
            var endpointAuthRejected = false
            for (modelId in models) {
                try {
                    val url = "${endpoint.baseUrl}/$modelId:generateContent"
                    val contentObj = JSONObject().apply {
                        if (endpoint.useRoleUser) put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", instruction)))
                    }
                    val payload = JSONObject().apply {
                        put("contents", JSONArray().put(contentObj))
                        put("generationConfig", JSONObject().apply {
                            put("temperature", 0.3)
                            put("maxOutputTokens", 80)
                        })
                    }.toString()

                    val request = Request.Builder()
                        .url(url)
                        .addHeader("x-goog-api-key", apiKey)
                        .post(payload.toRequestBody(jsonMediaType))
                        .build()

                    httpClient.newCall(request).execute().use { response ->
                        val bodyStr = response.body?.string().orEmpty()
                        if (!response.isSuccessful) {
                            val msg = extractGoogleApiErrorMessage(response.code, bodyStr)
                            endpointAuthRejected = isEndpointAuthRejection(response.code, msg)
                            throw IllegalStateException("HTTP ${response.code}: $msg")
                        }
                        val root = JSONObject(bodyStr)
                        val text = root.optJSONArray("candidates")
                            ?.optJSONObject(0)
                            ?.optJSONObject("content")
                            ?.optJSONArray("parts")
                            ?.optJSONObject(0)
                            ?.optString("text")
                            .orEmpty()
                            .trim()
                        if (text.isNotBlank()) return text
                    }
                } catch (e: Exception) {
                    lastError = e
                    if (endpointAuthRejected) break
                }
            }
        }
        throw lastError ?: IllegalStateException("Gagal menerjemahkan nama produk dengan Gemini.")
    }

    private fun generateImageViaDirectGeminiApi(
        prompt: String,
        apiKey: String,
        referenceBitmap: Bitmap?
    ): Bitmap {
        val jsonMediaType = "application/json; charset=utf-8".toMediaType()
        var lastError: Exception? = null

        val refB64 = referenceBitmap?.let { bmp ->
            val refBaos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, refBaos)
            Base64.encodeToString(refBaos.toByteArray(), Base64.NO_WRAP)
        }

        // Prioritize Gemini native image generation models across both Vertex AI Express (AQ. keys)
        // and Gemini Developer API (AIza keys) using the x-goog-api-key header.
        val geminiImageAttempts = listOf(
            "gemini-2.5-flash-image" to listOf("TEXT", "IMAGE"),
            "gemini-2.5-flash-image" to listOf("IMAGE"),
            "gemini-3.1-flash-image-preview" to listOf("TEXT", "IMAGE")
        )

        val endpoints = buildDirectEndpoints(apiKey)
        for (endpoint in endpoints) {
            var endpointAuthRejected = false
            for ((modelId, modalities) in geminiImageAttempts) {
                try {
                    val url = "${endpoint.baseUrl}/$modelId:generateContent"
                    val partsArr = JSONArray()
                    if (refB64 != null) {
                        partsArr.put(
                            JSONObject().put(
                                "inlineData",
                                JSONObject().apply {
                                    put("mimeType", "image/jpeg")
                                    put("data", refB64)
                                }
                            )
                        )
                    }
                    partsArr.put(JSONObject().put("text", prompt))

                    val contentObj = JSONObject().apply {
                        if (endpoint.useRoleUser) put("role", "user")
                        put("parts", partsArr)
                    }
                    val modalitiesJson = JSONArray().apply { modalities.forEach { put(it) } }
                    val payload = JSONObject().apply {
                        put("contents", JSONArray().put(contentObj))
                        put("generationConfig", JSONObject().apply {
                            put("responseModalities", modalitiesJson)
                        })
                    }.toString()

                    val request = Request.Builder()
                        .url(url)
                        .addHeader("x-goog-api-key", apiKey)
                        .post(payload.toRequestBody(jsonMediaType))
                        .build()

                    httpClient.newCall(request).execute().use { response ->
                        val bodyStr = response.body?.string().orEmpty()
                        if (!response.isSuccessful) {
                            val msg = extractGoogleApiErrorMessage(response.code, bodyStr)
                            endpointAuthRejected = isEndpointAuthRejection(response.code, msg)
                            throw IllegalStateException("HTTP ${response.code}: $msg")
                        }
                        val root = JSONObject(bodyStr)
                        val resParts = root.optJSONArray("candidates")
                            ?.optJSONObject(0)
                            ?.optJSONObject("content")
                            ?.optJSONArray("parts")
                        if (resParts != null) {
                            for (i in 0 until resParts.length()) {
                                val partObj = resParts.optJSONObject(i) ?: continue
                                val inlineObj = partObj.optJSONObject("inlineData")
                                    ?: partObj.optJSONObject("inline_data")
                                    ?: continue
                                val b64 = inlineObj.optString("data").orEmpty()
                                if (b64.isNotBlank()) {
                                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                    if (bmp != null) return bmp
                                }
                            }
                        }
                        throw IllegalStateException("Model $modelId tidak mengembalikan data foto.")
                    }
                } catch (e: Exception) {
                    lastError = e
                    Log.w(TAG, "Direct Gemini image (${endpoint.name}/$modelId, modalities=$modalities) failed", e)
                    if (endpointAuthRejected) break
                }
            }

            // Fallback to Imagen predict endpoint on endpoints that didn't reject auth
            if (referenceBitmap == null && !endpointAuthRejected) {
                val imagenModels = listOf("imagen-3.0-generate-002")
                for (modelId in imagenModels) {
                    try {
                        val url = "${endpoint.baseUrl}/$modelId:predict"
                        val payload = JSONObject().apply {
                            put("instances", JSONArray().put(JSONObject().put("prompt", prompt)))
                            put("parameters", JSONObject().apply {
                                put("sampleCount", 1)
                                put("aspectRatio", "1:1")
                            })
                        }.toString()

                        val request = Request.Builder()
                            .url(url)
                            .addHeader("x-goog-api-key", apiKey)
                            .post(payload.toRequestBody(jsonMediaType))
                            .build()

                        httpClient.newCall(request).execute().use { response ->
                            val bodyStr = response.body?.string().orEmpty()
                            if (!response.isSuccessful) {
                                val msg = extractGoogleApiErrorMessage(response.code, bodyStr)
                                endpointAuthRejected = isEndpointAuthRejection(response.code, msg)
                                throw IllegalStateException("HTTP ${response.code}: $msg")
                            }
                            val root = JSONObject(bodyStr)
                            val b64 = root.optJSONArray("predictions")
                                ?.optJSONObject(0)
                                ?.optString("bytesBase64Encoded")
                                .orEmpty()
                            if (b64.isBlank()) {
                                throw IllegalStateException("Imagen tidak mengembalikan bytesBase64Encoded.")
                            }
                            val decodedBytes = Base64.decode(b64, Base64.DEFAULT)
                            val bmp = BitmapFactory.decodeByteArray(decodedBytes, 0, decodedBytes.size)
                                ?: throw IllegalStateException("Gagal mendekode gambar dari Imagen.")
                            return bmp
                        }
                    } catch (e: Exception) {
                        if (lastError == null) lastError = e
                        Log.w(TAG, "Direct Imagen (${endpoint.name}/$modelId) failed", e)
                        if (endpointAuthRejected) break
                    }
                }
            }
        }

        throw lastError ?: IllegalStateException("Gagal membuat foto produk dengan Gemini / Vertex AI API.")
    }

    private fun extractGoogleApiErrorMessage(statusCode: Int, rawBody: String): String {
        val parsed = runCatching {
            JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
        }.getOrNull().orEmpty()
        return parsed.ifBlank { "Error $statusCode" }
    }

    private suspend fun generateBitmapViaFirebaseAi(
        promptToUse: String,
        refBitmap: Bitmap?
    ): Bitmap {
        if (!isFirebaseInitialized()) {
            throw IllegalStateException(
                "FirebaseApp belum diinisialisasi. Tambahkan GEMINI_API_KEY di panel Secrets AI Studio untuk membuat foto produk AI."
            )
        }
        return runWithFallback(
            primary = primaryImageModel,
            fallback = primaryImageTextModel,
            primaryTimeoutMs = PRIMARY_IMAGE_TIMEOUT_MS,
            fallbackTimeoutMs = FALLBACK_IMAGE_TIMEOUT_MS,
            extraModels = listOf(fallbackImageModel, tertiaryImageModel),
            allow400Failover = true
        ) { model ->
            val response = if (refBitmap != null) {
                model.generateContent(
                    content {
                        image(refBitmap)
                        text(promptToUse)
                    }
                )
            } else {
                model.generateContent(promptToUse)
            }
            val parts = response.candidates
                .asSequence()
                .flatMap { it.content.parts.asSequence() }
                .toList()
            val generated = parts.filterIsInstance<ImagePart>().firstOrNull()?.image
                ?: parts.filterIsInstance<InlineDataPart>()
                    .firstOrNull { it.mimeType.startsWith("image/", ignoreCase = true) }
                    ?.let { BitmapFactory.decodeByteArray(it.inlineData, 0, it.inlineData.size) }
            if (generated != null) {
                generated
            } else {
                val candidate = response.candidates.firstOrNull()
                val extraText = candidate?.content?.parts?.filterIsInstance<TextPart>()
                    ?.joinToString(" ") { it.text }
                    ?.take(140)
                    .orEmpty()
                val reason = candidate?.finishReason?.toString().orEmpty()
                val detail = listOfNotNull(
                    reason.takeIf { it.isNotBlank() }?.let { "status: $it" },
                    extraText.takeIf { it.isNotBlank() }
                ).joinToString(" - ")
                throw IllegalStateException(
                    if (detail.isNotBlank()) "Model gambar AI tidak menghasilkan foto ($detail)."
                    else "Model gambar AI tidak menghasilkan foto produk."
                )
            }
        }
    }

    fun saveBitmapSquare300Jpeg(bitmap: Bitmap, prefix: String = "ai_prd"): File {
        val dir = File(context.filesDir, "local_images").apply { mkdirs() }
        val file = File(dir, "${prefix}_${System.currentTimeMillis()}.jpg")
        val side = minOf(bitmap.width, bitmap.height).coerceAtLeast(1)
        val xOffset = ((bitmap.width - side) / 2).coerceAtLeast(0)
        val yOffset = ((bitmap.height - side) / 2).coerceAtLeast(0)
        val cropped = if (bitmap.width == bitmap.height) {
            bitmap
        } else {
            Bitmap.createBitmap(bitmap, xOffset, yOffset, side, side)
        }
        val target = if (cropped.width == 300 && cropped.height == 300) {
            cropped
        } else {
            Bitmap.createScaledBitmap(cropped, 300, 300, true)
        }
        val baos = ByteArrayOutputStream()
        target.compress(Bitmap.CompressFormat.JPEG, 80, baos)
        file.writeBytes(baos.toByteArray())
        return file
    }

    fun saveBitmapToLocalImages(bitmap: Bitmap, prefix: String = "ai_prd"): File {
        val dir = File(context.filesDir, "local_images").apply { mkdirs() }
        val file = File(dir, "${prefix}_${System.currentTimeMillis()}.jpg")
        val maxSide = 800
        val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
        val target = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else bitmap
        val baos = ByteArrayOutputStream()
        target.compress(Bitmap.CompressFormat.JPEG, 86, baos)
        file.writeBytes(baos.toByteArray())
        return file
    }

    private fun decodeScaledBitmap(uri: Uri, maxSide: Int): Bitmap? {
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val scale = minOf(1f, maxSide.toFloat() / maxOf(decoded.width, decoded.height))
            if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else decoded
        }.getOrNull()
    }
}
