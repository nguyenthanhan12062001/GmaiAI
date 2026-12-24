package com.nexo.mailai.feature.assistant.impl

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

internal class RenderedPageRequired(message: String) : Exception(message)
internal class TavilyPageUnavailable(message: String) : IOException(message)

/** Rejects interstitials, Captcha walls, and JS-only shells without misclassifying real articles. */
internal object ReadableWebPage {
  fun cooldownStatus(text: String, title: String = ""): Int? {
    val clean = text.trim()
    val heading = title.trim().lowercase()
    val lead = clean.take(600).lowercase()
    val blockedTitle = heading in setOf(
      "access denied",
      "403 forbidden",
      "too many requests",
      "just a moment...",
      "attention required! | cloudflare",
      "log in - reddit",
      "sign in - reddit",
    )
    val blockedLead = Regex(
      "^(?:403 forbidden|429 too many requests|access denied|you(?:’|')ve been blocked by network security|whoa there, pardner|verify (?:you are|you're|that you are) human|checking your browser|just a moment\\.{0,3})(?:\\b|\\s|$)",
    ).containsMatchIn(lead)
    val redditWall = clean.length < 5000 &&
      lead.contains("blocked by network security") &&
      (lead.contains("log in") || lead.contains("developer token"))
    if (blockedTitle || (clean.length < 4000 && blockedLead) || redditWall) {
      return if (lead.contains("too many requests") || heading.contains("too many requests")) 429 else 403
    }
    if (clean.length < 1200 &&
      Regex("(?i)^(?:please )?(?:log in|sign in) to (?:continue|view this|read this)").containsMatchIn(clean)
    ) {
      return 403
    }
    return null
  }

  fun problem(text: String, title: String = ""): String? {
    val clean = text.trim()
    val normalized = clean.lowercase().replace(Regex("\\s+"), " ").trim()
    if (normalized in setOf(
        "loading", "loading...", "loading…",
        "please wait", "please wait...", "please wait…",
        "something went wrong", "something went wrong.",
        "this page is not available", "page not found", "404 not found",
      )
    ) {
      return "Trang chỉ trả về màn hình chờ hoặc lỗi, chưa có nội dung bài viết. Hãy thử browser_read hoặc nguồn khác."
    }
    if (clean.isEmpty()) {
      return "Trang không có nội dung văn bản đọc được. Hãy thử browser_read nếu trang dùng JavaScript."
    }
    if (cooldownStatus(clean, title) != null) {
      return "Trang trả về màn hình kiểm tra bot/truy cập (403/429). Hãy thử browser_read, Tavily Extract (nếu đã cấu hình) hoặc chọn nguồn khác."
    }
    if (clean.length < 1200 &&
      Regex("(?i)^(?:please |you (?:must|need to) )?enable javascript").containsMatchIn(clean)
    ) {
      return "Trang yêu cầu bật JavaScript mới hiển thị nội dung. Hãy gọi browser_read."
    }
    return null
  }
}

private val stripNoiseBlocks = Regex(
  "(?is)<(script|style|noscript|svg|template|nav|footer|aside|iframe)[^>]*>.*?</\\1>",
)
private val stripComments = Regex("(?is)<!--.*?-->")
private val titleRegex = Regex("(?is)<title[^>]*>(.*?)</title>")
private val headingRegex = Regex("(?is)<h([1-4])[^>]*>(.*?)</h\\1>")
private val blockEndRegex = Regex("(?is)</(p|div|li|tr|section|article|blockquote|pre|h[1-6])>|<br\\s*/?>")
private val listItemStartRegex = Regex("(?is)<li[^>]*>")
private val tagRegex = Regex("(?is)<[^>]+>")
private val multiSpace = Regex("[ \\t\\x0B\\f\\r]+")
private val multiNewlines = Regex("\\n{3,}")

internal fun extractHtmlTitle(html: String): String {
  val raw = titleRegex.find(html)?.groupValues?.get(1).orEmpty()
  return decodeHtmlEntities(tagRegex.replace(raw, "")).replace(Regex("\\s+"), " ").trim()
}

internal fun htmlToText(rawHtml: String, subtype: String = "html"): String {
  if (rawHtml.isBlank()) return ""
  if (subtype.equals("plain", ignoreCase = true) || subtype.equals("markdown", ignoreCase = true)) {
    return rawHtml.trim()
  }
  var cleaned = stripComments.replace(rawHtml, " ")
  cleaned = stripNoiseBlocks.replace(cleaned, "\n")
  cleaned = headingRegex.replace(cleaned) { m ->
    val level = m.groupValues[1].toIntOrNull()?.coerceIn(1, 4) ?: 2
    val text = tagRegex.replace(m.groupValues[2], "").replace(Regex("\\s+"), " ").trim()
    if (text.isEmpty()) "\n" else "\n${"#".repeat(level)} $text\n"
  }
  cleaned = listItemStartRegex.replace(cleaned, "\n• ")
  cleaned = blockEndRegex.replace(cleaned, "\n")
  cleaned = tagRegex.replace(cleaned, " ")
  cleaned = decodeHtmlEntities(cleaned)
  val lines = cleaned.lines()
    .map { multiSpace.replace(it, " ").trim() }
    .filter { it.isNotEmpty() }
  return multiNewlines.replace(lines.joinToString("\n"), "\n\n").trim()
}

