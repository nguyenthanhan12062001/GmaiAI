package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val BROWSER_USER_AGENT =
  "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
    "Chrome/125.0.0.0 Mobile Safari/537.36"

internal const val RESEARCH_USER_AGENT = "MailAI/1.0 (+https://mailai.local)"

/** Blocks localhost, link-local, metadata, loopback, and private network addresses against SSRF. */
internal object PublicHttpAddresses {
  fun validate(addresses: List<InetAddress>): List<InetAddress> {
    if (addresses.isEmpty() || addresses.any { !isPublic(it) }) {
      throw IOException("Đã chặn truy cập địa chỉ nội bộ hoặc không công khai để bảo vệ an toàn mạng.")
    }
    return addresses
  }

  fun isPublic(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress ||
      address.isLoopbackAddress ||
      address.isLinkLocalAddress ||
      address.isSiteLocalAddress ||
      address.isMulticastAddress
    ) {
      return false
    }
    val b = address.address.map { it.toInt() and 255 }
    return when (b.size) {
      4 -> !(b[0] == 0 ||
        b[0] == 10 ||
        b[0] == 127 ||
        b[0] >= 224 ||
        (b[0] == 100 && b[1] in 64..127) ||
        (b[0] == 169 && b[1] == 254) ||
        (b[0] == 172 && b[1] in 16..31) ||
        (b[0] == 192 && (b[1] == 168 || b[1] == 0 || (b[1] == 88 && b[2] == 99))) ||
        (b[0] == 198 && (b[1] in 18..19 || (b[1] == 51 && b[2] == 100))) ||
        (b[0] == 203 && b[1] == 0 && b[2] == 113))
      // Global unicast 2000::/3 excluding 2002::/16 (6to4), RFC3849 docs, and transition ranges.
      16 -> (b[0] and 224) == 32 &&
        !(b[0] == 32 && b[1] == 2) &&
        !(b[0] == 32 && b[1] == 1 && (b[2] < 2 || (b[2] == 13 && b[3] == 184))) &&
        !(b[0] == 63 && b[1] == 255 && b[2] < 16)
      else -> false
    }
  }
}

internal object HttpBinaryDetector {
  fun isBinaryMediaType(mediaType: MediaType?): Boolean {
    if (mediaType == null) return false
    val type = mediaType.type.lowercase()
    val subtype = mediaType.subtype.lowercase()
    if (type == "text") return false
    if (subtype == "svg+xml") return false
    if (type in setOf("image", "audio", "video", "font")) return true
    if (subtype == "json" || subtype.endsWith("+json")) return false
    if (subtype == "xml" || subtype.endsWith("+xml")) return false
    if (subtype == "yaml" || subtype == "x-yaml" || subtype.endsWith("+yaml")) return false
    if (subtype == "javascript" || subtype == "x-javascript" || subtype == "ecmascript") return false
    if (subtype == "graphql" || subtype == "x-www-form-urlencoded") return false
    if (subtype == "sql" || subtype == "csv") return false
    return true
  }
}

internal fun httpReason(code: Int): String? = when (code) {
  200 -> "OK"; 201 -> "Created"; 202 -> "Accepted"; 204 -> "No Content"
  301 -> "Moved Permanently"; 302 -> "Found"; 304 -> "Not Modified"; 307 -> "Temporary Redirect"; 308 -> "Permanent Redirect"
  400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"; 405 -> "Method Not Allowed"
  408 -> "Request Timeout"; 409 -> "Conflict"; 410 -> "Gone"; 413 -> "Content Too Large"; 415 -> "Unsupported Media Type"
  422 -> "Unprocessable Content"; 429 -> "Too Many Requests"
  500 -> "Internal Server Error"; 502 -> "Bad Gateway"; 503 -> "Service Unavailable"; 504 -> "Gateway Timeout"
  else -> null
}

internal class ResearchHttpFailure(
  val status: Int,
  val retryAfterMs: Long,
  val host: String,
  keysTried: Int = 1,
) : IOException(
  buildString {
    if (keysTried > 1) append("Tất cả $keysTried API key đã thử đều bị từ chối; phản hồi cuối là ")
    append("HTTP $status từ $host. ")
    when (status) {
      401 -> append("Xác thực thất bại — hãy kiểm tra API key trong phần Cài đặt Tìm kiếm Web.")
      402, 432, 433 -> append("API key đã hết hạn mức/credit. Vui lòng kiểm tra trang quản lý của nhà cung cấp.")
      403 -> append("Trang web từ chối truy cập tự động hoặc yêu cầu đăng nhập.")
      429 -> append("Quá nhiều yêu cầu (rate limit). ")
      else -> append("Trang hiện không khả dụng. Hãy thử nguồn khác.")
    }
    if (retryAfterMs > 0) {
      append(" Tạm nghỉ ${((retryAfterMs + 999) / 1000)} giây trước khi thử lại $host.")
    }
  },
)

