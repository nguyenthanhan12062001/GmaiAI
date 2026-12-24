package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.SecretRedactor
import com.nexo.mailai.core.model.SearchKeyCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.LocalDate
import java.util.concurrent.TimeUnit

internal abstract class KeyedSearchBackend(private val apiKeys: List<String>) : SearchBackend {
  internal abstract fun request(key: String, query: String, count: Int, options: SearchOptions): Request
  protected abstract fun parse(body: String): List<WebSearchResult>
  internal open fun bodyStatus(body: String): Int? = null
  protected open fun pages(body: String): Map<String, String> = emptyMap()
  internal open fun keyStatus(status: Int): Int = status

  override suspend fun fetch(client: OkHttpClient, query: String, count: Int, options: SearchOptions): SearchOutcome =
    withContext(Dispatchers.IO) {
      val body = withKeyFailover(apiKeys) { key ->
        val req = request(key, query, count, options)
        val text = try {
          ResearchHttp.read(client, req) { ResearchHttp.bodyText(it) }
        } catch (e: ResearchHttpFailure) {
          val mapped = keyStatus(e.status)
          throw if (mapped == e.status) e else ResearchHttpFailure(mapped, e.retryAfterMs, e.host)
        }
        bodyStatus(text)?.let { throw ResearchHttpFailure(it, 0L, req.url.host) }
        text
      }
      pages(body).forEach { (url, text) ->
        if (ReadableWebPage.problem(text) == null) WebResultCache.putPage(url, text.take(400_000), label)
      }
      SearchOutcome(parse(body).filter { it.url.startsWith("http") }.take(count), via = label)
    }
}

private val searchJson = Json { ignoreUnknownKeys = true; isLenient = true }
private val JSON_MEDIA = "application/json".toMediaType()
private fun JsonObject.toBody(): RequestBody = toString().toRequestBody(JSON_MEDIA)
private fun parseObject(body: String): JsonObject? = runCatching { searchJson.parseToJsonElement(body) as? JsonObject }.getOrNull()
private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
private fun JsonElement?.arr(): JsonArray? = this as? JsonArray
private fun JsonObject.text(vararg names: String): String? =
  names.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { v -> v.isNotEmpty() } }

private fun JsonObject.result(title: String, url: String, vararg snippet: String, date: String? = null): WebSearchResult? {
  val link = text(url) ?: return null
  val heading = text(title) ?: return null
  return WebSearchResult(heading, link, text(*snippet)?.let(::shortSnippet).orEmpty(), date?.let { text(it) }?.take(10))
}

private fun shortSnippet(text: String): String {
  val flat = text.replace(Regex("\\s+"), " ").trim()
  if (flat.length <= 420) return flat
  val cut = flat.lastIndexOf(' ', 400).takeIf { it > 200 } ?: 400
  return flat.take(cut) + "…"
}

private fun lowerOption(value: String?) = value?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
private fun googleRange(freshness: String?) = when (freshness) { "day" -> "qdr:d"; "week" -> "qdr:w"; "month" -> "qdr:m"; "year" -> "qdr:y"; else -> null }

internal fun sinceDate(freshness: String?, today: LocalDate): LocalDate? = when (freshness) {
  "day" -> today.minusDays(1); "week" -> today.minusWeeks(1); "month" -> today.minusMonths(1); "year" -> today.minusYears(1); else -> null
}

internal class SerperApiBackend(keys: List<String>) : KeyedSearchBackend(keys) {
  override val label = "Serper"
  override fun request(key: String, query: String, count: Int, options: SearchOptions): Request =
    Request.Builder()
      .url("https://google.serper.dev/search")
      .header("X-API-KEY", key)
      .post(buildJsonObject {
        put("q", query)
        put("num", count.coerceIn(1, 100))
        lowerOption(options.country)?.let { put("gl", it) }
        lowerOption(options.language)?.let { put("hl", it) }
        googleRange(options.freshness)?.let { put("tbs", it) }
      }.toBody())
      .build()
  override fun parse(body: String) = SerperSearchParser.parse(body)
  override fun keyStatus(status: Int) = if (status == 400) 402 else status
}

internal object SerperSearchParser {
  fun parse(body: String): List<WebSearchResult> =
    parseObject(body)?.get("organic").arr()?.mapNotNull { it.obj()?.result("title", "link", "snippet", date = "date") }.orEmpty()
}

