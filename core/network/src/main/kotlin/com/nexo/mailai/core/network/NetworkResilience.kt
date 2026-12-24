package com.nexo.mailai.core.network

import com.nexo.mailai.core.common.AppError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.BufferedSource
import retrofit2.HttpException
import java.io.IOException
import javax.net.ssl.SSLException

/** Adapted from AndroidHarness RetryPolicy: checks ApiException before IOException, skips TLS/400. */
object RetryPolicy {
  const val MAX_RETRIES = 3
  const val FREE_RATE_RETRIES = 6
  private const val BASE_DELAY_MS = 1_000L
  private val FREE_RATE_DELAYS_MS = longArrayOf(2_000, 4_000, 8_000, 12_000, 15_000, 20_000)
  private const val MAX_FREE_RATE_DELAY_MS = 30_000L

  private val transientMsg = Regex(
    "overloaded|rate.?limit|timeout|timed out|temporarily|try again|connection reset|socket closed",
    RegexOption.IGNORE_CASE,
  )

  fun isRetryableCode(code: Int): Boolean = code == 408 || code == 429 || code in 500..599

  fun isRetryable(cause: Throwable?, message: String?, code: Int? = null): Boolean {
    if (code != null) return isRetryableCode(code)
    var ioFailure = false
    var c = cause
    while (c != null) {
      if (c is ApiException) return isRetryableCode(c.code)
      if (c is SSLException) return false // TLS verdicts cannot self-heal on immediate retry.
      if (c is IOException) ioFailure = true
      c = c.cause
    }
    if (ioFailure) return true
    return message != null && transientMsg.containsMatchIn(message)
  }

  fun delayMs(attempt: Int): Long {
    val exp = (attempt - 1).coerceIn(0, 4)
    val base = BASE_DELAY_MS shl exp
    val jitter = (base * 0.3 * (Math.random() * 2 - 1)).toLong()
    return (base + jitter).coerceAtLeast(200L)
  }

  fun freeRateDelayMs(attempt: Int, retryAfterSeconds: Long?): Long {
    val planned = FREE_RATE_DELAYS_MS[(attempt - 1).coerceIn(0, FREE_RATE_DELAYS_MS.lastIndex)]
    val asked = retryAfterSeconds?.takeIf { it > 0 }?.let { minOf(it, MAX_FREE_RATE_DELAY_MS / 1_000) * 1_000 } ?: 0L
    return maxOf(planned, asked)
  }
}

/** Adapted from AndroidHarness ApiException (subclasses IOException, inspected before IOException). */
class ApiException(
  val code: Int,
  override val message: String,
  val retryAfterSeconds: Long? = null,
  val errorCode: String? = null,
) : IOException("HTTP $code: $message")

/** Adapted from AndroidHarness HarnessFreeLimit: separates retryable 429 vs hourly quota limit. */
object HarnessFreeLimit {
  const val QUOTA_CODE = "kilo_free_quota_exhausted"
  const val RATE_CODE = "kilo_free_rate_limited"
  private val quotaRegex = Regex(
    "free[- ]model (?:usage )?limit (?:reached|exceeded)|rate limit exceeded for free models|quota.{0,20}(?:exhausted|exceeded)",
    RegexOption.IGNORE_CASE,
  )

  fun classify(code: Int?, errorCode: String?, message: String, retryAfterSeconds: Long?): AppError? {
    if (code != null && code != 429) return null
    val isQuota = errorCode.equals("PROMOTION_MODEL_LIMIT_REACHED", ignoreCase = true) ||
      errorCode == QUOTA_CODE || quotaRegex.containsMatchIn(message)
    if (!isQuota && code != 429) return null
    return if (isQuota) {
      AppError.QuotaExhausted(
        providerName = "Kilo Free Gateway",
        retryAfterSeconds = retryAfterSeconds,
        message = "Đã hết hạn mức miễn phí theo giờ của Kilo Free. Hãy chuyển về Gemini hoặc chờ reset.",
      )
    } else {
      AppError.RateLimited(
        retryAfterSeconds = retryAfterSeconds,
        message = "Kilo Free đang giới hạn tốc độ tạm thời" +
          (retryAfterSeconds?.let { " (thử lại sau ${it}s)" } ?: "") + ".",
      )
    }
  }
}

/** Maps network/Retrofit exceptions into typed [AppError] without leaking secrets or raw JSON. */
fun Throwable.toAppError(accountEmail: String? = null): AppError = when (this) {
  is AppError -> this
  is HttpException -> when (code()) {
    401 -> AppError.AuthExpired(accountEmail)
    429 -> AppError.RateLimited(message = "Quá giới hạn yêu cầu Gmail API (429). Vui lòng thử lại sau.")
    404 -> AppError.NotFound("Không tìm thấy thư hoặc nhãn yêu cầu.")
    else -> AppError.Network(code(), "Lỗi máy chủ (${code()}). Vui lòng thử lại.", this)
  }
  is ApiException -> HarnessFreeLimit.classify(code, errorCode, message, retryAfterSeconds)
    ?: if (code == 401 || code == 403) AppError.AuthExpired(accountEmail, message)
    else AppError.Network(code, message, this)
  is IOException -> AppError.Network(message = "Không thể kết nối mạng. Thư sẽ được lưu trong Hộp thư đi nếu có thể.", cause = this)
  else -> AppError.Unknown(message ?: "Đã xảy ra lỗi không xác định.", this)
}