/** Per-domain and per-credential pacing & cooldown shared by all search engines, fetchers, and WebView reader. */
internal class ResearchRequestPolicy(
  private val spacingMs: Long = 1000L,
  private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
  private val wallClock: () -> Long = System::currentTimeMillis,
  private val pause: suspend (Long) -> Unit = { delay(it) },
) {
  private class HostState {
    val mutex = Mutex()
    var nextAt = 0L
    @Volatile var blockedUntil = 0L
    @Volatile var status = 429
  }

  private val hosts = ConcurrentHashMap<String, HostState>()
  private fun site(url: HttpUrl): String = url.topPrivateDomain() ?: url.host
  private fun stateFor(url: HttpUrl, identity: String = ""): HostState =
    hosts.getOrPut(site(url) + identity) { HostState() }

  suspend fun <T> access(url: HttpUrl, identity: String = "", block: suspend () -> T): T {
    val hostState = stateFor(url, identity)
    return hostState.mutex.withLock {
      currentCoroutineContext().ensureActive()
      val common = stateFor(url)
      if (identity.isNotEmpty() && common.status == 429 && common.blockedUntil > clock()) {
        throw ResearchHttpFailure(429, common.blockedUntil - clock(), url.host)
      }
      val remaining = hostState.blockedUntil - clock()
      if (remaining > 0) throw ResearchHttpFailure(hostState.status, remaining, url.host)
      val wait = (hostState.nextAt - clock()).coerceAtLeast(0L)
      if (wait > 0) pause(wait)
      currentCoroutineContext().ensureActive()
      hostState.nextAt = clock() + spacingMs
      block()
    }
  }

  fun cooldown(url: HttpUrl, status: Int, retryAfter: String? = null, identity: String = ""): Long {
    val defaultMs = when (status) {
      401, 402, 432, 433 -> 300_000L
      429 -> 30_000L
      403 -> 60_000L
      else -> 1_000L
    }
    val millis = retryAfterMillis(retryAfter, wallClock()) ?: defaultMs
    val hostState = stateFor(url, identity)
    hostState.status = status
    hostState.blockedUntil = maxOf(hostState.blockedUntil, clock() + millis)
    return millis
  }

  companion object {
    fun retryAfterMillis(value: String?, now: Long): Long? {
      val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
      text.toLongOrNull()?.let { if (it >= 0) return it.coerceAtMost(7 * 86_400L) * 1000L }
      return runCatching {
        (ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - now)
          .coerceIn(0L, 7 * 86_400_000L)
      }.getOrNull()
    }
  }
}

internal data class FetchedHttpPayload(
  val finalUrl: String,
  val statusCode: Int,
  val contentType: MediaType?,
  val bodyBytes: ByteArray,
)

internal object ResearchHttp {
  val policy = ResearchRequestPolicy()
  private val connections = Semaphore(6)
  private val pageLocks = Array(64) { Mutex() }

  suspend fun <T> page(url: String, block: suspend () -> T): T =
    pageLocks[(canonicalResultUrl(url).hashCode() and Int.MAX_VALUE) % pageLocks.size].withLock { block() }

  fun credentialIdentity(value: String): String =
    java.security.MessageDigest.getInstance("SHA-256")
      .digest(value.toByteArray())
      .take(12)
      .joinToString("") { "%02x".format(it) }

