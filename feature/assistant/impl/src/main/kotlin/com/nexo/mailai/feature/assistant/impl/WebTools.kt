package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.SecretRedactor
import com.nexo.mailai.core.common.UntrustedTagWrapper
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.database.UsageStatDao
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.database.WebSearchKeyStore
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SearchKeyCheckResult
import com.nexo.mailai.core.model.SearchKeyPool
import com.nexo.mailai.core.model.WebSearchProviderInfo
import com.nexo.mailai.core.model.WebSourceReceipt
import com.nexo.mailai.feature.assistant.api.WebSearchSettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal data class WebToolResult(
  val ok: Boolean,
  val output: String,
  val sources: List<WebSourceReceipt> = emptyList(),
)

/** Clean unauthenticated Web Search, Web Fetch & Background WebView Reader bundle for MailAI assistant. */
@Singleton
class WebTools @Inject constructor(
  private val okHttpClient: OkHttpClient,
  private val prefsSource: UserPreferencesDataSource,
  private val keyStore: WebSearchKeyStore,
  private val offscreenReader: OffscreenPageReader,
  private val usageStatDao: UsageStatDao,
  private val dispatchers: AppDispatchers,
) : WebSearchSettingsRepository {

  private val keyless = KeylessSearchBackend()

  private val webHttpClient: OkHttpClient by lazy {
    okHttpClient.newBuilder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(25, TimeUnit.SECONDS)
      .build()
  }

  override fun observeProviders(): Flow<List<WebSearchProviderInfo>> =
    combine(prefsSource.preferences, keyStore.observeAllPools()) { prefs, pools ->
      SearchProviders.toPublicCatalog(prefs.disabledSearchProviders, pools)
    }

  override fun observeKeyPools(): Flow<Map<String, SearchKeyPool>> = keyStore.observeAllPools()

  override suspend fun setSearchDepth(depth: SearchDepth) = prefsSource.setSearchDepth(depth)

  override suspend fun setProviderEnabled(providerId: String, enabled: Boolean) =
    prefsSource.setSearchProviderEnabled(providerId, enabled)

  override suspend fun putKeyPool(providerId: String, pool: SearchKeyPool) =
    keyStore.putPool(providerId, pool)

  override suspend fun removeKeys(providerId: String) = keyStore.removePool(providerId)

  override suspend fun testKey(providerId: String, key: String): SearchKeyCheckResult =
    SearchKeyCheck.check(providerId, key, webHttpClient)

  internal suspend fun currentSetup(): SearchSetup {
    val prefs = prefsSource.preferences.first()
    val pools = keyStore.getAllPools()
    return SearchSetup.build(prefs.disabledSearchProviders, pools)
  }

  suspend fun configurationPromptNote(): String {
    val prefs = prefsSource.preferences.first()
    if (prefs.searchDepth == SearchDepth.OFF) {
      return "web_search is OFF; use web_fetch/browser_read only for explicit URLs."
    }
    val setup = currentSetup()
    val ready = setup.apis.mapNotNull { searchBackendFor(it)?.label }
    return when {
      ready.isNotEmpty() -> buildString {
        append("Search: ").append(ready.joinToString(", "))
        if (setup.keyless) append(" + keyless(DDG/Bing/Brave/Google)")
        append(". Default provider=\"auto\", depth=${prefs.searchDepth.name}.")
      }
      setup.keyless ->
        "Search: keyless public engines (DDG/Bing/Brave/Google), depth=${prefs.searchDepth.name}."
      else ->
        "All web_search sources disabled; use web_fetch/browser_read only for explicit URLs."
    }
  }

  /** Searches live web sources, rotates keys, and reads top hits in parallel via BM25 SearchPageReader. */
  internal suspend fun search(
    query: String,
    count: Int? = null,
    provider: String = "auto",
    engine: String = "auto",
    freshness: String? = null,
    language: String? = null,
    country: String? = null,
    readCount: Int? = null,
    depth: SearchDepth = SearchDepth.STANDARD,
    budget: SearchSourceBudget? = null,
  ): WebToolResult {
    val cleanQuery = query.trim()
    if (cleanQuery.isEmpty()) return WebToolResult(true, "Truy vấn tìm kiếm trống.")
    if (depth == SearchDepth.OFF) {
      return WebToolResult(false, "Tìm kiếm web đang tắt (SearchDepth = OFF). Hãy bật lại hoặc yêu cầu người dùng cung cấp URL cho web_fetch.")
    }
    if (budget != null && budget.remaining == 0) {
      return WebToolResult(true, "[Đã đạt giới hạn ${budget.maxSources} nguồn trong lượt này. Hãy đọc các trang đã tìm thấy hoặc tổng hợp câu trả lời.]")
    }

    val reqEngine = engine.trim().lowercase().ifBlank { "auto" }
    if (reqEngine !in setOf("auto", "duckduckgo", "bing", "brave", "google")) {
      return WebToolResult(false, "Engine '$reqEngine' không hợp lệ (hỗ trợ: auto, duckduckgo, bing, brave, google).")
    }
    val reqFreshness = freshness?.trim()?.lowercase()?.takeIf { it.isNotBlank() && it != "any" }
    if (reqFreshness != null && reqFreshness !in setOf("day", "week", "month", "year")) {
      return WebToolResult(false, "Bộ lọc thời gian '$reqFreshness' không hợp lệ (chọn: day, week, month, year).")
    }

    val setup = currentSetup()
    val reqProvider = provider.trim().lowercase().ifBlank { "auto" }
    if (reqProvider != "auto" && reqProvider !in setup.providerIds) {
      return WebToolResult(
        false,
        "Nguồn '$reqProvider' đang tắt hoặc chưa có API key. Khả dụng: auto, ${setup.providerIds.joinToString(", ")}.",
      )
    }

    val batchCount = searchBatchCount(depth, count, budget?.remaining ?: Int.MAX_VALUE)
    val wantedReads = (readCount ?: 4).coerceIn(0, 6)
    val options = SearchOptions(
      engine = reqEngine,
      freshness = reqFreshness,
      language = language?.trim()?.takeIf { it.isNotEmpty() },
      country = country?.trim()?.takeIf { it.isNotEmpty() },
      deep = depth == SearchDepth.DEEP || depth == SearchDepth.DEEP_RESEARCH,
      readPages = wantedReads > 0,
    )

    val wantsKeyless = reqProvider == SearchProviders.KEYLESS || (reqProvider == "auto" && reqEngine != "auto" && setup.keyless)
    val apis = when {
      wantsKeyless -> emptyList()
      reqProvider == "auto" -> setup.apis
      else -> listOfNotNull(setup.config(reqProvider)) + setup.apis.filter { it.provider != reqProvider }
    }
    val useKeyless = setup.keyless && (reqProvider == "auto" || wantsKeyless || apis.isNotEmpty())
    val chain = apis.mapNotNull { cfg -> searchBackendFor(cfg)?.let { cfg to it } }
    if (chain.isEmpty() && !useKeyless) {
      return WebToolResult(false, "Tất cả nguồn tìm kiếm web đang tắt. Hãy bật lại trong Cài đặt -> Tìm kiếm Web.")
    }

    val cacheKey = listOf(
      reqProvider,
      chain.joinToString(",") { it.second.label },
      useKeyless,
      cleanQuery,
      batchCount,
      options.engine,
      options.freshness,
      options.language,
      options.country,
      options.deep,
      options.readPages,
      chain.joinToString(",") { it.first.credentialIdentity() },
    ).joinToString("|")

    var outcome: SearchOutcome? = WebResultCache.getSearch(cacheKey)
    var prefixNote = ""
    val fromCache = outcome != null
    runCatching {
      usageStatDao.increment("web_search_calls")
      if (fromCache) usageStatDao.increment("web_search_cache_hits")
    }

    if (outcome == null) {
      val failures = ArrayList<String>()
      val emptyListProviders = ArrayList<String>()
      for ((_, backend) in chain) {
        try {
          val fetched = backend.fetch(webHttpClient, cleanQuery, batchCount, options)
          if (fetched.results.isEmpty()) {
            emptyListProviders += backend.label
            continue
          }
          outcome = fetched
          WebResultCache.putSearch(cacheKey, fetched)
          break
        } catch (ce: CancellationException) {
          throw ce
        } catch (e: Exception) {
          failures += "${backend.label}: ${SecretRedactor.redact(e.message.orEmpty())}"
        }
      }

      if (outcome == null && useKeyless) {
        if (failures.isNotEmpty() || emptyListProviders.isNotEmpty()) {
          prefixNote = "[Chuyển sang tìm kiếm công khai sau khi thử: ${(failures + emptyListProviders).joinToString("; ")}]\n"
        }
        outcome = try {
          keyless.fetch(webHttpClient, cleanQuery, batchCount, options).also {
            WebResultCache.putSearch(cacheKey, it)
          }
        } catch (ce: CancellationException) {
          throw ce
        } catch (e: Exception) {
          return WebToolResult(
            false,
            prefixNote + "Tìm kiếm thất bại: ${SecretRedactor.redact(e.message ?: "lỗi kết nối")}.",
          )
        }
      } else if (outcome == null) {
        val reason = (failures + emptyListProviders.map { "$it không có kết quả" }).joinToString("; ")
        return WebToolResult(false, "Tìm kiếm thất bại: $reason.")
      }
    }

    val varied = diversifyResults(outcome.results)
    val claimed = if (budget != null) budget.claim(varied.take(batchCount)) else varied.take(batchCount)
    if (claimed.isEmpty()) {
      return WebToolResult(true, prefixNote + "[Không còn nguồn mới trong hạn mức lượt này. Hãy dùng web_fetch đọc các URL đã tìm.]")
    }

    val renderedList = buildString {
      if (prefixNote.isNotEmpty()) append(prefixNote)
      append(WebSearchText.render(claimed, claimed.size))
      outcome.via?.let { append("\n[nguồn: ").append(it).append(']') }
      if (fromCache) append("\n[dùng bộ nhớ đệm phiên]")
    }

    val readPageHelper = SearchPageReader(readPage = { targetUrl ->
      readFastForSearch(targetUrl, setup)
    })

    val passageBlock = if (wantedReads > 0 && claimed.isNotEmpty()) {
      val readOutcome = readPageHelper.read(cleanQuery, claimed, wantedReads, budget)
      if (readOutcome.attempted > 0) {
        buildString {
          append("\n\n")
          if (readOutcome.pages.isEmpty()) {
            append("[Đã thử đọc ${readOutcome.attempted} trang đầu nhưng không trích được đoạn văn phù hợp hoặc bị chặn JS. Dùng web_fetch/browser_read khi cần.]")
          } else {
            append(SearchPassages.render(readOutcome.pages))
            if (readOutcome.unread.isNotEmpty() && readOutcome.loaded < wantedReads) {
              append("\n[Chưa kịp đọc hoặc bị chặn: ${readOutcome.unread.joinToString(", ")}.]")
            }
          }
        }
      } else ""
    } else ""

    val receipts = claimed.take(6).map { res ->
      WebSourceReceipt(
        title = res.title.take(120),
        url = res.url,
        domain = res.url.toHttpUrlOrNull()?.host.orEmpty(),
        snippet = res.snippet.take(180),
        date = res.date,
        via = outcome.via,
      )
    }
    return WebToolResult(
      true,
      UntrustedTagWrapper.wrap(
        "untrusted_web",
        "$renderedList$passageBlock",
        attributes = mapOf("query" to cleanQuery.take(100)),
      ),
      receipts,
    )
  }

  /** Fast HTTP-only page reader (under 5s search budget) checking cache, Reddit JSON, JSON-LD, and HTML text. */
  private suspend fun readFastForSearch(url: String, setup: SearchSetup): String? {
    WebResultCache.getPage(url)?.let { return it }
    return try {
      val payload = ResearchHttp.fetchPublicPage(webHttpClient, url, maxBytes = 2 * 1024 * 1024)
      extractReadableText(payload, setup, allowBrowserFallback = false, rawUrl = url).getOrNull()
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Exception) {
      null
    }
  }

  /** Fetches full readable text of a URL, supporting cache, Tavily Extract, JSON-LD, Reddit JSON, and optional WebView fallback. */
  internal suspend fun fetchPage(
    rawUrl: String,
    maxChars: Int = 20_000,
    budget: SearchSourceBudget? = null,
    autoRenderFallback: Boolean = true,
  ): WebToolResult {
    val cleanUrl = rawUrl.trim()
    val parsed = cleanUrl.toHttpUrlOrNull()
      ?: return WebToolResult(false, "URL không hợp lệ: $cleanUrl")
    if (parsed.scheme !in setOf("http", "https")) {
      return WebToolResult(false, "Chỉ hỗ trợ đọc URL http:// hoặc https://.")
    }
    if (budget != null && !budget.canRead(cleanUrl)) {
      return WebToolResult(true, "[Đã đạt giới hạn đọc ${budget.pagesRead}/${budget.maxReads} trang trong lượt này. Hãy tổng hợp từ dữ liệu đã có.]")
    }

    val cap = maxChars.coerceIn(1_000, 60_000)
    val setup = currentSetup()

    return ResearchHttp.page(cleanUrl) {
      WebResultCache.getPage(cleanUrl)?.let { cached ->
        if (budget != null && !budget.claimRead(cleanUrl)) {
          return@page WebToolResult(true, "[Đã đạt giới hạn đọc trang trong lượt này.]")
        }
        val via = WebResultCache.getPageVia(cleanUrl) ?: "cache"
        val body = cached.take(cap)
        val trunc = if (body.length < cached.length) "\n[đã cắt ở $cap ký tự]" else ""
        val receipt = WebSourceReceipt(parsed.host, cleanUrl, parsed.host, via = via)
        return@page WebToolResult(
          true,
          UntrustedTagWrapper.wrap(
            "untrusted_web",
            "URL: $cleanUrl\n\n$body$trunc",
            attributes = mapOf("url" to cleanUrl, "via" to via),
          ),
          listOf(receipt),
        )
      }

      var extractedText: String? = null
      var sourceVia = "web_fetch"
      var pageTitle = parsed.host

      try {
        val payload = ResearchHttp.fetchPublicPage(webHttpClient, cleanUrl)
        pageTitle = extractTitleIfHtml(payload).ifBlank { parsed.host }
        val res = extractReadableText(payload, setup, allowBrowserFallback = true, rawUrl = cleanUrl)
        extractedText = res.getOrThrow()
      } catch (ce: CancellationException) {
        throw ce
      } catch (renderedNeeded: RenderedPageRequired) {
        // Optional Tavily Extract first if user configured a Tavily key
        val tavilyConfig = setup.config("tavily")
        if (tavilyConfig != null && TavilyPageReader.publicUrl(cleanUrl)) {
          runCatchingCancellable {
            TavilyPageReader.extract(webHttpClient, tavilyConfig, cleanUrl)
          }.onSuccess {
            extractedText = it
            sourceVia = "Tavily Extract"
          }
        }
        if (extractedText == null && autoRenderFallback) {
          runCatchingCancellable {
            offscreenReader.readRenderedPage(cleanUrl, maxChars = 60_000)
          }.onSuccess { rendered ->
            val prob = ReadableWebPage.problem(rendered.text, rendered.title)
            if (rendered.error == null && prob == null && rendered.text.isNotBlank()) {
              extractedText = rendered.text
              pageTitle = rendered.title.ifBlank { pageTitle }
              sourceVia = "browser_read"
            }
          }
        }
        if (extractedText == null) {
          return@page WebToolResult(
            false,
            "${renderedNeeded.message} Gợi ý: gọi trực tiếp công cụ browser_read với url=\"$cleanUrl\".",
          )
        }
      } catch (httpErr: ResearchHttpFailure) {
        val tavilyConfig = setup.config("tavily")
        if (httpErr.status in setOf(401, 403, 429) && tavilyConfig != null && TavilyPageReader.publicUrl(cleanUrl)) {
          runCatchingCancellable {
            TavilyPageReader.extract(webHttpClient, tavilyConfig, cleanUrl, advanced = true)
          }.onSuccess {
            extractedText = it
            sourceVia = "Tavily Extract"
          }
        }
        if (extractedText == null && autoRenderFallback && httpErr.status == 403) {
          runCatchingCancellable {
            offscreenReader.readRenderedPage(cleanUrl, maxChars = 60_000)
          }.onSuccess { rendered ->
            val prob = ReadableWebPage.problem(rendered.text, rendered.title)
            if (rendered.error == null && prob == null && rendered.text.isNotBlank()) {
              extractedText = rendered.text
              pageTitle = rendered.title.ifBlank { pageTitle }
              sourceVia = "browser_read"
            }
          }
        }
        if (extractedText == null) {
          return@page WebToolResult(false, "Không đọc được $cleanUrl: ${SecretRedactor.redact(httpErr.message.orEmpty())}")
        }
      } catch (e: Exception) {
        return@page WebToolResult(false, "Lỗi đọc trang $cleanUrl: ${SecretRedactor.redact(e.message ?: "không xác định")}")
      }

      val finalFull = extractedText.orEmpty()
      if (finalFull.isBlank()) {
        return@page WebToolResult(false, "Trang $cleanUrl không trả về văn bản đọc được.")
      }
      if (budget != null && !budget.claimRead(cleanUrl)) {
        return@page WebToolResult(true, "[Đã đạt giới hạn đọc trang trong lượt này.]")
      }
      WebResultCache.putPage(cleanUrl, finalFull, sourceVia)
      val body = finalFull.take(cap)
      val trunc = if (body.length < finalFull.length) "\n[đã cắt ở $cap ký tự]" else ""
      val receipt = WebSourceReceipt(
        title = pageTitle.take(120),
        url = cleanUrl,
        domain = parsed.host,
        snippet = body.replace(Regex("\\s+"), " ").take(180),
        via = sourceVia,
      )
      WebToolResult(
        true,
        UntrustedTagWrapper.wrap(
          "untrusted_web",
          "URL: $cleanUrl\nTiêu đề: $pageTitle\n\n$body$trunc",
          attributes = mapOf("url" to cleanUrl, "title" to pageTitle.take(120), "via" to sourceVia),
        ),
        listOf(receipt),
      )
    }
  }

  /** Renders JS/SPA page explicitly via background WebView when HTTP fetch hits JS-only shells or anti-bot walls. */
  internal suspend fun browserRead(
    rawUrl: String,
    maxChars: Int = 20_000,
    budget: SearchSourceBudget? = null,
  ): WebToolResult {
    val cleanUrl = rawUrl.trim()
    val parsed = cleanUrl.toHttpUrlOrNull()
      ?: return WebToolResult(false, "URL không hợp lệ: $cleanUrl")
    if (parsed.scheme !in setOf("http", "https")) {
      return WebToolResult(false, "Chỉ hỗ trợ URL http:// hoặc https://.")
    }
    if (budget != null && !budget.canRead(cleanUrl)) {
      return WebToolResult(true, "[Đã đạt giới hạn đọc trang trong lượt này.]")
    }
    val cap = maxChars.coerceIn(1_000, 60_000)

    return try {
      ResearchHttp.page(cleanUrl) {
        ResearchHttp.policy.access(parsed, "rendered-browser") {
          val state = offscreenReader.readRenderedPage(cleanUrl, maxChars = 60_000)
          if (!state.error.isNullOrBlank() && state.text.isBlank()) {
            return@access WebToolResult(false, "browser_read không tải được $cleanUrl: ${state.error}.")
          }
          ReadableWebPage.problem(state.text, state.title)?.let { problem ->
            ReadableWebPage.cooldownStatus(state.text, state.title)?.let { code ->
              ResearchHttp.policy.cooldown(
                parsed,
                code,
                identity = if (code == 429) "" else "rendered-browser",
              )
            }
            return@access WebToolResult(false, problem)
          }
          if (budget != null && !budget.claimRead(cleanUrl)) {
            return@access WebToolResult(true, "[Đã đạt giới hạn đọc trang trong lượt này.]")
          }
          WebResultCache.putPage(state.url, state.text, "browser_read")
          val body = state.text.take(cap)
          val trunc = if (body.length < state.text.length) "\n[đã cắt ở $cap ký tự]" else ""
          val title = state.title.ifBlank { parsed.host }
          val receipt = WebSourceReceipt(
            title = title.take(120),
            url = state.url,
            domain = state.url.toHttpUrlOrNull()?.host ?: parsed.host,
            snippet = body.replace(Regex("\\s+"), " ").take(180),
            via = "browser_read",
          )
          WebToolResult(
            true,
            UntrustedTagWrapper.wrap(
              "untrusted_web",
              "URL: ${state.url}\nTiêu đề: $title\n\n$body$trunc",
              attributes = mapOf("url" to state.url, "title" to title.take(120), "via" to "browser_read"),
            ),
            listOf(receipt),
          )
        }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      WebToolResult(false, "browser_read lỗi: ${SecretRedactor.redact(e.message ?: "không xác định")}")
    }
  }

  private fun extractTitleIfHtml(payload: FetchedHttpPayload): String {
    val sub = payload.contentType?.subtype?.lowercase().orEmpty()
    if (sub.contains("html") || sub.isEmpty()) {
      val html = payload.bodyBytes.toString(payload.contentType?.charset() ?: Charsets.UTF_8)
      return extractHtmlTitle(html)
    }
    return ""
  }

  private fun extractReadableText(
    payload: FetchedHttpPayload,
    setup: SearchSetup,
    allowBrowserFallback: Boolean,
    rawUrl: String,
  ): Result<String> {
    if (HttpBinaryDetector.isBinaryMediaType(payload.contentType)) {
      val mime = payload.contentType?.let { "${it.type}/${it.subtype}" } ?: "binary"
      return Result.failure(IllegalStateException("Nội dung nhị phân ($mime, ${payload.bodyBytes.size} bytes), không thể đọc dạng văn bản."))
    }
    val charset = payload.contentType?.charset() ?: Charsets.UTF_8
    val rawText = payload.bodyBytes.toString(charset)
    val subtype = payload.contentType?.subtype?.lowercase() ?: "html"

    if (subtype.contains("json")) {
      StructuredPageText.reddit(rawText, payload.finalUrl)?.let { return Result.success(it) }
      return Result.success(rawText.take(200_000))
    }

    val title = extractHtmlTitle(rawText)
    val plain = htmlToText(rawText, subtype)
    val structured = StructuredPageText.extract(rawText)
    val bestText = when {
      structured != null && plain.length < 400 -> structured
      structured != null -> "$plain\n\n$structured"
      else -> plain
    }
    val problem = ReadableWebPage.problem(bestText, title)
    if (problem != null) {
      if (allowBrowserFallback) {
        ReadableWebPage.cooldownStatus(bestText, title)?.let { code ->
          payload.finalUrl.toHttpUrlOrNull()?.let { ResearchHttp.policy.cooldown(it, code) }
        }
        return Result.failure(RenderedPageRequired(problem))
      }
      return Result.failure(IllegalStateException(problem))
    }
    WebResultCache.putPage(rawUrl, bestText, "web_fetch")
    return Result.success(bestText)
  }
}
