package com.nexo.mailai.feature.assistant.impl

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

internal fun ResearchHttpFailure.keySpecific(): Boolean = status in setOf(401, 402, 403, 429, 432, 433)

internal suspend fun <T> withKeyFailover(keys: List<String>, block: suspend (String) -> T): T {
  require(keys.isNotEmpty()) { "Không có API key khả dụng" }
  var last: ResearchHttpFailure? = null
  for (key in keys) {
    try {
      return block(key)
    } catch (e: ResearchHttpFailure) {
      if (!e.keySpecific()) throw e
      last = e
    }
  }
  val failure = last!!
  if (keys.size == 1) throw failure
  throw ResearchHttpFailure(failure.status, failure.retryAfterMs, failure.host, keys.size)
}

internal interface SearchBackend {
  val label: String
  suspend fun fetch(
    client: OkHttpClient,
    query: String,
    count: Int,
    options: SearchOptions = SearchOptions(),
  ): SearchOutcome
}

internal fun searchBackendFor(config: SearchApiConfig?): SearchBackend? =
  when (config?.provider?.trim()?.lowercase()) {
    null, SearchProviders.KEYLESS -> null
    "marginalia" -> MarginaliaApiBackend(config.keys)
    else -> config.keys.takeIf { it.isNotEmpty() }?.let { keys ->
      when (config.provider.trim().lowercase()) {
        "brave" -> BraveApiBackend(keys)
        "tavily" -> TavilyApiBackend(keys)
        "serper" -> SerperApiBackend(keys)
        "serpapi" -> SerpApiBackend(keys)
        "linkup" -> LinkupApiBackend(keys)
        "exa" -> ExaApiBackend(keys)
        "keenable" -> KeenableApiBackend(keys)
        "langsearch" -> LangSearchApiBackend(keys)
        "jina" -> JinaApiBackend(keys)
        "firecrawl" -> FirecrawlApiBackend(keys)
        else -> null
      }
    }
  }

internal fun languageHeader(language: String?): String {
  val lang = language?.trim()?.takeIf { it.isNotBlank() } ?: "vi"
  return "$lang,$lang;q=0.9,en;q=0.7"
}

/** Concurrent keyless scraping across DuckDuckGo, Bing, Brave, and Google with a 1.2s grace period. */
internal class KeylessSearchBackend : SearchBackend {
  override val label = "công cụ công khai"
  private val allEngines = listOf("duckduckgo", "bing", "brave", "google")

  private companion object {
    const val ENGINE_GRACE_MS = 1_200L
  }

  override suspend fun fetch(
    client: OkHttpClient,
    query: String,
    count: Int,
    options: SearchOptions,
  ): SearchOutcome = withContext(Dispatchers.IO) {
    val searchClient = client.newBuilder().readTimeout(25, TimeUnit.SECONDS).build()
    val engine = options.engine.trim().lowercase()
    val chain = if (engine in allEngines) listOf(engine) else allEngines
    val arrivals = Channel<Pair<String, Result<List<WebSearchResult>>>>(chain.size)
    val jobs = chain.map { name ->
      launch(Dispatchers.IO) {
        val result = try {
          Result.success(fetchEngine(searchClient, name, query, options))
        } catch (ce: kotlinx.coroutines.CancellationException) {
          throw ce
        } catch (e: Exception) {
          Result.failure(e)
        }
        arrivals.send(name to result)
      }
    }
    val arrived = ArrayList<Pair<String, Result<List<WebSearchResult>>>>()
    withTimeoutOrNull(25_000L) {
      var graceEndsNs = 0L
      while (arrived.size < chain.size) {
        val next = if (graceEndsNs == 0L) {
          arrivals.receive()
        } else {
          val remainMs = ((graceEndsNs - System.nanoTime()) / 1_000_000L).coerceAtLeast(1L)
          withTimeoutOrNull(remainMs) { arrivals.receive() } ?: break
        }
        arrived += next
        if (graceEndsNs == 0L && next.second.getOrNull()?.isNotEmpty() == true) {
          graceEndsNs = System.nanoTime() + ENGINE_GRACE_MS * 1_000_000L
        }
      }
    }
    jobs.forEach { it.cancel() }
    arrivals.close()

    val finished = arrived.sortedBy { chain.indexOf(it.first) }
    val collected = ArrayList<WebSearchResult>()
    val seen = HashSet<String>()
    val used = ArrayList<String>()
    val errors = LinkedHashMap<String, String>()
    for ((name, res) in finished) {
      val list = res.getOrElse { errors[name] = it.message ?: "lỗi"; continue }
      if (list.isEmpty()) {
        errors[name] = "không có kết quả"
        continue
      }
      if (collected.size >= count) break
      used += name
      for (item in list) {
        if (seen.add(canonicalResultUrl(item.url))) collected += item
        if (collected.size >= count) break
      }
    }
    if (collected.isNotEmpty()) {
      return@withContext SearchOutcome(collected, via = used.joinToString("+"))
    }
    throw IOException(
      "Tất cả công cụ tìm kiếm công khai đều thất bại (${chain.joinToString(", ")}). " +
        "Chi tiết: ${errors.entries.joinToString("; ") { "${it.key}: ${it.value}" }}.",
    )
  }

