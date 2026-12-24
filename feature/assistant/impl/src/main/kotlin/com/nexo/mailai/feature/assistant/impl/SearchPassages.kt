package com.nexo.mailai.feature.assistant.impl

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ln

internal data class PagePassages(val result: WebSearchResult, val passages: List<String>)

/**
 * BM25 paragraph chunker & ranker that returns balanced high-signal passages across top search hits
 * in a single round-trip.
 */
internal object SearchPassages {
  private const val CHUNK_CHARS = 700
  private const val MIN_CHUNK_CHARS = 80
  private const val HEADER = "Trích đoạn liên quan từ các trang hàng đầu:"
  private val wordPattern = Regex("[\\p{L}\\p{N}]+")
  private val readLine = Regex("^\\[đã đọc \\d+]\\s+(.+)$")
  private val stopwords = setOf(
    "the", "and", "for", "are", "was", "were", "with", "that", "this", "from", "what", "which", "who",
    "how", "why", "when", "where", "does", "did", "can", "could", "should", "would", "will", "about",
    "into", "than", "then", "there", "their", "they", "them", "have", "has", "had", "you", "your",
    "its", "not", "but", "any", "all", "out", "our", "is", "of", "to", "in", "on", "at", "by", "an",
    "a", "or", "as", "be", "it", "do", "vs", "me", "my", "i",
    "là", "và", "của", "cho", "với", "trong", "khi", "như", "thế", "nào", "từ", "đến", "để", "này", "đó",
    "các", "những", "một", "được", "có", "không", "về", "hay", "hoặc", "tại", "trên",
  )

  fun terms(query: String): List<String> =
    wordPattern.findAll(query.lowercase())
      .map { it.value }
      .filter { it !in stopwords && (it.length > 1 || it.first().isDigit()) }
      .distinct()
      .toList()

  fun chunks(text: String): List<String> {
    val out = ArrayList<String>()
    val current = StringBuilder()
    fun flush() {
      val chunk = current.toString().trim()
      if (chunk.length >= MIN_CHUNK_CHARS) out += chunk
      current.clear()
    }
    for (raw in text.split(Regex("\\n+"))) {
      val paragraph = raw.trim()
      if (paragraph.isEmpty()) continue
      if (paragraph.length > CHUNK_CHARS) {
        flush()
        val sentences = paragraph.split(Regex("(?<=[.!?])\\s+"))
        for (sentence in sentences) {
          if (current.length + sentence.length > CHUNK_CHARS && current.isNotEmpty()) flush()
          current.append(sentence.take(CHUNK_CHARS * 2)).append(' ')
        }
        flush()
        continue
      }
      if (current.length + paragraph.length > CHUNK_CHARS && current.isNotEmpty()) flush()
      current.append(paragraph).append('\n')
    }
    flush()
    return out
  }

  fun rank(
    query: String,
    pages: List<Pair<WebSearchResult, String>>,
    maxPassages: Int = 12,
    perPage: Int = 3,
    maxChars: Int = 9_000,
  ): List<PagePassages> {
    val queryTerms = terms(query)
    if (queryTerms.isEmpty() || pages.isEmpty()) return emptyList()
    data class Chunk(val page: Int, val index: Int, val text: String, val tf: Map<String, Int>, val length: Int)
    val all = pages.flatMapIndexed { pageIndex, (_, text) ->
      chunks(text).mapIndexed { index, chunk ->
        val words = wordPattern.findAll(chunk.lowercase()).map { it.value }.toList()
        Chunk(
          page = pageIndex,
          index = index,
          text = chunk,
          tf = words.filter { it in queryTerms }.groupingBy { it }.eachCount(),
          length = words.size.coerceAtLeast(1),
        )
      }
    }
    if (all.isEmpty()) return emptyList()
    val averageLength = all.sumOf { it.length }.toDouble() / all.size
    val idf = queryTerms.associateWith { term ->
      val containing = all.count { term in it.tf }
      ln(1.0 + (all.size - containing + 0.5) / (containing + 0.5))
    }
    val k1 = 1.2
    val b = 0.75
    fun score(chunk: Chunk): Double = chunk.tf.entries.sumOf { (term, tf) ->
      val norm = tf * (k1 + 1) / (tf + k1 * (1 - b + b * chunk.length / averageLength))
      (idf[term] ?: 0.0) * norm
    } * (0.5 + 0.5 * chunk.tf.size / queryTerms.size)

    val scored = all.map { it to score(it) }.filter { it.second > 0.0 }.sortedByDescending { it.second }
    val chosen = LinkedHashSet<Chunk>()
    val perPageCount = HashMap<Int, Int>()
    var chars = 0
    fun take(chunk: Chunk): Boolean {
      if (chosen.size >= maxPassages || chars + chunk.text.length > maxChars) return false
      if ((perPageCount[chunk.page] ?: 0) >= perPage || !chosen.add(chunk)) return false
      perPageCount[chunk.page] = (perPageCount[chunk.page] ?: 0) + 1
      chars += chunk.text.length
      return true
    }
    scored.distinctBy { it.first.page }.forEach { take(it.first) }
    scored.forEach { take(it.first) }

    return pages.indices.mapNotNull { pageIndex ->
      val passages = chosen.filter { it.page == pageIndex }.sortedBy { it.index }.map { it.text }
      if (passages.isEmpty()) null else PagePassages(pages[pageIndex].first, passages)
    }
  }

