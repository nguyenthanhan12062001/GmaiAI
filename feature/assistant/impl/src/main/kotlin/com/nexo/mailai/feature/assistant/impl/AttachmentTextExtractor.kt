package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailTextSanitizer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.InflaterInputStream
import java.util.zip.ZipInputStream

/**
 * Pure Kotlin/JVM safe extractor for email attachments (TXT/CSV/JSON/MD/HTML/DOCX/XLSX/PDF).
 * Enforces strict ZIP entry & decompressed-byte caps to prevent zip-bomb attacks.
 */
internal object AttachmentTextExtractor {
  private const val MAX_OUTPUT_CHARS = 8_000
  private const val MAX_ZIP_ENTRIES = 64
  private const val MAX_XML_ENTRY_BYTES = 512 * 1024
  private const val MAX_TOTAL_UNZIPPED_BYTES = 1_536 * 1024
  private const val MAX_PDF_STREAMS = 24
  private const val MAX_PDF_STREAM_BYTES = 256 * 1024

  fun extract(fileName: String, bytes: ByteArray): String {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return when (ext) {
      "html", "htm" -> EmailTextSanitizer.toCleanPlainText(String(bytes, Charsets.UTF_8), MAX_OUTPUT_CHARS)
      "docx" -> extractDocx(bytes)
      "xlsx" -> extractXlsx(bytes)
      "pdf" -> extractPdf(bytes)
      else -> String(bytes, Charsets.UTF_8).take(MAX_OUTPUT_CHARS)
    }
  }

  internal fun extractDocx(bytes: ByteArray): String = runCatching {
    val xml = readZipTextEntries(bytes) { name -> name.equals("word/document.xml", ignoreCase = true) }
      .values.firstOrNull()
      ?: return "Tệp DOCX không chứa word/document.xml hợp lệ."
    val text = xml
      .replace(Regex("</w:p>"), "\n")
      .replace(Regex("<w:tab[^>]*/?>"), "\t")
      .replace(Regex("<w:br[^>]*/?>"), "\n")
      .replace(Regex("<[^>]+>"), "")
      .let(::decodeXmlEntities)
      .replace(Regex("[ \\t]+"), " ")
      .replace(Regex("\\n{3,}"), "\n\n")
      .trim()
    if (text.isBlank()) "Tệp DOCX không có nội dung văn bản." else text.take(MAX_OUTPUT_CHARS)
  }.getOrElse {
    "Không thể giải nén tệp DOCX: ${it.message}"
  }

  internal fun extractXlsx(bytes: ByteArray): String = runCatching {
    val entries = readZipTextEntries(bytes) { name ->
      name.equals("xl/sharedStrings.xml", ignoreCase = true) ||
        Regex("^xl/worksheets/sheet\\d+\\.xml$", RegexOption.IGNORE_CASE).matches(name)
    }
    val sharedStrings = entries.entries
      .firstOrNull { it.key.equals("xl/sharedStrings.xml", ignoreCase = true) }
      ?.value
      ?.let(::parseSharedStrings)
      .orEmpty()

    val sheets = entries.entries
      .filter { it.key.startsWith("xl/worksheets/", ignoreCase = true) }
      .sortedBy { it.key }
      .take(4)

    if (sheets.isEmpty()) return "Tệp XLSX không chứa sheet dữ liệu."

    buildString {
      sheets.forEachIndexed { idx, (_, xml) ->
        if (idx > 0) appendLine()
        appendLine("--- Sheet ${idx + 1} ---")
        val rows = Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(xml).take(120)
        for (rowMatch in rows) {
          val cells = parseSheetRow(rowMatch.groupValues[1], sharedStrings)
          if (cells.any { it.isNotBlank() }) {
            appendLine(cells.joinToString(" | "))
          }
          if (length >= MAX_OUTPUT_CHARS) break
        }
      }
    }.trim().ifBlank { "Tệp XLSX không có ô văn bản." }.take(MAX_OUTPUT_CHARS)
  }.getOrElse {
    "Không thể giải nén tệp XLSX: ${it.message}"
  }

