package moe.antimony.hoshi.features.reader

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal enum class InAppTranslationErrorKind {
    EmptyInput,
    Offline,
    Timeout,
    ServiceUnavailable,
    InvalidResponse,
}

internal sealed interface InAppTranslationResult {
    data class Success(
        val translatedText: String,
        val detectedSourceLanguage: String? = null,
    ) : InAppTranslationResult

    data class Error(
        val kind: InAppTranslationErrorKind,
    ) : InAppTranslationResult
}

/**
 * Lightweight, zero-key in-app translator backed by Google Translate's direct `gtx` endpoint.
 * Never exposes raw HTTP stack traces or exceptions to the UI.
 */
internal class InAppTranslationClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val endpointUrl: String = DEFAULT_ENDPOINT_URL,
) {
    suspend fun translate(
        text: String,
        targetLanguage: String = DEFAULT_TARGET_LANGUAGE,
        sourceLanguage: String = DEFAULT_SOURCE_LANGUAGE,
    ): InAppTranslationResult {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) {
            return InAppTranslationResult.Error(InAppTranslationErrorKind.EmptyInput)
        }
        val tl = targetLanguage.trim().ifEmpty { DEFAULT_TARGET_LANGUAGE }
        val sl = sourceLanguage.trim().ifEmpty { DEFAULT_SOURCE_LANGUAGE }
        val url = endpointUrl.toHttpUrl()
            .newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", sl)
            .addQueryParameter("tl", tl)
            .addQueryParameter("dt", "t")
            .addQueryParameter("q", cleaned)
            .build()

        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", REQUEST_USER_AGENT)
            .header("Accept", "application/json")
            .build()

        return withContext(Dispatchers.IO) {
            try {
                executeCancellable(httpClient.newCall(request))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SocketTimeoutException) {
                InAppTranslationResult.Error(InAppTranslationErrorKind.Timeout)
            } catch (_: UnknownHostException) {
                InAppTranslationResult.Error(InAppTranslationErrorKind.Offline)
            } catch (_: IOException) {
                InAppTranslationResult.Error(InAppTranslationErrorKind.Offline)
            } catch (_: Exception) {
                InAppTranslationResult.Error(InAppTranslationErrorKind.ServiceUnavailable)
            }
        }
    }

    private suspend fun executeCancellable(call: Call): InAppTranslationResult =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation {
                runCatching { call.cancel() }
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    val kind = when (e) {
                        is SocketTimeoutException -> InAppTranslationErrorKind.Timeout
                        is UnknownHostException -> InAppTranslationErrorKind.Offline
                        else -> InAppTranslationErrorKind.Offline
                    }
                    continuation.resume(InAppTranslationResult.Error(kind))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        if (!continuation.isActive) return
                        if (!res.isSuccessful) {
                            continuation.resume(
                                InAppTranslationResult.Error(InAppTranslationErrorKind.ServiceUnavailable),
                            )
                            return
                        }
                        val body = try {
                            res.body?.string().orEmpty()
                        } catch (_: IOException) {
                            continuation.resume(
                                InAppTranslationResult.Error(InAppTranslationErrorKind.InvalidResponse),
                            )
                            return
                        }
                        continuation.resume(parseGoogleTranslateResponse(body))
                    }
                }
            })
        }

    companion object {
        const val DEFAULT_ENDPOINT_URL = "https://translate.googleapis.com/translate_a/single"
        const val DEFAULT_TARGET_LANGUAGE = "en"
        const val DEFAULT_SOURCE_LANGUAGE = "auto"
        private const val REQUEST_USER_AGENT = "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36"

        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = false
        }

        private fun defaultHttpClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .build()

        internal fun parseGoogleTranslateResponse(body: String): InAppTranslationResult {
            val trimmed = body.trim()
            if (trimmed.isEmpty()) {
                return InAppTranslationResult.Error(InAppTranslationErrorKind.InvalidResponse)
            }
            val root = runCatching { json.parseToJsonElement(trimmed) as? JsonArray }.getOrNull()
                ?: return InAppTranslationResult.Error(InAppTranslationErrorKind.InvalidResponse)

            val segments = root.getOrNull(0) as? JsonArray
                ?: return InAppTranslationResult.Error(InAppTranslationErrorKind.InvalidResponse)

            val builder = StringBuilder()
            for (element in segments) {
                val segment = element as? JsonArray ?: continue
                val piece = (segment.getOrNull(0) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                if (!piece.isNullOrEmpty()) {
                    builder.append(piece)
                }
            }

            val translated = builder.toString().trim()
            if (translated.isEmpty()) {
                return InAppTranslationResult.Error(InAppTranslationErrorKind.InvalidResponse)
            }

            val detectedSource = (root.getOrNull(2) as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.contentOrNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            return InAppTranslationResult.Success(
                translatedText = translated,
                detectedSourceLanguage = detectedSource,
            )
        }
    }
}