private fun decodeHtmlEntities(input: String): String {
  val basic = input
    .replace("&nbsp;", " ")
    .replace("&amp;", "&")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&#x27;", "'")
    .replace("&rsquo;", "’")
    .replace("&lsquo;", "‘")
    .replace("&rdquo;", "”")
    .replace("&ldquo;", "“")
    .replace("&mdash;", "—")
    .replace("&ndash;", "–")
    .replace("&hellip;", "…")
  return Regex("&#(x?[0-9a-fA-F]+);").replace(basic) { match ->
    val token = match.groupValues[1]
    val codePoint = if (token.startsWith("x", ignoreCase = true)) {
      token.drop(1).toIntOrNull(16)
    } else {
      token.toIntOrNull()
    }
    if (codePoint != null && codePoint in 32..0x10FFFF) {
      String(Character.toChars(codePoint))
    } else {
      match.value
    }
  }
}

/** Extracts declarative JSON-LD article/discussion content and public Reddit JSON without evaluating page JS. */
internal object StructuredPageText {
  private val scripts = Regex("<script\\b([^>]*)>(.*?)</script\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
  private val ldType = Regex("\\btype\\s*=\\s*[\"']application/ld\\+json[\"']", RegexOption.IGNORE_CASE)
  private val schemaTypes = setOf(
    "Article", "NewsArticle", "BlogPosting", "DiscussionForumPosting",
    "SocialMediaPosting", "Comment", "Question", "Answer",
  )
  private val json = Json { ignoreUnknownKeys = true; isLenient = true }
  private const val LIMIT = 200_000

  fun extract(html: String): String? {
    val sections = linkedSetOf<String>()
    var visited = 0
    var substantive = 0
    fun clean(value: String): String = htmlToText(value, "html").trim().take(24_000)
    fun text(o: JsonObject, key: String): String = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
    fun walk(element: JsonElement?, depth: Int) {
      if (element == null || depth > 10 || ++visited > 400 || sections.sumOf { it.length } >= LIMIT) return
      when (element) {
        is JsonArray -> element.take(80).forEach { walk(it, depth + 1) }
        is JsonObject -> {
          val types = when (val type = element["@type"]) {
            is JsonArray -> type.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> listOf(type.content)
            else -> emptyList()
          }.map { it.substringAfterLast('/').substringAfterLast('#') }
          if (types.any { it in schemaTypes }) {
            val body = clean(text(element, "articleBody").ifBlank { text(element, "text") })
            val title = clean(text(element, "headline").ifBlank { text(element, "name") })
            val author = when (val a = element["author"]) {
              is JsonObject -> clean(text(a, "name"))
              is JsonPrimitive -> clean(a.content)
              else -> ""
            }
            if (body.isNotBlank() && body !in setOf("[deleted]", "[removed]")) {
              substantive += body.length
              sections += listOf(
                title,
                author.takeIf { it.isNotBlank() }?.let { "Tác giả: $it" }.orEmpty(),
                body,
              ).filter(String::isNotBlank).joinToString("\n")
            }
          }
          for (key in listOf("@graph", "mainEntity", "mainEntityOfPage", "comment", "acceptedAnswer", "suggestedAnswer", "hasPart")) {
            walk(element[key], depth + 1)
          }
        }
        else -> Unit
      }
    }
    scripts.findAll(html).take(24).filter { ldType.containsMatchIn(it.groupValues[1]) }.forEach { script ->
      val raw = script.groupValues[2].trim().takeIf { it.length <= 512_000 } ?: return@forEach
      runCatching { json.parseToJsonElement(raw) }.getOrNull()?.let { walk(it, 0) }
    }
    if (substantive < 80 || sections.isEmpty()) return null
    return "[Nội dung có cấu trúc từ JSON-LD của trang]\n" + sections.joinToString("\n\n").take(LIMIT)
  }

  fun reddit(raw: String, url: String): String? {
    val host = url.toHttpUrlOrNull()?.host ?: return null
    if (host != "reddit.com" && !host.endsWith(".reddit.com")) return null
    val root = runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonArray ?: return null
    val out = StringBuilder()
    var post = false
    var comments = 0
    var visited = 0
    fun field(o: JsonObject, key: String) = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
    fun walk(element: JsonElement?, depth: Int) {
      if (element == null || depth > 12 || ++visited > 600 || out.length >= LIMIT) return
      when (element) {
        is JsonArray -> element.take(100).forEach { walk(it, depth + 1) }
        is JsonObject -> {
          val kind = field(element, "kind")
          val data = element["data"] as? JsonObject ?: return
          when (kind) {
            "Listing" -> walk(data["children"], depth + 1)
            "t3" -> {
              val title = field(data, "title").trim()
              if (title.isNotBlank()) {
                post = true
                out.append("Bài đăng: ").append(title.take(1000)).append('\n')
                field(data, "author").takeIf { it.isNotBlank() }?.let { out.append("Tác giả: ").append(it.take(100)).append('\n') }
                val body = field(data, "selftext").trim()
                if (body !in setOf("[removed]", "[deleted]")) out.append(body.take(40_000)).append("\n\n")
              }
            }
            "t1" -> {
              val body = field(data, "body").trim()
              if (comments < 60 && body.isNotBlank() && body !in setOf("[removed]", "[deleted]")) {
                comments++
                out.append("Bình luận $comments (${field(data, "author").take(100)}):\n")
                  .append(body.take(12_000)).append("\n\n")
              }
              if (comments < 60) walk(data["replies"], depth + 1)
            }
          }
        }
        else -> Unit
      }
    }
    walk(root, 0)
    if (!post || out.length < 50) return null
    return "[Bài viết Reddit và $comments bình luận]\n" + out.toString().take(LIMIT).trim()
  }
}

/** Optional Tavily Extract fallback when Tavily API key is configured, skipping private/authenticated URLs. */
internal object TavilyPageReader {
  private val json = Json { ignoreUnknownKeys = true; isLenient = true }
  private val failures = object : LinkedHashMap<String, Pair<Long, String>>(16, .75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, String>>) = size > 64
  }