  private suspend fun fetchEngine(
    client: OkHttpClient,
    engine: String,
    query: String,
    options: SearchOptions,
  ): List<WebSearchResult> {
    val encoded = URLEncoder.encode(query, "UTF-8")
    val lang = options.language?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
    val country = options.country?.trim()?.uppercase()?.takeIf { it.isNotBlank() }
    val url = when (engine) {
      "duckduckgo" -> buildString {
        append("https://html.duckduckgo.com/html/?q=").append(encoded)
        if (lang != null && country != null) append("&kl=").append(country.lowercase()).append('-').append(lang)
        ddgDate(options.freshness)?.let { append("&df=").append(it) }
      }
      "bing" -> buildString {
        append("https://www.bing.com/search?q=").append(encoded)
        lang?.let { append("&setlang=").append(it) }
        country?.let { append("&cc=").append(it) }
      }
      "brave" -> buildString {
        append("https://search.brave.com/search?q=").append(encoded)
        braveDate(options.freshness)?.let { append("&tf=").append(it) }
      }
      else -> buildString {
        append("https://www.google.com/search?q=").append(encoded).append("&num=10")
        lang?.let { append("&hl=").append(it) }
        country?.let { append("&gl=").append(it) }
        googleDate(options.freshness)?.let { append("&tbs=").append(it) }
      }
    }
    val html = ResearchHttp.read(
      client,
      Request.Builder()
        .url(url)
        .header("User-Agent", BROWSER_USER_AGENT)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .header("Accept-Language", languageHeader(options.language))
        .build(),
    ) { resp -> ResearchHttp.bodyText(resp) }
    return parse(engine, html)
  }

  fun parse(engine: String, html: String): List<WebSearchResult> = when (engine) {
    "duckduckgo" -> parseDuckDuckGo(html)
    "bing" -> parseBing(html)
    "brave" -> parseBrave(html)
    else -> parseGoogle(html)
  }

  private fun parseDuckDuckGo(html: String): List<WebSearchResult> {
    val linkRegex = Regex("(?s)<a[^>]*class=\"[^\"]*result__a[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>")
    val snippetRegex = Regex("(?s)result__snippet[^>]*>(.*?)</a>")
    val links = linkRegex.findAll(html).toList()
    val snippets = snippetRegex.findAll(html).map { cleanHtml(it.groupValues[1]) }.toList()
    return links.mapIndexed { idx, match ->
      var href = match.groupValues[1]
      val uddg = Regex("[?&]uddg=([^&]+)").find(href)?.groupValues?.get(1)
      if (uddg != null) href = runCatching { URLDecoder.decode(uddg, "UTF-8") }.getOrDefault(href)
      WebSearchResult(cleanHtml(match.groupValues[2]), href, snippets.getOrElse(idx) { "" })
    }.filter { it.url.startsWith("http") }
  }