internal class SerpApiBackend(keys: List<String>) : KeyedSearchBackend(keys) {
  override val label = "SerpApi"
  override fun request(key: String, query: String, count: Int, options: SearchOptions): Request {
    val url = "https://serpapi.com/search.json".toHttpUrl().newBuilder()
      .addQueryParameter("engine", "google")
      .addQueryParameter("q", query)
      .addQueryParameter("api_key", key)
    lowerOption(options.country)?.let { url.addQueryParameter("gl", it) }
    lowerOption(options.language)?.let { url.addQueryParameter("hl", it) }
    googleRange(options.freshness)?.let { url.addQueryParameter("tbs", it) }
    return Request.Builder().url(url.build()).header("Accept", "application/json").build()
  }
  override fun parse(body: String) = SerpApiSearchParser.parse(body)
}

internal object SerpApiSearchParser {
  fun parse(body: String): List<WebSearchResult> =
    parseObject(body)?.get("organic_results").arr()?.mapNotNull { it.obj()?.result("title", "link", "snippet", date = "date") }.orEmpty()
}

internal class LinkupApiBackend(keys: List<String>, private val today: () -> LocalDate = LocalDate::now) : KeyedSearchBackend(keys) {
  override val label = "Linkup"
  override fun request(key: String, query: String, count: Int, options: SearchOptions): Request =
    Request.Builder()
      .url("https://api.linkup.so/v1/search")
      .header("Authorization", "Bearer $key")
      .post(buildJsonObject {
        put("q", query)
        put("depth", if (options.deep) "standard" else "fast")
        put("outputType", "searchResults")
        put("maxResults", count.coerceIn(1, 50))
        sinceDate(options.freshness, today())?.let { put("fromDate", it.toString()) }
      }.toBody())
      .build()
  override fun parse(body: String) = LinkupSearchParser.parse(body)
}

internal object LinkupSearchParser {
  fun parse(body: String): List<WebSearchResult> =
    parseObject(body)?.get("results").arr()?.mapNotNull { el ->
      val o = el.obj() ?: return@mapNotNull null
      if (o.text("type")?.equals("image", ignoreCase = true) == true) return@mapNotNull null
      o.result("name", "url", "content", date = "publishedAt")
    }.orEmpty()
}

internal class ExaApiBackend(keys: List<String>, private val today: () -> LocalDate = LocalDate::now) : KeyedSearchBackend(keys) {
  override val label = "Exa"
  override fun request(key: String, query: String, count: Int, options: SearchOptions): Request =
    Request.Builder()
      .url("https://api.exa.ai/search")
      .header("x-api-key", key)
      .post(buildJsonObject {
        put("query", query)
        put("type", "auto")
        put("numResults", count.coerceIn(1, 100))
        put("contents", buildJsonObject {
          put("highlights", buildJsonObject { put("numSentences", 3); put("highlightsPerUrl", 1) })
          if (options.readPages || options.deep) put("text", buildJsonObject { put("maxCharacters", 60_000) })
        })
        sinceDate(options.freshness, today())?.let { put("startPublishedDate", "${it}T00:00:00.000Z") }
        options.country?.trim()?.uppercase()?.takeIf { it.length == 2 }?.let { put("userLocation", it) }
      }.toBody())
      .build()
  override fun parse(body: String) = ExaSearchParser.parse(body)
  override fun pages(body: String) = ExaSearchParser.pages(body)
}

internal object ExaSearchParser {
  private fun entries(body: String): List<JsonObject> = parseObject(body)?.get("results").arr()?.mapNotNull { it.obj() }.orEmpty()
  fun parse(body: String): List<WebSearchResult> = entries(body).mapNotNull { o ->
    val url = o.text("url") ?: return@mapNotNull null
    val title = o.text("title") ?: url
    val highlight = o["highlights"].arr()?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
      ?.joinToString(" ")?.takeIf { it.isNotEmpty() }
    val snippet = highlight ?: o.text("summary", "text")
    WebSearchResult(title, url, snippet?.let(::shortSnippet).orEmpty(), o.text("publishedDate")?.take(10))
  }
  fun pages(body: String): Map<String, String> = entries(body).mapNotNull { o ->
    val url = o.text("url") ?: return@mapNotNull null
    val content = o.text("text")?.takeIf { it.length > 400 } ?: return@mapNotNull null
    url to content
  }.toMap()
}

internal class KeenableApiBackend(keys: List<String>) : KeyedSearchBackend(keys) {
  override val label = "Keenable"
  override fun request(key: String, query: String, count: Int, options: SearchOptions): Request =
    Request.Builder()
      .url("https://api.keenable.ai/v1/search")
      .header("X-API-Key", key)
      .post(buildJsonObject {
        put("query", query)
        put("max_results", count.coerceIn(1, 50))
        put("snippet_max_length", 500)
        put("disable_cards", true)
        when (options.freshness) { "day" -> "1d"; "week" -> "7d"; "month" -> "1mo"; "year" -> "1y"; else -> null }
          ?.let { put("published_after", it) }
      }.toBody())
      .build()
  override fun parse(body: String) = KeenableSearchParser.parse(body)
}

