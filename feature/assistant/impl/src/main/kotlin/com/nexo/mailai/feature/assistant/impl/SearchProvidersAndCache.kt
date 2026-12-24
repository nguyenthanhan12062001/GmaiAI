package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SearchKeyPool
import com.nexo.mailai.core.model.SearchProviderKind
import com.nexo.mailai.core.model.WebSearchProviderInfo
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class WebSearchResult(
  val title: String,
  val url: String,
  val snippet: String,
  val date: String? = null,
)

internal data class SearchOutcome(val results: List<WebSearchResult>, val via: String?)

internal data class SearchOptions(
  val engine: String = "auto",
  val freshness: String? = null,
  val language: String? = null,
  val country: String? = null,
  val deep: Boolean = false,
  val readPages: Boolean = false,
)

/**
 * Redacts API keys from toString() so no key is ever printed in logs or exception messages.
 */
internal data class SearchApiConfig(
  val provider: String,
  val apiKey: String,
  val fallbackKeys: List<String> = emptyList(),
) {
  val keys: List<String> get() = (listOf(apiKey) + fallbackKeys).filter { it.isNotBlank() }.distinct()

  fun credentialIdentity(): String = ResearchHttp.credentialIdentity(keys.sorted().joinToString("\n"))

  override fun toString(): String =
    "SearchApiConfig(provider=$provider, apiKey=${if (apiKey.isEmpty()) "<unset>" else "<redacted>"}, keys=${keys.size})"
}

internal object SearchProviders {
  data class Info(
    val id: String,
    val name: String,
    val kind: SearchProviderKind,
    val keyUrl: String,
    val strength: String,
    val sharedKey: String? = null,
  )

  const val KEYLESS = "keyless"
  const val KEYLESS_STRENGTH =
    "tìm kiếm công khai DuckDuckGo, Bing, Brave và Google không cần API key; miễn phí nhưng có thể chậm hơn"

  val apis: List<Info> = listOf(
    Info("brave", "Brave Search", SearchProviderKind.ENGINE, "https://brave.com/search/api/",
      "chỉ mục web độc lập; kết quả tổng hợp tốt, hỗ trợ lọc thời gian"),
    Info("tavily", "Tavily", SearchProviderKind.AI, "https://app.tavily.com/home",
      "tìm kiếm tối ưu cho AI kèm trích xuất toàn trang sạch"),
    Info("serper", "Serper", SearchProviderKind.ENGINE, "https://serper.dev/api-keys",
      "kết quả Google chính xác cho tên riêng, sản phẩm và địa phương"),
    Info("linkup", "Linkup", SearchProviderKind.AI, "https://app.linkup.so/api-keys",
      "tìm kiếm AI kèm ngữ cảnh cho câu hỏi thực tế"),
    Info("exa", "Exa", SearchProviderKind.AI, "https://dashboard.exa.ai/api-keys",
      "tìm kiếm theo ngữ nghĩa, mạnh cho nghiên cứu, bài viết chuyên sâu"),
    Info("jina", "Jina Search", SearchProviderKind.AI, "https://jina.ai/api-dashboard/key-manager",
      "trả về sẵn nội dung trang đầy đủ cho các kết quả"),
    Info("keenable", "Keenable", SearchProviderKind.AI, "https://app.keenable.ai/console/api-keys",
      "tìm theo ngữ nghĩa và đoạn trích phù hợp câu hỏi"),
    Info("langsearch", "LangSearch", SearchProviderKind.AI, "https://langsearch.com/api-keys",
      "tìm kiếm web AI miễn phí bổ sung nguồn độc lập"),
    Info("serpapi", "SerpApi", SearchProviderKind.ENGINE, "https://serpapi.com/manage-api-key",
      "kết quả Google kèm ngày đăng"),
    Info("firecrawl", "Firecrawl", SearchProviderKind.AI, "https://www.firecrawl.dev/app/api-keys",
      "tìm kiếm web từ nền tảng cào dữ liệu chuyên sâu"),
    Info("marginalia", "Marginalia", SearchProviderKind.FREE, "https://about.marginalia-search.com/article/api/",
      "chỉ mục độc lập cho blog, tiểu luận và trang phi thương mại", sharedKey = "public"),
  )

  val apiIds: List<String> = apis.map { it.id }
  val ids: List<String> = listOf(KEYLESS) + apiIds