  private fun parseBing(html: String): List<WebSearchResult> {
    val itemRegex = Regex("(?s)<li class=\"b_algo\".*?</li>")
    return itemRegex.findAll(html).mapNotNull { item ->
      val block = item.value
      val linkMatch = Regex("<h2><a[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>").find(block) ?: return@mapNotNull null
      val snippet = Regex("(?s)<p[^>]*>(.*?)</p>").find(block)?.groupValues?.get(1)
      WebSearchResult(cleanHtml(linkMatch.groupValues[2]), linkMatch.groupValues[1], cleanHtml(snippet ?: ""))
    }.toList()
  }

  private fun parseBrave(html: String): List<WebSearchResult> {
    val resultsBlock = Regex("(?s)<div[^>]*id=\"results\"[^>]*>(.*?)(?:<footer|<div[^>]*id=\"footer\"|$)")
      .find(html)?.groupValues?.get(1) ?: return emptyList()
    val snippetBlocks = Regex("(?s)<div[^>]*class=\"[^\"]*snippet[^\"]*\"[^>]*>.*?</div>\\s*</div>")
      .findAll(resultsBlock).map { it.value }.toList()
    if (snippetBlocks.isNotEmpty()) {
      return snippetBlocks.mapNotNull { block ->
        val linkMatch = Regex("(?s)<a[^>]*href=\"(https?://[^\"]+)\"[^>]*>(.{2,200}?)</a>").find(block)
          ?: return@mapNotNull null
        val url = linkMatch.groupValues[1]
        if (url.contains("brave.com") || url.contains("hackerone.com")) return@mapNotNull null
        val title = cleanHtml(linkMatch.groupValues[2])
        if (title.isBlank() || title.equals("Report a security issue", ignoreCase = true)) return@mapNotNull null
        val snippet = Regex("(?s)class=\"[^\"]*snippet-description[^\"]*\"[^>]*>(.*?)</p>").find(block)?.groupValues?.get(1)
          ?: Regex("(?s)class=\"[^\"]*snippet[^\"]*\"[^>]*>(.*?)</").find(block)?.groupValues?.get(1)
        WebSearchResult(title, url, cleanHtml(snippet.orEmpty()))
      }.take(10)
    }
    val linkRegex = Regex("(?s)<a[^>]*href=\"(https?://[^\"]+)\"[^>]*>(.{2,200}?)</a>")
    val snippetRegex = Regex("(?s)class=\"[^\"]*snippet[^\"]*\"[^>]*>(.*?)</")
    val snippets = snippetRegex.findAll(resultsBlock).map { cleanHtml(it.groupValues[1]) }.toList()
    return linkRegex.findAll(resultsBlock).mapIndexed { idx, match ->
      WebSearchResult(cleanHtml(match.groupValues[2]), match.groupValues[1], snippets.getOrElse(idx) { "" })
    }.filterNot {
      it.url.contains("brave.com") || it.url.contains("hackerone.com") ||
        it.title.isBlank() || it.title.equals("Report a security issue", ignoreCase = true)
    }.take(10).toList()
  }

  private fun parseGoogle(html: String): List<WebSearchResult> {
    val itemRegex = Regex("(?s)<a href=\"(/url\\?q=[^\"]+)\"[^>]*>.*?<h3[^>]*>(.*?)</h3>")
    return itemRegex.findAll(html).mapNotNull { match ->
      val q = runCatching {
        URLDecoder.decode(match.groupValues[1].removePrefix("/url?q=").substringBefore("&"), "UTF-8")
      }.getOrDefault("")
      WebSearchResult(cleanHtml(match.groupValues[2]), q, "")
    }.filter { it.url.startsWith("http") }.take(10).toList()
  }

  private fun cleanHtml(s: String): String = s
    .replace(Regex("<[^>]+>"), "")
    .replace("&amp;", "&")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&#x27;", "'")
    .replace("&nbsp;", " ")
    .replace(Regex("\\s+"), " ")
    .trim()
}

internal class BraveApiBackend(private val apiKeys: List<String>) : SearchBackend {
  override val label = "Brave Search API"