  internal fun extractPdf(bytes: ByteArray): String {
    val rawLatin = String(bytes, Charsets.ISO_8859_1)
    val chunks = mutableListOf<String>()

    // 1) Try FlateDecode stream decompression (common in modern PDFs) with strict size cap.
    val streamRegex = Regex("stream\\r?\\n(.*?)\\r?\\nendstream", RegexOption.DOT_MATCHES_ALL)
    var inspected = 0
    for (m in streamRegex.findAll(rawLatin)) {
      if (inspected >= MAX_PDF_STREAMS) break
      val range = m.groups[1]?.range ?: continue
      val streamBytes = bytes.copyOfRange(range.first, (range.last + 1).coerceAtMost(bytes.size))
      if (streamBytes.isEmpty()) continue
      inspected++
      val decodedText = runCatching {
        InflaterInputStream(ByteArrayInputStream(streamBytes)).use { inflater ->
          readBounded(inflater, MAX_PDF_STREAM_BYTES)
        }
      }.getOrNull()?.let { String(it, Charsets.UTF_8) }
        ?: runCatching { String(streamBytes, Charsets.ISO_8859_1) }.getOrNull()
        ?: continue
      extractPdfOperators(decodedText, chunks)
      if (chunks.sumOf { it.length } >= MAX_OUTPUT_CHARS) break
    }

    // 2) Fallback: scan raw PDF literal strings & UTF-16BE BOM hex strings.
    if (chunks.isEmpty()) {
      extractPdfOperators(rawLatin, chunks)
    }

    val joined = chunks.joinToString(" ")
      .replace(Regex("\\s+"), " ")
      .trim()
      .take(MAX_OUTPUT_CHARS)

    return if (joined.isNotBlank()) {
      joined
    } else {
      "Tệp PDF (${bytes.size} bytes) dạng ảnh/scan hoặc mã hóa font đặc biệt. Hãy mở trực tiếp trong Thread để xem bằng PdfRenderer."
    }
  }

  private fun extractPdfOperators(content: String, out: MutableList<String>) {
    // Literal strings (...) used by Tj/TJ operators
    Regex("\\(([^()\\\\]{2,300})\\)").findAll(content).forEach { m ->
      val s = m.groupValues[1].trim()
      if (s.any { it.isLetterOrDigit() } && !s.startsWith("/")) {
        out += s
      }
    }
    // UTF-16BE hex strings <FEFF...> preserving Vietnamese diacritics
    Regex("<(FEFF[0-9A-Fa-f]{4,1200})>").findAll(content).forEach { m ->
      val decoded = decodeUtf16BeHex(m.groupValues[1].drop(4))
      if (decoded.isNotBlank()) out += decoded
    }
  }

  internal fun decodeUtf16BeHex(hex: String): String {
    val clean = hex.filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
    if (clean.length < 4 || clean.length % 2 != 0) return ""
    val bytes = ByteArray(clean.length / 2) { i ->
      clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
    return String(bytes, Charsets.UTF_16BE).trim()
  }

  private fun parseSharedStrings(xml: String): List<String> =
    Regex("<si[^>]*>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { si ->
      Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).findAll(si.groupValues[1])
        .joinToString("") { decodeXmlEntities(it.groupValues[1]) }
    }.toList()

  private fun parseSheetRow(rowXml: String, shared: List<String>): List<String> =
    Regex("<c([^>]*)>(.*?)</c>", RegexOption.DOT_MATCHES_ALL).findAll(rowXml).map { cell ->
      val attrs = cell.groupValues[1]
      val body = cell.groupValues[2]
      val value = Regex("<v[^>]*>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)
      val inlineT = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)
      when {
        attrs.contains("t=\"s\"") && value != null -> value.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
        inlineT != null -> decodeXmlEntities(inlineT)
        value != null -> decodeXmlEntities(value)
        else -> ""
      }.trim()
    }.toList()

  private fun readZipTextEntries(
    bytes: ByteArray,
    predicate: (String) -> Boolean,
  ): Map<String, String> {
    val result = linkedMapOf<String, String>()
    var entryCount = 0
    var totalRead = 0
    ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
      while (true) {
        val entry = zis.nextEntry ?: break
        entryCount++
        if (entryCount > MAX_ZIP_ENTRIES) break
        if (!entry.isDirectory && predicate(entry.name)) {
          val remaining = (MAX_TOTAL_UNZIPPED_BYTES - totalRead).coerceAtLeast(0)
          val cap = minOf(MAX_XML_ENTRY_BYTES, remaining)
          if (cap <= 0) break
          val data = readBounded(zis, cap)
          totalRead += data.size
          result[entry.name] = String(data, Charsets.UTF_8)
        }
        zis.closeEntry()
      }
    }
    return result
  }

  private fun readBounded(stream: java.io.InputStream, maxBytes: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(4096)
    var total = 0
    while (total < maxBytes) {
      val toRead = minOf(buf.size, maxBytes - total)
      val n = stream.read(buf, 0, toRead)
      if (n <= 0) break
      out.write(buf, 0, n)
      total += n
    }
    return out.toByteArray()
  }

  private fun decodeXmlEntities(input: String): String =
    input
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .replace("&quot;", "\"")
      .replace("&apos;", "'")
      .replace("&amp;", "&")
}