  fun render(pages: List<PagePassages>): String = buildString {
    append(HEADER)
    pages.forEachIndexed { index, page ->
      append("\n[đã đọc ").append(index + 1).append("] ").append(page.result.title).append('\n')
      append("   ").append(page.result.url)
      page.result.date?.takeIf { it.isNotBlank() }?.let { append("\n   [ngày ").append(it).append(']') }
      for (passage in page.passages) {
        append("\n   > ").append(passage.replace(Regex("\\s*\\n\\s*"), " "))
      }
    }
  }

  fun readSources(text: String): List<WebSearchResult> {
    val start = text.indexOf(HEADER)
    if (start < 0) return emptyList()
    val lines = text.substring(start).lineSequence().toList()
    val out = ArrayList<WebSearchResult>()
    for (i in lines.indices) {
      val title = readLine.matchEntire(lines[i].trim())?.groupValues?.get(1) ?: continue
      val url = lines.getOrNull(i + 1)?.trim().orEmpty()
      if (url.startsWith("https://") || url.startsWith("http://")) out += WebSearchResult(title, url, "")
    }
    return out
  }
}

/**
 * Reads top search results concurrently under a 5s hard deadline so one search call returns
 * rich BM25 passages directly, dropping slow or JS-walled sites cleanly.
 */
internal class SearchPageReader(
  private val readPage: suspend (String) -> String?,
  private val deadlineMs: Long = 5_000L,
) {
  data class Outcome(
    val pages: List<PagePassages>,
    val attempted: Int,
    val loaded: Int,
    val unread: List<String>,
  )

  suspend fun read(
    query: String,
    results: List<WebSearchResult>,
    wanted: Int,
    budget: SearchSourceBudget?,
  ): Outcome = coroutineScope {
    val candidates = diversifyResults(results, maxPerHost = 1)
      .filterNot { it.url.substringBefore('?').endsWith(".pdf", ignoreCase = true) }
      .filter { budget == null || budget.canRead(it.url) }
      .take(wanted + 2)
    if (candidates.isEmpty() || wanted <= 0) return@coroutineScope Outcome(emptyList(), 0, 0, emptyList())

    val arrivals = Channel<Pair<Int, String?>>(candidates.size)
    val jobs = candidates.mapIndexed { index, result ->
      launch(Dispatchers.IO) {
        val text = try {
          readPage(result.url)
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          null
        }
        arrivals.send(index to text)
      }
    }
    val kept = ArrayList<Pair<Int, String>>()
    var answered = 0
    withTimeoutOrNull(deadlineMs) {
      while (kept.size < wanted && answered < candidates.size) {
        val (index, text) = arrivals.receive()
        answered++
        if (text.isNullOrBlank()) continue
        if (budget == null || budget.claimRead(candidates[index].url)) {
          kept += index to text
        }
      }
    }
    jobs.forEach { it.cancel() }
    arrivals.close()

    val pages = kept.sortedBy { it.first }.map { candidates[it.first] to it.second }
    val ranked = SearchPassages.rank(query, pages)
    val readIndexes = kept.map { it.first }.toSet()
    Outcome(
      pages = ranked,
      attempted = candidates.size,
      loaded = pages.size,
      unread = candidates.filterIndexed { index, _ -> index !in readIndexes }.take(wanted).map { it.url },
    )
  }
}
