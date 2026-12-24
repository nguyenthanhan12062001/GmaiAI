package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.SecretRedactor
import com.nexo.mailai.core.model.SearchDepth
import com.nexo.mailai.core.model.SearchKeyEntry
import com.nexo.mailai.core.model.SearchKeyPool
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class WebSearchTest {

  @Test
  fun publicHttpAddressesBlocksPrivateLoopbackAndLinkLocal() {
    assertFalse(PublicHttpAddresses.isPublic(InetAddress.getByName("127.0.0.1")))
    assertFalse(PublicHttpAddresses.isPublic(InetAddress.getByName("10.0.0.5")))
    assertFalse(PublicHttpAddresses.isPublic(InetAddress.getByName("172.16.12.1")))
    assertFalse(PublicHttpAddresses.isPublic(InetAddress.getByName("172.31.255.254")))
    assertFalse(PublicHttpAddresses.isPublic(InetAddress.getByName("192.168.1.1")))
    assertFalse(PublicHttpAddresses.isPublic(InetAddress.getByName("169.254.169.254")))
    assertFalse(PublicHttpAddresses.isPublic(InetAddress.getByName("100.64.0.1")))
    assertFalse(PublicHttpAddresses.isPublic(InetAddress.getByName("::1")))
    assertFalse(PublicHttpAddresses.isPublic(InetAddress.getByName("fc00::1")))
    assertFalse(PublicHttpAddresses.isPublic(InetAddress.getByName("fe80::1")))
    assertTrue(PublicHttpAddresses.isPublic(InetAddress.getByName("1.1.1.1")))
    assertTrue(PublicHttpAddresses.isPublic(InetAddress.getByName("8.8.8.8")))
    assertTrue(PublicHttpAddresses.isPublic(InetAddress.getByName("172.32.0.1")))
    assertTrue(PublicHttpAddresses.isPublic(InetAddress.getByName("2606:4700:4700::1111")))
  }

  @Test
  fun keylessSearchBackendParsesAllFourPublicEngines() {
    val backend = KeylessSearchBackend()

    val ddgHtml = """
      <div class="result">
        <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fkotlinlang.org%2Fdocs%2F&amp;rut=abc">Kotlin Docs</a>
        <a class="result__snippet">Official <b>Kotlin</b> documentation.</a>
      </div>
    """.trimIndent()
    val ddg = backend.parse("duckduckgo", ddgHtml)
    assertEquals(1, ddg.size)
    assertEquals("https://kotlinlang.org/docs/", ddg[0].url)
    assertEquals("Kotlin Docs", ddg[0].title)
    assertEquals("Official Kotlin documentation.", ddg[0].snippet)

    val bingHtml = """
      <li class="b_algo">
        <h2><a href="https://developer.android.com/compose">Jetpack Compose</a></h2>
        <p>Modern toolkit for Android UI.</p>
      </li>
    """.trimIndent()
    val bing = backend.parse("bing", bingHtml)
    assertEquals(1, bing.size)
    assertEquals("https://developer.android.com/compose", bing[0].url)
    assertEquals("Jetpack Compose", bing[0].title)

    val braveHtml = """
      <div id="results">
        <div class="snippet svelte-123">
          <a href="https://square.github.io/okhttp/">OkHttp</a>
          <p class="snippet-description">An HTTP client for Android and Java.</p>
        </div></div>
      </div>
    """.trimIndent()
    val brave = backend.parse("brave", braveHtml)
    assertEquals(1, brave.size)
    assertEquals("https://square.github.io/okhttp/", brave[0].url)

    val googleHtml = """
      <div><a href="/url?q=https%3A%2F%2Fmail.google.com%2Fhelp&sa=U"><h3>Gmail Support</h3></a></div>
    """.trimIndent()
    val google = backend.parse("google", googleHtml)
    assertEquals(1, google.size)
    assertEquals("https://mail.google.com/help", google[0].url)
    assertEquals("Gmail Support", google[0].title)
  }

  @Test
  fun apiSearchParsersExtractResultsDatesAndCachedPages() {
    val brave = BraveSearchParser.parse(
      """{"web":{"results":[{"title":"Brave Result","url":"https://example.org/a","description":"Desc A","age":"2 days ago"}]}}""",
    )
    assertEquals(1, brave.size)
    assertEquals("2 days ago", brave[0].date)

    val tavily = TavilySearchParser.parse(
      """{"results":[{"title":"Tavily Result","url":"https://example.org/b","content":"Body B","published_date":"2026-12-01T10:00:00Z"}]}""",
    )
    assertEquals(1, tavily.size)
    assertEquals("2026-12-01", tavily[0].date)

    val serper = SerperSearchParser.parse(
      """{"organic":[{"title":"Serper","link":"https://example.org/c","snippet":"S","date":"Jan 5, 2026"}]}""",
    )
    assertEquals(1, serper.size)

    val serpapi = SerpApiSearchParser.parse(
      """{"organic_results":[{"title":"SerpApi","link":"https://example.org/d","snippet":"D","date":"2026-01-01"}]}""",
    )
    assertEquals(1, serpapi.size)

    val linkup = LinkupSearchParser.parse(
      """{"results":[{"type":"image","name":"Img","url":"https://img.test/x.png"},{"type":"text","name":"Linkup","url":"https://example.org/e","content":"Text","publishedAt":"2026-02-02"}]}""",
    )
    assertEquals(1, linkup.size)
    assertEquals("Linkup", linkup[0].title)

    val longContent = "Kotlin coroutines allow asynchronous programming. ".repeat(15)
    val exaBody = """{"results":[{"title":"Exa","url":"https://example.org/f","highlights":["First highlight"],"text":"$longContent","publishedDate":"2026-03-03"}]}"""
    val exa = ExaSearchParser.parse(exaBody)
    assertEquals("First highlight", exa[0].snippet)
    assertTrue(ExaSearchParser.pages(exaBody).containsKey("https://example.org/f"))

    val keenable = KeenableSearchParser.parse(
      """{"results":[{"title":"Keenable","url":"https://example.org/g","snippet":"K","published_at":"2026-04-04"}]}""",
    )
    assertEquals(1, keenable.size)

    val langBody = """{"code":429,"data":{"webPages":{"value":[{"name":"LS","url":"https://example.org/h","snippet":"L","datePublished":"2026-05-05"}]}}}"""
    assertEquals(429, LangSearchParser.status(langBody))
    assertEquals(1, LangSearchParser.parse(langBody).size)

    val jinaBody = """{"code":200,"data":[{"title":"Jina","url":"https://example.org/i","description":"J","content":"$longContent"}]}"""
    assertNull(JinaSearchParser.status(jinaBody))
    assertEquals(1, JinaSearchParser.parse(jinaBody).size)
    assertTrue(JinaSearchParser.pages(jinaBody).containsKey("https://example.org/i"))

    val firecrawl = FirecrawlSearchParser.parse(
      """{"data":{"web":[{"title":"FC","url":"https://example.org/j","description":"F"}]}}""",
    )
    assertEquals(1, firecrawl.size)

    val marginalia = MarginaliaSearchParser.parse(
      """{"results":[{"title":"Blog","url":"https://blog.example.org/post","description":"Indie essay"}]}""",
    )
    assertEquals(1, marginalia.size)
  }

  @Test
  fun searchPassagesBm25RanksMultiPageBalancedResultsAndRoundTripsSources() {
    val pages = listOf(
      WebSearchResult("Alpha Guide", "https://alpha.example.com/1", "") to
        "Gradle incremental compilation caches Kotlin tasks across builds and speeds up multi-module projects significantly.\n\n" +
        "Jetpack Compose preview annotations let developers inspect UI states quickly without deploying an APK every time.",
      WebSearchResult("Beta Guide", "https://beta.example.com/2", "") to
        "Room migrations preserve user records using explicit SQL ALTER TABLE statements instead of destructive fallback.\n\n" +
        "Gradle KSP processes Hilt and Room annotations faster than legacy KAPT processors in Kotlin projects.",
    )
    val ranked = SearchPassages.rank("Gradle Kotlin compilation", pages, maxPassages = 4, perPage = 2)
    assertEquals(2, ranked.size)
    val rendered = SearchPassages.render(ranked)
    val parsedSources = SearchPassages.readSources(rendered)
    assertEquals(2, parsedSources.size)
    assertEquals("https://alpha.example.com/1", parsedSources[0].url)
    assertEquals("https://beta.example.com/2", parsedSources[1].url)
  }

  @Test
  fun structuredPageTextExtractsJsonLdAndRedditJson() {
    val articleBody = "This long-form engineering article explains how DNS pinning prevents SSRF rebinding attacks across HTTP redirects. ".repeat(3)
    val html = """
      <html><head>
      <script type="application/ld+json">
      {"@type":"NewsArticle","headline":"Preventing SSRF","author":{"name":"An Nguyen"},"articleBody":"$articleBody"}
      </script>
      </head><body><noscript>Enable JavaScript</noscript></body></html>
    """.trimIndent()
    val extracted = StructuredPageText.extract(html)
    assertNotNull(extracted)
    assertTrue(extracted!!.contains("Preventing SSRF"))
    assertTrue(extracted.contains("An Nguyen"))

    val redditJson = """
      [
        {"kind":"Listing","data":{"children":[{"kind":"t3","data":{"title":"Best Kotlin HTTP Patterns","author":"dev1","selftext":"Always validate resolved IPs before opening sockets across redirects."}}]}},
        {"kind":"Listing","data":{"children":[{"kind":"t1","data":{"author":"dev2","body":"Also enforce manual redirect hops and clear credentials."}}]}}
      ]
    """.trimIndent()
    val reddit = StructuredPageText.reddit(redditJson, "https://www.reddit.com/r/Kotlin/comments/abc/best.json")
    assertNotNull(reddit)
    assertTrue(reddit!!.contains("Best Kotlin HTTP Patterns"))
    assertTrue(reddit.contains("Bình luận 1 (dev2)"))
    assertNull(StructuredPageText.reddit(redditJson, "https://notreddit.example.com/a.json"))
  }

  @Test
  fun readableWebPageDetectsInterstitialsWithoutFalsePositivesOnTechDocs() {
    assertEquals(403, ReadableWebPage.cooldownStatus("Just a moment...", "Attention Required! | Cloudflare"))
    assertEquals(429, ReadableWebPage.cooldownStatus("429 Too Many Requests from your network", "Too Many Requests"))
    assertNotNull(ReadableWebPage.problem("Please enable JavaScript to continue.", "Example"))
    assertNotNull(ReadableWebPage.problem("Loading...", "App"))

    // Long technical guide discussing HTTP 403 and 429 must NOT trigger false block!
    val realDoc = "# Handling HTTP Status Codes\n" +
      "When your API returns HTTP 403 Forbidden or 429 Too Many Requests, inspect Retry-After headers and apply exponential backoff. ".repeat(35)
    assertNull(ReadableWebPage.cooldownStatus(realDoc, "Handling HTTP Status Codes"))
    assertNull(ReadableWebPage.problem(realDoc, "Handling HTTP Status Codes"))
  }

  @Test
  fun researchRequestPolicyEnforcesCooldownAndRetryAfterParsing() = runTest {
    var nowMs = 1_000L
    val policy = ResearchRequestPolicy(
      spacingMs = 500L,
      clock = { nowMs },
      wallClock = { 1_700_000_000_000L },
      pause = { ms -> nowMs += ms },
    )
    assertEquals(15_000L, ResearchRequestPolicy.retryAfterMillis("15", 1_700_000_000_000L))
    assertNotNull(ResearchRequestPolicy.retryAfterMillis("Mon, 21 Oct 2030 07:28:00 GMT", 1_700_000_000_000L))

    val target = "https://api.example.com/v1/search".toHttpUrl()
    policy.cooldown(target, status = 429, retryAfter = "5", identity = "k1")
    val thrown = runCatching {
      policy.access(target, identity = "k1") { "ok" }
    }.exceptionOrNull()
    assertTrue(thrown is ResearchHttpFailure)
    assertEquals(429, (thrown as ResearchHttpFailure).status)
  }

  @Test
  fun urlCanonicalizationDiversificationBudgetAndSecretRedactionWork() {
    val clean = canonicalResultUrl("https://example.com/post/?utm_source=x&fbclid=y&id=42#section")
    assertEquals("https://example.com/post/?id=42", clean)
    assertEquals("https://example.com/post", canonicalResultUrl("https://example.com/post/?utm_source=x"))

    val varied = diversifyResults(
      listOf(
        WebSearchResult("1", "https://a.com/1", ""),
        WebSearchResult("2", "https://a.com/2", ""),
        WebSearchResult("3", "https://a.com/3", ""),
        WebSearchResult("4", "https://a.com/4", ""),
        WebSearchResult("5", "https://b.com/1", ""),
      ),
      maxPerHost = 2,
    )
    assertEquals(3, varied.size)

    val budget = SearchSourceBudget(maxSources = 3, maxReads = 2, minReads = 1)
    assertEquals(3, budget.remaining)
    val claimed = budget.claim(varied)
    assertEquals(3, claimed.size)
    assertEquals(0, budget.remaining)
    assertTrue(budget.claimRead("https://a.com/1"))
    assertTrue(budget.claimRead("https://a.com/1?utm_medium=test")) // duplicate canonical URL counts once
    assertTrue(budget.claimRead("https://b.com/1"))
    assertFalse(budget.claimRead("https://c.com/1"))

    val leaked = "Authorization: Bearer tvly-dev-abc123456789012345 X-Subscription-Token: BSASecretToken123456 https://serpapi.com/search.json?api_key=my_secret_9876"
    val redacted = SecretRedactor.redact(leaked)
    assertFalse(redacted.contains("tvly-dev-abc"))
    assertFalse(redacted.contains("BSASecretToken"))
    assertFalse(redacted.contains("my_secret_9876"))

    val setup = SearchSetup.build(
      disabledProviders = emptySet(),
      pools = mapOf(
        "tavily" to SearchKeyPool(
          entries = listOf(SearchKeyEntry("k1", "Primary", "tvly-key-12345", enabled = true)),
        ),
      ),
    )
    assertNotNull(setup.config("tavily"))
    assertNotNull(setup.config("marginalia")) // fallback "public" key
    assertTrue(setup.keyless)
    assertEquals(20, searchBatchCount(SearchDepth.DEEP, null, 30))
  }
}
