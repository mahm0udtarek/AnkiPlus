// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// Talks to Gemini and to OpenAI style chat completion servers with plain OkHttp and org.json.
// The API key is only ever put in a request header. It is never logged and is removed from error text.
package com.ichi2.anki.aigen

import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A failure that already carries a message fit to show the user. */
class AiException(
    message: String,
    val retryable: Boolean = false,
    val retryAfterSeconds: Int = 0,
) : Exception(message)

data class AiReply(
    val text: String,
    val millis: Long,
)

class AiClient(
    private val config: AiConfig,
) {
    private val http: OkHttpClient by lazy {
        OkHttpClient
            .Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(if (config.provider == AiProvider.LOCAL) 300 else 120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Sends one prompt and returns the model's text. [jpegPages] are attached as images (scanned slides).
     * Retries rate limits (429) and server errors up to [retries] times with a short wait.
     */
    suspend fun complete(
        system: String,
        user: String,
        jpegPages: List<ByteArray> = emptyList(),
        jsonMode: Boolean = true,
        retries: Int = 2,
        maxTokens: Int = 8192,
        onRetry: (waitSeconds: Int) -> Unit = {},
    ): AiReply {
        var attempt = 0
        while (true) {
            try {
                return once(system, user, jpegPages, jsonMode, maxTokens)
            } catch (e: AiException) {
                if (!e.retryable || attempt >= retries) throw e
                val wait = if (e.retryAfterSeconds > 0) e.retryAfterSeconds.coerceAtMost(30) else 3 * (attempt + 1)
                onRetry(wait)
                delay(wait * 1000L)
                attempt++
            }
        }
    }

    private suspend fun once(
        system: String,
        user: String,
        jpegPages: List<ByteArray>,
        jsonMode: Boolean,
        maxTokens: Int,
    ): AiReply {
        val check = AiEndpoint.check(config.provider, config.baseUrl, config.model)
        val ok =
            when (check) {
                is AiEndpoint.Check.Bad -> throw AiException(check.message)
                is AiEndpoint.Check.Ok -> check
            }
        val body =
            withContext(Dispatchers.Default) {
                if (config.provider == AiProvider.GEMINI) {
                    geminiBody(system, user, jpegPages, jsonMode, maxTokens)
                } else {
                    openAiBody(system, user, jpegPages, jsonMode, maxTokens)
                }
            }
        val builder =
            Request
                .Builder()
                .url(ok.url)
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (config.provider == AiProvider.GEMINI) {
            builder.header("x-goog-api-key", config.apiKey)
        } else if (config.apiKey.isNotEmpty()) {
            builder.header("Authorization", "Bearer ${config.apiKey}")
        }
        val started = System.nanoTime()
        try {
            http.newCall(builder.build()).awaitResponse().use { response ->
                val raw = withContext(Dispatchers.IO) { response.body.string() }
                val ms = (System.nanoTime() - started) / 1_000_000
                if (!response.isSuccessful) throw httpError(response.code, raw, response.header("Retry-After"))
                val text = withContext(Dispatchers.Default) { extractText(raw) }
                return AiReply(text, ms)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw AiException("The server took too long to answer. Try again, use fewer pages, or pick a faster model.", retryable = true)
        } catch (e: UnknownHostException) {
            throw AiException("Cannot find ${ok.host}. Check the URL and your internet or Wi-Fi connection.")
        } catch (e: ConnectException) {
            throw AiException("Cannot connect to ${ok.host}. Is the server running and reachable from this phone?")
        } catch (e: SSLException) {
            throw AiException("Secure connection to ${ok.host} failed. Check the URL and your device date and time.")
        } catch (e: IOException) {
            throw AiException("Network error while talking to ${ok.host}. Check your connection and try again.", retryable = true)
        }
    }

    private fun geminiBody(
        system: String,
        user: String,
        jpegPages: List<ByteArray>,
        jsonMode: Boolean,
        maxTokens: Int,
    ): JSONObject {
        val parts = JSONArray().put(JSONObject().put("text", user))
        jpegPages.forEach {
            parts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject().put("mime_type", "image/jpeg").put("data", Base64.encodeToString(it, Base64.NO_WRAP)),
                ),
            )
        }
        val generation = JSONObject().put("temperature", 0.3).put("maxOutputTokens", maxTokens * 2)
        if (jsonMode) generation.put("responseMimeType", "application/json")
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", generation)
    }

    private fun openAiBody(
        system: String,
        user: String,
        jpegPages: List<ByteArray>,
        jsonMode: Boolean,
        maxTokens: Int,
    ): JSONObject {
        val userContent: Any =
            if (jpegPages.isEmpty()) {
                user
            } else {
                val arr = JSONArray().put(JSONObject().put("type", "text").put("text", user))
                jpegPages.forEach {
                    val url = "data:image/jpeg;base64," + Base64.encodeToString(it, Base64.NO_WRAP)
                    arr.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", url)))
                }
                arr
            }
        val messages =
            JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", userContent))
        val body =
            JSONObject()
                .put("model", config.model)
                .put("messages", messages)
                .put("temperature", 0.3)
                .put("max_tokens", maxTokens)
                .put("stream", false)
        if (jsonMode) body.put("response_format", JSONObject().put("type", "json_object"))
        return body
    }

    private fun extractText(raw: String): String {
        val root =
            try {
                JSONObject(raw)
            } catch (e: Exception) {
                throw AiException("The server answered, but not with JSON. Check that the URL points to a chat completions API.")
            }
        if (config.provider == AiProvider.GEMINI) {
            val candidates = root.optJSONArray("candidates")
            val first = candidates?.optJSONObject(0)
            val parts = first?.optJSONObject("content")?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) sb.append(parts.optJSONObject(i)?.optString("text", "").orEmpty())
            }
            if (sb.isBlank()) {
                val blocked = root.optJSONObject("promptFeedback")?.optString("blockReason", "").orEmpty()
                val why = if (blocked.isNotEmpty()) " (blocked: $blocked)" else ""
                throw AiException("Gemini returned no text$why. Try a different page range or model.")
            }
            return sb.toString()
        }
        val message =
            root
                .optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
        val content = message?.optString("content", "").orEmpty()
        if (content.isBlank()) throw AiException("The model returned an empty answer. Try again or pick another model.")
        return content
    }

    private fun httpError(
        code: Int,
        raw: String,
        retryAfter: String?,
    ): AiException {
        val found =
            try {
                val err = JSONObject(raw).opt("error")
                if (err is JSONObject) {
                    err.optString("message", "")
                } else if (err is String) {
                    err
                } else {
                    ""
                }
            } catch (e: Exception) {
                ""
            }
        val detail = found.replace(config.apiKey.ifEmpty { "\u0000" }, "***").take(200)
        val suffix = if (detail.isNotBlank()) " ($detail)" else ""
        val wait = retryAfter?.trim()?.toIntOrNull() ?: 0
        return when (code) {
            429 -> {
                val w = if (wait > 0) " Try again in about $wait seconds." else " Wait a minute and try again."
                AiException(
                    "Rate limit reached (429): the provider is limiting requests or your quota is used up.$w " +
                        "Smaller page ranges or a different model also help.",
                    retryable = true,
                    retryAfterSeconds = wait,
                )
            }
            401, 403 -> AiException("The provider rejected the API key ($code). Check the key and that it can use this model.$suffix")
            404 -> AiException("Endpoint or model not found (404). Check the URL and the model name.$suffix")
            400 -> AiException("The provider rejected the request (400).$suffix")
            408 -> AiException("The request timed out (408). Try again.", retryable = true)
            in 500..599 -> AiException("The provider had a problem ($code). Try again in a moment.$suffix", retryable = true)
            else -> AiException("Unexpected answer from the provider ($code).$suffix")
        }
    }

    /** Sends a tiny request and reports how long it took, or what went wrong. Does not retry. */
    suspend fun test(): String {
        val reply =
            complete(
                system = "Reply with the single word OK.",
                user = "ping",
                jsonMode = false,
                retries = 0,
                maxTokens = 256,
            )
        return "Connected in ${reply.millis} ms (${config.model})"
    }
}

private suspend fun Call.awaitResponse(): Response =
    suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(
                    call: Call,
                    e: IOException,
                ) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(
                    call: Call,
                    response: Response,
                ) {
                    cont.resume(response)
                }
            },
        )
    }