internal object KeenableSearchParser {
  fun parse(body: String): List<WebSearchResult> =
    parseObject(body)?.get("results").arr()?.mapNotNull { it.obj()?.result("title", "url", "snippet", date = "published_at") }.orEmpty()
}

internal class LangSearchApiBackend(keys: List<String>) : KeyedSearchBackend(keys) {
  override val label = "LangSearch"
  override fun request(key: String, query: String, count: Int, options: SearchOptions): Request =
    Request.Builder()
      .url("https://api.langsearch.com/v1/web-search")
      .header("Authorization", "Bearer $key")
      .post(buildJsonObject {
        put("query", query)
        put("count", count.coerceIn(1, 50))
        put("freshness", when (options.freshness) {
          "day" -> "oneDay"; "week" -> "oneWeek"; "month" -> "oneMonth"; "year" -> "oneYear"; else -> "noLimit"
        })
      }.toBody())
      .build()
  override fun bodyStatus(body: String) = LangSearchParser.status(body)
  override fun parse(body: String) = LangSearchParser.parse(body)
}

internal object LangSearchParser {
  fun status(body: String): Int? = (parseObject(body)?.get("code") as? JsonPrimitive)?.intOrNull?.takeIf { it in 400..599 }
  fun parse(body: String): List<WebSearchResult> =
    parseObject(body)?.get("data").obj()?.get("webPages").obj()?.get("value").arr()
      ?.mapNotNull { it.obj()?.result("name", "url", "snippet", "summary", date = "datePublished") }.orEmpty()
}

internal class JinaApiBackend(keys: List<String>) : KeyedSearchBackend(keys) {
  override val label = "Jina Search"
  override fun request(key: String, query: String, count: Int, options: SearchOptions): Request =
    Request.Builder()
      .url("https://s.jina.ai/")
      .header("Authorization", "Bearer $key")
      .header("Accept", "application/json")
      .apply { if (!options.readPages && !options.deep) header("X-Respond-With", "no-content") }
      .post(buildJsonObject {
        put("q", query)
        put("num", count.coerceIn(1, 20))
        lowerOption(options.country)?.let { put("gl", it) }
        lowerOption(options.language)?.let { put("hl", it) }
      }.toBody())
      .build()
  override fun bodyStatus(body: String) = JinaSearchParser.status(body)
  override fun parse(body: String) = JinaSearchParser.parse(body)
  override fun pages(body: String) = JinaSearchParser.pages(body)
}

internal object JinaSearchParser {
  private fun entries(body: String): List<JsonObject> = parseObject(body)?.get("data").arr()?.mapNotNull { it.obj() }.orEmpty()
  fun status(body: String): Int? = (parseObject(body)?.get("code") as? JsonPrimitive)?.intOrNull?.takeIf { it in 400..599 }
  fun parse(body: String): List<WebSearchResult> = entries(body).mapNotNull { it.result("title", "url", "description", "content", date = "date") }
  fun pages(body: String): Map<String, String> = entries(body).mapNotNull { o ->
    val url = o.text("url") ?: return@mapNotNull null
    val content = o.text("content")?.takeIf { it.length > 400 } ?: return@mapNotNull null
    url to content
  }.toMap()
}

internal class FirecrawlApiBackend(keys: List<String>) : KeyedSearchBackend(keys) {
  override val label = "Firecrawl"
  override fun request(key: String, query: String, count: Int, options: SearchOptions): Request =
    Request.Builder()
      .url("https://api.firecrawl.dev/v2/search")
      .header("Authorization", "Bearer $key")
      .post(buildJsonObject {
        put("query", query.take(500))
        put("limit", count.coerceIn(1, 100))
        put("sources", buildJsonArray { add(JsonPrimitive("web")) })
        googleRange(options.freshness)?.let { put("tbs", it) }
        options.country?.trim()?.uppercase()?.takeIf { it.length == 2 }?.let { put("country", it) }
      }.toBody())
      .build()
  override fun parse(body: String) = FirecrawlSearchParser.parse(body)
}

internal object FirecrawlSearchParser {
  fun parse(body: String): List<WebSearchResult> {
    val data = parseObject(body)?.get("data")
    val list = data.obj()?.get("web").arr() ?: data.arr() ?: return emptyList()
    return list.mapNotNull { it.obj()?.result("title", "url", "description", "snippet") }
  }
}