  fun info(id: String?): Info? {
    val clean = id?.trim()?.lowercase() ?: return null
    return apis.firstOrNull { it.id == clean }
  }

  fun name(id: String?): String? = info(id)?.name

  fun toPublicCatalog(
    disabledProviders: Set<String>,
    pools: Map<String, SearchKeyPool>,
  ): List<WebSearchProviderInfo> = apis.map { info ->
    val pool = pools[info.id] ?: SearchKeyPool()
    val enabled = info.id !in disabledProviders
    val activeKeys = pool.entries.count { it.enabled && it.key.isNotBlank() }
    val ready = enabled && (activeKeys > 0 || info.sharedKey != null)
    WebSearchProviderInfo(
      id = info.id,
      name = info.name,
      kind = info.kind,
      keyUrl = info.keyUrl,
      strength = info.strength,
      sharedKey = info.sharedKey,
      enabled = enabled,
      activeKeyCount = activeKeys,
      totalKeyCount = pool.entries.size,
      isReady = ready,
    )
  }
}

internal data class SearchSetup(
  val apis: List<SearchApiConfig> = emptyList(),
  val keyless: Boolean = true,
) {
  fun config(provider: String): SearchApiConfig? = apis.firstOrNull { it.provider == provider }

  val providerIds: List<String>
    get() = apis.map { it.provider } + if (keyless) listOf(SearchProviders.KEYLESS) else emptyList()

  companion object {
    fun build(
      disabledProviders: Set<String>,
      pools: Map<String, SearchKeyPool>,
      nowMs: Long = System.currentTimeMillis(),
    ): SearchSetup {
      val configs = SearchProviders.apis.mapNotNull { info ->
        if (info.id in disabledProviders) return@mapNotNull null
        val pool = pools[info.id]
        val activeEntries = pool?.entries.orEmpty().filter { entry ->
          entry.enabled && entry.key.isNotBlank() && entry.cooldownUntilMs <= nowMs
        }
        val orderedKeys = if (activeEntries.isNotEmpty()) {
          val start = (pool?.nextIndex ?: 0).mod(activeEntries.size)
          (activeEntries.drop(start) + activeEntries.take(start)).map { it.key.trim() }
        } else if (info.sharedKey != null) {
          listOf(info.sharedKey)
        } else {
          emptyList()
        }
        if (orderedKeys.isEmpty()) null
        else SearchApiConfig(info.id, orderedKeys.first(), orderedKeys.drop(1))
      }
      return SearchSetup(
        apis = configs,
        keyless = SearchProviders.KEYLESS !in disabledProviders,
      )
    }
  }
}

internal fun canonicalResultUrl(raw: String): String {
  val trimmed = raw.trim()
  if (trimmed.isEmpty()) return ""
  val parsed = runCatching { trimmed.toHttpUrlOrNull() }.getOrNull()
    ?: return trimmed.trimEnd('/').lowercase()
  val builder = parsed.newBuilder().fragment(null)
  TRACKING_PARAMS.forEach { builder.removeAllQueryParameters(it) }
  return builder.build().toString().trimEnd('/')
}

private val TRACKING_PARAMS = setOf(
  "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
  "fbclid", "gclid", "mc_cid", "mc_eid", "ref", "source",
)

internal object WebResultCache {
  private data class Timed<T>(val value: T, val at: Long)
  private data class Page(val text: String, val via: String?)

  private const val SEARCH_TTL_MS = 10 * 60_000L
  private const val PAGE_TTL_MS = 15 * 60_000L
  private const val MAX_SEARCHES = 24
  private const val MAX_PAGES = 24
  private const val MAX_PAGE_CHARS = 400_000