  fun publicUrl(raw: String): Boolean {
    val url = raw.toHttpUrlOrNull() ?: return false
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return false
    if (url.queryParameterNames.any {
        it.lowercase() in setOf("token", "access_token", "api_key", "apikey", "password", "signature", "sig", "auth") ||
          it.startsWith("X-Amz-", ignoreCase = true)
      }
    ) {
      return false
    }
    val host = url.host.lowercase()
    if (host in setOf("localhost", "appassets.androidplatform.net") ||
      listOf(".localhost", ".local", ".internal", ".test", ".lan").any(host::endsWith)
    ) {
      return false
    }
    if (':' in host) return false
    val octets = host.split('.').mapNotNull { it.toIntOrNull() }
    if (octets.size == 4) {
      return octets[0] !in setOf(0, 10, 127, 169, 192) &&
        !(octets[0] == 172 && octets[1] in 16..31) &&
        octets[0] < 224
    }
    return host.contains('.')
  }

  suspend fun extract(
    client: OkHttpClient,
    config: SearchApiConfig,
    url: String,
    advanced: Boolean = false,
  ): String {
    val cacheKey = config.credentialIdentity() + ":" + canonicalResultUrl(url)
    synchronized(failures) { failures[cacheKey] }?.takeIf { System.currentTimeMillis() - it.first < 60_000L }?.let {
      throw TavilyPageUnavailable(it.second)
    }
    val payload = buildJsonObject {
      put("urls", url)
      put("extract_depth", if (advanced) "advanced" else "basic")
      put("format", "text")
      put("include_images", false)
      put("timeout", 20)
    }
    val body = withKeyFailover(config.keys) { apiKey ->
      val request = Request.Builder()
        .url("https://api.tavily.com/extract")
        .header("Authorization", "Bearer $apiKey")
        .post(payload.toString().toRequestBody("application/json".toMediaType()))
        .build()
      ResearchHttp.read(client, request) { ResearchHttp.bodyText(it) }
    }
    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
      ?: throw TavilyPageUnavailable("Tavily Extract trả về phản hồi không hợp lệ.")
    val rows = (obj["results"] as? JsonArray).orEmpty()
    val row = rows.firstOrNull { entry ->
      canonicalResultUrl(entry.jsonObject["url"]?.jsonPrimitive?.contentOrNull.orEmpty()) == canonicalResultUrl(url)
    }?.jsonObject ?: rows.singleOrNull()?.jsonObject
    val text = row?.get("raw_content")?.jsonPrimitive?.contentOrNull?.take(400_000).orEmpty()
    val issue = ReadableWebPage.problem(text)
    if (issue != null) {
      val message = "Tavily Extract không đọc được trang này. $issue"
      synchronized(failures) { failures[cacheKey] = System.currentTimeMillis() to message }
      throw TavilyPageUnavailable(message)
    }
    return text
  }
}