  override suspend fun fetch(client: OkHttpClient, query: String, count: Int, options: SearchOptions): SearchOutcome =
    withContext(Dispatchers.IO) {
      val url = buildString {
        append("https://api.search.brave.com/res/v1/web/search")
        append("?q=").append(URLEncoder.encode(query, "UTF-8")).append("&count=").append(count)
        braveDate(options.freshness)?.let { append("&freshness=").append(it) }
        options.language?.trim()?.takeIf { it.isNotBlank() }?.let { append("&search_lang=").append(it) }
        options.country?.trim()?.takeIf { it.isNotBlank() }?.let { append("&country=").append(it.uppercase()) }
      }
      val body = withKeyFailover(apiKeys) { apiKey ->
        ResearchHttp.read(
          client,
          Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("X-Subscription-Token", apiKey)
            .build(),
        ) { resp -> ResearchHttp.bodyText(resp) }
      }
      SearchOutcome(BraveSearchParser.parse(body), via = label)
    }
}

internal object BraveSearchParser {
  private val json = Json { ignoreUnknownKeys = true }

  fun parse(body: String): List<WebSearchResult> = runCatching {
    val results = json.parseToJsonElement(body).jsonObject
      .get("web")?.jsonObject?.get("results")?.jsonArray ?: return emptyList()
    results.mapNotNull { el ->
      val o = el.jsonObject
      val title = o["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val url = o["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val date = o["age"]?.jsonPrimitive?.contentOrNull ?: o["page_age"]?.jsonPrimitive?.contentOrNull?.take(10)
      WebSearchResult(title, url, o["description"]?.jsonPrimitive?.contentOrNull ?: "", date)
    }.filter { it.url.startsWith("http") }
  }.getOrDefault(emptyList())
}

internal class TavilyApiBackend(private val apiKeys: List<String>) : SearchBackend {
  override val label = "Tavily Search API"

  override suspend fun fetch(client: OkHttpClient, query: String, count: Int, options: SearchOptions): SearchOutcome =
    withContext(Dispatchers.IO) {
      val payload = buildJsonObject {
        put("query", query)
        put("max_results", count)
        put("search_depth", if (options.deep) "advanced" else "basic")
        put("include_raw_content", options.deep || options.readPages)
        options.freshness?.takeIf { it in setOf("day", "week", "month", "year") }?.let { put("time_range", it) }
      }
      val body = withKeyFailover(apiKeys) { apiKey ->
        ResearchHttp.read(
          client,
          Request.Builder()
            .url("https://api.tavily.com/search")
            .header("Authorization", "Bearer $apiKey")
            .post(payload.toString().toRequestBody("application/json".toMediaTypeOrNull()))
            .build(),
        ) { resp -> ResearchHttp.bodyText(resp) }
      }
      TavilySearchParser.cachePages(body)
      SearchOutcome(TavilySearchParser.parse(body), via = label)
    }
}

internal object TavilySearchParser {
  private val json = Json { ignoreUnknownKeys = true }

  fun cachePages(body: String) {
    runCatching {
      json.parseToJsonElement(body).jsonObject["results"]?.jsonArray?.take(20)?.forEach { entry ->
        val obj = entry.jsonObject
        val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@forEach
        val content = obj["raw_content"]?.jsonPrimitive?.contentOrNull?.take(400_000) ?: return@forEach
        if (ReadableWebPage.problem(content) == null) WebResultCache.putPage(url, content, "Tavily Search API")
      }
    }
  }

  fun parse(body: String): List<WebSearchResult> = runCatching {
    val results = json.parseToJsonElement(body).jsonObject.get("results")?.jsonArray ?: return emptyList()
    results.mapNotNull { el ->
      val o = el.jsonObject
      val title = o["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val url = o["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val date = o["published_date"]?.jsonPrimitive?.contentOrNull?.take(10)
      WebSearchResult(title, url, o["content"]?.jsonPrimitive?.contentOrNull ?: "", date)
    }.filter { it.url.startsWith("http") }
  }.getOrDefault(emptyList())
}

private fun ddgDate(freshness: String?) = when (freshness) { "day" -> "d"; "week" -> "w"; "month" -> "m"; "year" -> "y"; else -> null }
private fun braveDate(freshness: String?) = when (freshness) { "day" -> "pd"; "week" -> "pw"; "month" -> "pm"; "year" -> "py"; else -> null }
private fun googleDate(freshness: String?) = when (freshness) { "day" -> "qdr:d"; "week" -> "qdr:w"; "month" -> "qdr:m"; "year" -> "qdr:y"; else -> null }