  private val lock = Any()
  private val searches = object : LinkedHashMap<String, Timed<SearchOutcome>>(16, .75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Timed<SearchOutcome>>) = size > MAX_SEARCHES
  }
  private val pages = object : LinkedHashMap<String, Timed<Page>>(16, .75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Timed<Page>>) = size > MAX_PAGES
  }

  fun getSearch(key: String): SearchOutcome? = synchronized(lock) {
    val hit = searches[key] ?: return null
    if (System.currentTimeMillis() - hit.at > SEARCH_TTL_MS) {
      searches.remove(key)
      null
    } else hit.value
  }

  fun putSearch(key: String, outcome: SearchOutcome) = synchronized(lock) {
    if (outcome.results.isNotEmpty()) searches[key] = Timed(outcome, System.currentTimeMillis())
  }

  fun getPage(url: String): String? = synchronized(lock) {
    val key = canonicalResultUrl(url)
    val hit = pages[key] ?: return null
    if (System.currentTimeMillis() - hit.at > PAGE_TTL_MS) {
      pages.remove(key)
      null
    } else hit.value.text
  }

  fun putPage(url: String, text: String, via: String? = null) = synchronized(lock) {
    pages[canonicalResultUrl(url)] = Timed(Page(text.take(MAX_PAGE_CHARS), via), System.currentTimeMillis())
  }

  fun getPageVia(url: String): String? = synchronized(lock) { pages[canonicalResultUrl(url)]?.value?.via }

  fun clear() = synchronized(lock) {
    searches.clear()
    pages.clear()
  }
}

internal fun searchBatchCount(depth: SearchDepth?, rawCount: Int?, remaining: Int): Int {
  val maxPerCall = if (depth != null) 20 else 15
  val requested = when (depth) {
    SearchDepth.DEEP,
    SearchDepth.DEEP_RESEARCH -> (rawCount ?: 20).coerceAtLeast(20)
    else -> rawCount ?: 8
  }
  return requested.coerceIn(1, maxPerCall).coerceAtMost(remaining)
}

internal fun researchReadLimit(depth: SearchDepth?): Int? = when (depth) {
  SearchDepth.DEEP -> 10
  SearchDepth.DEEP_RESEARCH -> 20
  else -> null
}

internal fun researchReadMinimum(depth: SearchDepth?): Int = when (depth) {
  SearchDepth.DEEP -> 2
  SearchDepth.DEEP_RESEARCH -> 4
  else -> 0
}

internal fun diversifyResults(results: List<WebSearchResult>, maxPerHost: Int = 3): List<WebSearchResult> {
  if (maxPerHost <= 0) return results
  val perHost = HashMap<String, Int>()
  return results.filter { result ->
    val host = runCatching { result.url.toHttpUrlOrNull()?.host }.getOrNull() ?: return@filter false
    val seen = perHost[host] ?: 0
    if (seen >= maxPerHost) return@filter false
    perHost[host] = seen + 1
    true
  }
}

internal class SearchSourceBudget(
  val maxSources: Int,
  val maxReads: Int? = null,
  val minReads: Int = 0,
) {
  private val seen = LinkedHashSet<String>()
  private var reads = 0
  private val readUrls = HashSet<String>()
  private val lock = Any()

  val used: Int get() = synchronized(lock) { seen.size }
  val remaining: Int get() = (maxSources - used).coerceAtLeast(0)
  val pagesRead: Int get() = synchronized(lock) { reads }

  fun canRead(url: String? = null): Boolean = synchronized(lock) {
    url?.let(::canonicalResultUrl) in readUrls || maxReads == null || reads < maxReads
  }

  fun claimRead(url: String? = null): Boolean = synchronized(lock) {
    val key = url?.let(::canonicalResultUrl)
    if (key != null && key in readUrls) return true
    if (maxReads != null && reads >= maxReads) return false
    reads++
    if (key != null) readUrls += key
    true
  }

  fun claim(results: List<WebSearchResult>): List<WebSearchResult> = synchronized(lock) {
    if (seen.size >= maxSources) return emptyList()
    val room = maxSources - seen.size
    val out = ArrayList<WebSearchResult>(minOf(room, results.size))
    for (result in results) {
      if (out.size >= room) break
      val key = canonicalResultUrl(result.url)
      if (key.isEmpty() || !seen.add(key)) continue
      out += result
    }
    out
  }
}

internal object WebSearchText {
  fun render(results: List<WebSearchResult>, count: Int): String {
    val seen = HashSet<String>()
    return results
      .filter { seen.add(canonicalResultUrl(it.url)) }
      .take(count)
      .mapIndexed { index, result ->
        buildString {
          append(index + 1).append(". ").append(result.title).append('\n')
          append("   ").append(result.url).append('\n')
          append("   ")
          result.date?.takeIf { it.isNotBlank() }?.let { append('[').append(it).append("] ") }
          append(result.snippet)
        }
      }
      .joinToString("\n")
  }
}