/** Safe JSON accessors treating explicit JsonNull as absent (prevents gateway crash). */
fun JsonElement?.jsonObjectOrAbsent(): JsonObject? = this as? JsonObject
fun JsonElement?.jsonArrayOrAbsent(): JsonArray? = this as? JsonArray
fun JsonElement?.primitiveOrAbsent(): JsonPrimitive? = this as? JsonPrimitive

fun extractProviderErrorCode(error: JsonObject?): String? =
  listOf("code", "type", "status")
    .mapNotNull { error?.get(it)?.primitiveOrAbsent()?.contentOrNull }
    .firstOrNull { it.isNotBlank() && it != "null" && it.toIntOrNull() == null }

fun extractRetryAfterSeconds(el: JsonElement?): Long? {
  val obj = el as? JsonObject ?: return null
  val err = obj["error"] as? JsonObject
  return (err?.get("retry_after") ?: obj["retry_after"])?.primitiveOrAbsent()?.longOrNull
}

/**
 * SSE stream reader adapted from AndroidHarness ProviderFactory:
 * reads strictly on '\n', stripping only immediately preceding '\r' so interior CR bytes stay intact.
 */
object SseStreamReader {
  private val json = Json { ignoreUnknownKeys = true; isLenient = true }

  fun readSseLine(source: BufferedSource): String? {
    if (source.exhausted()) return null
    val lf = source.indexOf('\n'.code.toByte())
    return if (lf >= 0) {
      val line = source.readUtf8(lf)
      source.skip(1)
      if (line.endsWith("\r")) line.dropLast(1) else line
    } else {
      val tail = source.readUtf8()
      if (tail.endsWith("\r")) tail.dropLast(1) else tail
    }
  }

  fun sseJson(client: OkHttpClient, request: Request, onActivity: () -> Unit = {}, onDone: () -> Unit = {}): Flow<JsonElement> =
    callbackFlow {
      val call = client.newCall(request)
      val job = launch(Dispatchers.IO) {
        try {
          val response = suspendCancellableCoroutine<Response> { cont ->
            call.enqueue(object : Callback {
              override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWith(Result.failure(e))
              }
              override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resumeWith(Result.success(response)) else response.close()
              }
            })
          }
          response.use { res ->
            if (!res.isSuccessful) {
              val body = runCatching { res.body?.string()?.take(2000) }.getOrNull().orEmpty()
              val retryHeader = res.header("Retry-After")?.toLongOrNull()
              val parsedErr = runCatching { json.parseToJsonElement(body).jsonObjectOrAbsent()?.get("error").jsonObjectOrAbsent() }.getOrNull()
              val errCode = extractProviderErrorCode(parsedErr)
              throw ApiException(res.code, body.ifBlank { res.message }, retryHeader, errCode)
            }
            val src = res.body?.source() ?: throw IOException("Empty SSE response body")
            while (true) {
              val line = readSseLine(src) ?: break
              onActivity()
              if (!line.startsWith("data:")) continue
              val payload = line.removePrefix("data:").trim()
              if (payload == "[DONE]") {
                onDone()
                break
              }
              if (payload.isEmpty()) continue
              try {
                val parsed = json.parseToJsonElement(payload)
                if (parsed !is JsonNull) send(parsed)
              } catch (e: CancellationException) {
                throw e
              } catch (_: Exception) {
                // Skip malformed keep-alive chunk without killing valid stream.
              }
            }
          }
          close()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          close(e)
        }
      }
      awaitClose {
        call.cancel()
        job.cancel()
      }
    }.flowOn(Dispatchers.IO)
}

/** Parses OpenAI-compatible SSE chunk safely: reads content, error, and parallel tool_calls keyed by call id. */
data class ParsedToolDelta(val id: String, val name: String, val argumentsJson: String)

fun parseOpenAiChunkError(el: JsonElement): ApiException? {
  val chunk = el.jsonObjectOrAbsent() ?: return null
  val choice = chunk["choices"]?.jsonArrayOrAbsent()?.firstOrNull().jsonObjectOrAbsent()
  val err = chunk["error"]?.takeUnless { it is JsonNull }
    ?: choice?.get("error")?.takeUnless { it is JsonNull }
    ?: return null
  val msg = when (err) {
    is JsonPrimitive -> err.contentOrNull
    is JsonObject -> err["message"]?.primitiveOrAbsent()?.contentOrNull
    else -> null
  } ?: "Upstream SSE error"
  val code = err.jsonObjectOrAbsent()?.get("code")?.primitiveOrAbsent()?.intOrNull ?: 502
  return ApiException(code, msg, extractRetryAfterSeconds(chunk), extractProviderErrorCode(err.jsonObjectOrAbsent()))
}