  fun bodyText(response: Response, maxBytes: Int = 8 * 1024 * 1024): String {
    val body = response.body ?: return ""
    val bytes = body.byteStream().use { input ->
      val output = ByteArrayOutputStream()
      val buffer = ByteArray(8192)
      while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        if (output.size() + count > maxBytes) throw IOException("Phản hồi vượt quá giới hạn kích thước cho phép.")
        output.write(buffer, 0, count)
      }
      output.toByteArray()
    }
    return bytes.toString(body.contentType()?.charset() ?: Charsets.UTF_8)
  }

  /** Builds a hardened unauthenticated client pinned to validated public IPs with NO_PROXY and manual redirects. */
  fun pinnedPublicClient(baseClient: OkHttpClient, host: String): OkHttpClient {
    val addresses = PublicHttpAddresses.validate(baseClient.dns.lookup(host))
    return baseClient.newBuilder()
      .proxy(Proxy.NO_PROXY)
      .dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
          if (hostname.equals(host, ignoreCase = true)) addresses
          else PublicHttpAddresses.validate(baseClient.dns.lookup(hostname))
      })
      .followRedirects(false)
      .followSslRedirects(false)
      .connectionPool(ConnectionPool())
      .connectTimeout(12, TimeUnit.SECONDS)
      .readTimeout(25, TimeUnit.SECONDS)
      .build()
  }

  /** Validates every hop including 3xx redirects with SSRF protection, returning clean text/binary bytes. */
  suspend fun fetchPublicPage(
    baseClient: OkHttpClient,
    rawUrl: String,
    headers: Map<String, String> = emptyMap(),
    maxBytes: Int = 4 * 1024 * 1024,
  ): FetchedHttpPayload = withContext(Dispatchers.IO) {
    var currentUrl = rawUrl.toHttpUrlOrNull()
      ?: throw IOException("URL không hợp lệ.")
    if (currentUrl.scheme !in setOf("http", "https")) {
      throw IOException("Chỉ hỗ trợ giao thức http:// hoặc https://.")
    }
    if (currentUrl.username.isNotEmpty() || currentUrl.password.isNotEmpty()) {
      throw IOException("Không hỗ trợ URL chứa thông tin đăng nhập trực tiếp.")
    }
    for (hop in 0..5) {
      currentCoroutineContext().ensureActive()
      val pinned = pinnedPublicClient(baseClient, currentUrl.host)
      val reqBuilder = Request.Builder()
        .url(currentUrl)
        .header("User-Agent", BROWSER_USER_AGENT)
        .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
        .header("Accept-Language", "vi,en-US;q=0.9,en;q=0.8")
      headers.forEach { (k, v) -> reqBuilder.header(k, v) }
      val request = reqBuilder.build()
      val outcome = policy.access(currentUrl) {
        connections.withPermit {
          send(pinned, request) { resp ->
            val code = resp.code
            if (code in setOf(301, 302, 303, 307, 308)) {
              val location = resp.header("Location")
              Pair<HttpUrl?, FetchedHttpPayload?>(currentUrl.resolve(location.orEmpty()), null)
            } else if (!resp.isSuccessful) {
              val wait = if (code in setOf(401, 402, 403, 429, 432, 433, 502, 503, 504)) {
                policy.cooldown(currentUrl, code, resp.header("Retry-After"))
              } else 0L
              throw ResearchHttpFailure(code, wait, currentUrl.host)
            } else {
              val body = resp.body
              val bytes = body?.byteStream()?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                  val count = input.read(buf)
                  if (count < 0) break
                  if (out.size() + count > maxBytes) break
                  out.write(buf, 0, count)
                }
                out.toByteArray()
              } ?: ByteArray(0)
              Pair<HttpUrl?, FetchedHttpPayload?>(
                null,
                FetchedHttpPayload(currentUrl.toString(), code, body?.contentType(), bytes),
              )
            }
          }
        }
      }
      if (outcome.second != null) return@withContext outcome.second!!
      val nextUrl = outcome.first ?: throw IOException("Chuyển hướng không hợp lệ từ ${currentUrl.host}.")
      if (nextUrl.scheme !in setOf("http", "https")) {
        throw IOException("Đã chặn chuyển hướng sang giao thức không hợp lệ (${nextUrl.scheme}).")
      }
      if (nextUrl.username.isNotEmpty() || nextUrl.password.isNotEmpty()) {
        throw IOException("Đã chặn chuyển hướng chứa thông tin đăng nhập.")
      }
      currentUrl = nextUrl
    }
    throw IOException("Trang chuyển hướng quá nhiều lần (> 5).")
  }

  suspend fun <T> read(client: OkHttpClient, request: Request, consume: (Response) -> T): T = withContext(Dispatchers.IO) {
    val credential = request.header("Authorization")
      ?: request.header("X-Subscription-Token")
      ?: request.header("X-API-KEY")
      ?: request.header("x-api-key")
      ?: request.header("API-Key")
      ?: request.url.queryParameter("api_key")
    val identity = credential?.let(::credentialIdentity).orEmpty()
    for (attempt in 0..1) {
      currentCoroutineContext().ensureActive()
      try {
        return@withContext policy.access(request.url, identity) {
          connections.withPermit {
            val safeClient = runCatchingCancellable {
              pinnedPublicClient(client, request.url.host)
            }.getOrElse { throw IOException(it.message ?: "Địa chỉ không hợp lệ") }
            send(safeClient, request) { response ->
              val code = response.code
              if (!response.isSuccessful) {
                val wait = if (code in setOf(401, 402, 403, 429, 432, 433, 502, 503, 504)) {
                  policy.cooldown(request.url, code, response.header("Retry-After"), identity)
                } else 0L
                throw ResearchHttpFailure(code, wait, request.url.host)
              }
              consume(response)
            }
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: ResearchHttpFailure) {
        if (attempt == 1 || e.status !in setOf(429, 502, 503, 504) || e.retryAfterMs > 2000L) throw e
        delay(e.retryAfterMs.coerceAtLeast(200L))
      } catch (e: IOException) {
        currentCoroutineContext().ensureActive()
        if (attempt == 1) throw e
        delay(500L)
      }
    }
    error("Research request did not finish")
  }

  private suspend fun <T> send(client: OkHttpClient, request: Request, consume: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
      val call = client.newCall(request)
      continuation.invokeOnCancellation { call.cancel() }
      call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
          if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
          response.use {
            if (!continuation.isActive) return
            try {
              val value = consume(response)
              if (continuation.isActive) continuation.resume(value)
            } catch (e: Exception) {
              if (continuation.isActive) continuation.resumeWithException(e)
            }
          }
        }
      })
    }
}