internal class MarginaliaApiBackend(keys: List<String>) : KeyedSearchBackend(keys.ifEmpty { listOf(SHARED_KEY) }) {
  override val label = "Marginalia"
  override fun request(key: String, query: String, count: Int, options: SearchOptions): Request {
    val url = "https://api2.marginalia-search.com/search".toHttpUrl().newBuilder()
      .addQueryParameter("query", query)
      .addQueryParameter("count", count.coerceIn(1, 100).toString())
      .build()
    return Request.Builder().url(url).header("API-Key", key).header("Accept", "application/json").build()
  }
  override fun parse(body: String) = MarginaliaSearchParser.parse(body)
  companion object { const val SHARED_KEY = "public" }
}

internal object MarginaliaSearchParser {
  fun parse(body: String): List<WebSearchResult> =
    parseObject(body)?.get("results").arr()?.mapNotNull { it.obj()?.result("title", "url", "description") }.orEmpty()
}

/** Sends one live 1-result verification call so bad or spent API keys are flagged before saving. */
internal object SearchKeyCheck {
  suspend fun check(provider: String, key: String, client: OkHttpClient): SearchKeyCheckResult = withContext(Dispatchers.IO) {
    val cleanKey = key.trim()
    val name = SearchProviders.name(provider) ?: provider
    if (cleanKey.isEmpty()) {
      return@withContext SearchKeyCheckResult(ok = false, message = "Vui lòng nhập API key $name.")
    }
    val req = request(provider, cleanKey)
      ?: return@withContext SearchKeyCheckResult(ok = false, message = "$name không sử dụng API key.")
    val checkClient = ResearchHttp.pinnedPublicClient(client, req.url.host)
      .newBuilder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(25, TimeUnit.SECONDS)
      .build()
    val started = System.nanoTime()
    runCatching {
      checkClient.newCall(req).execute().use { response ->
        val body = response.body?.string().orEmpty().take(64_000)
        val status = if (response.isSuccessful) (searchBackendFor(SearchApiConfig(provider, cleanKey)) as? KeyedSearchBackend)?.bodyStatus(body) else response.code
        val ms = (System.nanoTime() - started) / 1_000_000L
        if (status == null) {
          SearchKeyCheckResult(ok = true, statusCode = response.code, message = "Kết nối thành công (${ms}ms)")
        } else {
          val retrySec = response.header("Retry-After")?.toLongOrNull()
          SearchKeyCheckResult(
            ok = false,
            statusCode = status,
            message = SecretRedactor.redact(explain(name, status, body, response.header("Retry-After"))),
            retryAfterSeconds = retrySec,
          )
        }
      }
    }.getOrElse { err ->
      SearchKeyCheckResult(
        ok = false,
        message = "Không thể kết nối tới $name: ${SecretRedactor.redact(err.message ?: "kiểm tra mạng")}",
      )
    }
  }

  internal fun request(provider: String, key: String): Request? = when (provider.trim().lowercase()) {
    "brave" -> Request.Builder()
      .url("https://api.search.brave.com/res/v1/web/search?q=android&count=1")
      .header("X-Subscription-Token", key)
      .header("Accept", "application/json")
      .build()
    "tavily" -> Request.Builder()
      .url("https://api.tavily.com/search")
      .header("Authorization", "Bearer $key")
      .post("""{"query":"android","max_results":1}""".toRequestBody(JSON_MEDIA))
      .build()
    else -> (searchBackendFor(SearchApiConfig(provider, key)) as? KeyedSearchBackend)
      ?.request(key, "android", 1, SearchOptions())
  }

  internal fun explain(name: String, status: Int, body: String, retryAfter: String?): String {
    val detail = Regex("\"(?:message|detail|error|msg)\"\\s*:\\s*\"([^\"]{1,200})\"")
      .find(body)?.groupValues?.get(1)?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() }
    val credits = detail?.contains("credit", ignoreCase = true) == true ||
      detail?.contains("quota", ignoreCase = true) == true ||
      detail?.contains("run out", ignoreCase = true) == true ||
      detail?.contains("balance", ignoreCase = true) == true
    return when {
      status in setOf(402, 432, 433) || credits ->
        "$name đã hết credit hoặc vượt hạn mức gói cước."
      status == 401 || status == 403 ->
        "$name từ chối key này" + (detail?.let { " ($it)" } ?: "") + ". Kiểm tra lại key hoặc quyền truy cập."
      status == 429 ->
        "$name đang giới hạn tần suất (429). Chờ" + (retryAfter?.toLongOrNull()?.let { " $it giây" } ?: " vài giây") + " rồi thử lại."
      else -> "$name trả về HTTP $status" + (detail?.let { ": $it" } ?: "")
    }
  }
}
