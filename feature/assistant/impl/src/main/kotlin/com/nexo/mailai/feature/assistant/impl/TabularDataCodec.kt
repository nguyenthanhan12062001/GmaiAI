package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.EmailValidator
import org.w3c.dom.Element
import org.w3c.dom.NodeList
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToLong

data class ParsedSheet(
  val fileName: String,
  val sheetName: String,
  val headers: List<String>,
  val rows: List<Map<String, String>>,
)

data class RecipientValidationReport(
  val validRows: List<Map<String, String>>,
  val invalidReasons: List<Pair<Int, String>>,
  val duplicateEmails: List<String>,
  val emailColumn: String,
)

/**
 * Streaming CSV & OOXML XLSX reader preserving exact column positions (including sparse `<c r="C5">` cells),
 * Excel date formatting, PII masking for model previews, and {{placeholder}} template rendering.
 */
internal object TabularDataCodec {
  private const val MAX_ROWS_PER_SHEET = 10_000
  private val dateNumFmtIds = setOf(14, 15, 16, 17, 22)

  fun readAllSheets(file: File): Result<List<ParsedSheet>> = runCatching {
    val ext = file.extension.lowercase()
    when (ext) {
      "csv" -> {
        val text = file.readText(Charsets.UTF_8).removePrefix("\uFEFF")
        listOf(parseCsv(file.name, text))
      }
      "xlsx" -> parseXlsx(file.name, FileInputStream(file).use { it.readBytes() })
      else -> error("Định dạng bảng chưa hỗ trợ: .$ext (chỉ hỗ trợ .csv và .xlsx).")
    }
  }

  fun parseCsv(fileName: String, rawText: String): ParsedSheet {
    val firstLine = rawText.lineSequence().firstOrNull().orEmpty()
    val commaCount = firstLine.count { it == ',' }
    val semiCount = firstLine.count { it == ';' }
    val delimiter = if (semiCount > commaCount) ';' else ','

    val rawRows = mutableListOf<List<String>>()
    val row = mutableListOf<String>()
    val cell = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < rawText.length && rawRows.size < MAX_ROWS_PER_SHEET) {
      val ch = rawText[i]
      if (inQuotes) {
        if (ch == '"') {
          if (i + 1 < rawText.length && rawText[i + 1] == '"') {
            cell.append('"')
            i++
          } else {
            inQuotes = false
          }
        } else {
          cell.append(ch)
        }
      } else {
        when (ch) {
          '"' -> inQuotes = true
          delimiter -> {
            row += cell.toString().trim()
            cell.clear()
          }
          '\r' -> {
            if (i + 1 < rawText.length && rawText[i + 1] == '\n') i++
            row += cell.toString().trim()
            cell.clear()
            if (row.any { it.isNotEmpty() }) rawRows += row.toList()
            row.clear()
          }
          '\n' -> {
            row += cell.toString().trim()
            cell.clear()
            if (row.any { it.isNotEmpty() }) rawRows += row.toList()
            row.clear()
          }
          else -> cell.append(ch)
        }
      }
      i++
    }
    if (cell.isNotEmpty() || row.isNotEmpty()) {
      row += cell.toString().trim()
      if (row.any { it.isNotEmpty() }) rawRows += row.toList()
    }
    return buildParsedSheet(fileName, "CSV", rawRows)
  }

  fun parseXlsx(fileName: String, bytes: ByteArray): List<ParsedSheet> {
    val entries = linkedMapOf<String, ByteArray>()
    ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
      var entry = zis.nextEntry
      var count = 0
      while (entry != null && count < 120) {
        if (!entry.isDirectory && entry.name.endsWith(".xml", ignoreCase = true) || entry.name.endsWith(".rels", ignoreCase = true)) {
          entries[entry.name.replace('\\', '/')] = zis.readBytes()
          count++
        }
        zis.closeEntry()
        entry = zis.nextEntry
      }
    }

    val sharedStrings = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings).orEmpty()
    val dateStyleIndices = entries["xl/styles.xml"]?.let(::parseDateStyleIndices).orEmpty()
    val sheetMeta = resolveSheetPaths(entries)

    if (sheetMeta.isEmpty()) {
      val fallbackSheets = entries.keys.filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }.sorted()
      return fallbackSheets.mapIndexed { idx, path ->
        val rawRows = parseWorksheetRows(entries[path]!!, sharedStrings, dateStyleIndices)
        buildParsedSheet(fileName, "Sheet${idx + 1}", rawRows)
      }
    }

    return sheetMeta.mapNotNull { (name, path) ->
      val sheetBytes = entries[path] ?: return@mapNotNull null
      val rawRows = parseWorksheetRows(sheetBytes, sharedStrings, dateStyleIndices)
      buildParsedSheet(fileName, name, rawRows)
    }
  }

  private fun buildParsedSheet(fileName: String, sheetName: String, rawRows: List<List<String>>): ParsedSheet {
    if (rawRows.isEmpty()) return ParsedSheet(fileName, sheetName, emptyList(), emptyList())
    val headerRow = rawRows.first()
    val maxCols = maxOf(headerRow.size, rawRows.maxOfOrNull { it.size } ?: 0)
    val usedNames = mutableSetOf<String>()
    val headers = (0 until maxCols).map { colIdx ->
      val raw = headerRow.getOrNull(colIdx)?.trim().orEmpty().ifBlank { "cot_${colIdx + 1}" }
      var candidate = raw
      var suffix = 2
      while (!usedNames.add(candidate)) {
        candidate = "${raw}_$suffix"
        suffix++
      }
      candidate
    }
    val mapped = rawRows.drop(1)
      .filter { r -> r.any { it.isNotBlank() } }
      .map { r ->
        buildMap(headers.size) {
          headers.forEachIndexed { idx, h -> put(h, r.getOrNull(idx)?.trim().orEmpty()) }
        }
      }
    return ParsedSheet(fileName, sheetName, headers, mapped)
  }

  private fun secureDocBuilder() = DocumentBuilderFactory.newInstance().apply {
    isNamespaceAware = false
    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
    runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
  }.newDocumentBuilder()

  private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
    val doc = secureDocBuilder().parse(ByteArrayInputStream(xmlBytes))
    val sis = doc.getElementsByTagName("si")
    return List(sis.length) { idx ->
      val el = sis.item(idx) as? Element ?: return@List ""
      val ts = el.getElementsByTagName("t")
      buildString {
        for (i in 0 until ts.length) append(ts.item(i).textContent.orEmpty())
      }
    }
  }

  private fun parseDateStyleIndices(xmlBytes: ByteArray): Set<Int> {
    val doc = runCatching { secureDocBuilder().parse(ByteArrayInputStream(xmlBytes)) }.getOrNull() ?: return emptySet()
    val customDateFmtIds = mutableSetOf<Int>()
    val numFmts = doc.getElementsByTagName("numFmt")
    for (i in 0 until numFmts.length) {
      val el = numFmts.item(i) as? Element ?: continue
      val id = el.getAttribute("numFmtId").toIntOrNull() ?: continue
      val code = el.getAttribute("formatCode").lowercase()
      if (('y' in code || 'd' in code) && ('m' in code)) customDateFmtIds += id
    }
    val cellXfs = doc.getElementsByTagName("cellXfs").item(0) as? Element ?: return emptySet()
    val xfs = cellXfs.getElementsByTagName("xf")
    val out = mutableSetOf<Int>()
    for (i in 0 until xfs.length) {
      val el = xfs.item(i) as? Element ?: continue
      val numFmtId = el.getAttribute("numFmtId").toIntOrNull() ?: continue
      if (numFmtId in dateNumFmtIds || numFmtId in customDateFmtIds) out += i
    }
    return out
  }

  private fun resolveSheetPaths(entries: Map<String, ByteArray>): List<Pair<String, String>> {
    val wbBytes = entries["xl/workbook.xml"] ?: return emptyList()
    val relBytes = entries["xl/_rels/workbook.xml.rels"] ?: return emptyList()
    val relDoc = runCatching { secureDocBuilder().parse(ByteArrayInputStream(relBytes)) }.getOrNull() ?: return emptyList()
    val relMap = mutableMapOf<String, String>()
    val rels = relDoc.getElementsByTagName("Relationship")
    for (i in 0 until rels.length) {
      val el = rels.item(i) as? Element ?: continue
      val id = el.getAttribute("Id")
      val target = el.getAttribute("Target").trimStart('/')
      relMap[id] = if (target.startsWith("xl/")) target else "xl/$target"
    }
    val wbDoc = runCatching { secureDocBuilder().parse(ByteArrayInputStream(wbBytes)) }.getOrNull() ?: return emptyList()
    val sheets = wbDoc.getElementsByTagName("sheet")
    val out = mutableListOf<Pair<String, String>>()
    for (i in 0 until sheets.length) {
      val el = sheets.item(i) as? Element ?: continue
      val name = el.getAttribute("name").ifBlank { "Sheet${i + 1}" }
      val rId = el.getAttribute("r:id").ifBlank { el.getAttribute("id") }
      val path = relMap[rId] ?: continue
      out += name to path
    }
    return out
  }

  private fun parseWorksheetRows(
    xmlBytes: ByteArray,
    sharedStrings: List<String>,
    dateStyleIndices: Set<Int>,
  ): List<List<String>> {
    val doc = secureDocBuilder().parse(ByteArrayInputStream(xmlBytes))
    val rowNodes: NodeList = doc.getElementsByTagName("row")
    val outRows = mutableListOf<List<String>>()
    val rowLimit = minOf(rowNodes.length, MAX_ROWS_PER_SHEET)

    for (rIdx in 0 until rowLimit) {
      val rowEl = rowNodes.item(rIdx) as? Element ?: continue
      val cellNodes = rowEl.getElementsByTagName("c")
      val cellMap = sortedMapOf<Int, String>()
      var fallbackCol = 0

      for (cIdx in 0 until cellNodes.length) {
        val cEl = cellNodes.item(cIdx) as? Element ?: continue
        val ref = cEl.getAttribute("r")
        val colIdx = if (ref.isNotBlank()) columnIndexFromRef(ref) else fallbackCol
        fallbackCol = colIdx + 1

        val type = cEl.getAttribute("t")
        val styleIdx = cEl.getAttribute("s").toIntOrNull()
        val valueText = when (type) {
          "s" -> {
            val sIdx = firstTagText(cEl, "v").toIntOrNull()
            if (sIdx != null) sharedStrings.getOrNull(sIdx).orEmpty() else ""
          }
          "inlineStr" -> {
            val ts = cEl.getElementsByTagName("t")
            buildString { for (i in 0 until ts.length) append(ts.item(i).textContent.orEmpty()) }
          }
          "b" -> if (firstTagText(cEl, "v") == "1") "TRUE" else "FALSE"
          else -> {
            val raw = firstTagText(cEl, "v")
            formatNumericOrDate(raw, styleIdx != null && styleIdx in dateStyleIndices)
          }
        }
        cellMap[colIdx] = valueText
      }

      if (cellMap.isEmpty()) continue
      val lastCol = cellMap.lastKey()
      outRows += List(lastCol + 1) { col -> cellMap[col].orEmpty() }
    }
    return outRows
  }

  private fun firstTagText(parent: Element, tag: String): String {
    val nl = parent.getElementsByTagName(tag)
    return if (nl.length > 0) nl.item(0).textContent.orEmpty() else ""
  }

  fun columnIndexFromRef(ref: String): Int {
    var col = 0
    for (ch in ref) {
      if (ch in 'A'..'Z') {
        col = col * 26 + (ch.code - 'A'.code + 1)
      } else if (ch in 'a'..'z') {
        col = col * 26 + (ch.code - 'a'.code + 1)
      } else {
        break
      }
    }
    return (col - 1).coerceAtLeast(0)
  }

  private fun formatNumericOrDate(raw: String, isDateStyle: Boolean): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val num = trimmed.toDoubleOrNull() ?: return trimmed
    if (isDateStyle && num in 1.0..2958465.0) {
      val days = num.toLong()
      // Excel epoch 1899-12-30 accounts for Excel's 1900 leap-year bug for dates >= Mar 1900.
      val date = LocalDate.of(1899, 12, 30).plusDays(days)
      return date.format(DateTimeFormatter.ISO_LOCAL_DATE)
    }
    // Format integer-valued floats cleanly without ".0" or scientific notation
    if (num == num.roundToLong().toDouble() && kotlin.math.abs(num) < 1e15) {
      return num.roundToLong().toString()
    }
    return trimmed
  }

  /** Masks PII in sample cells before sending preview rows to LLM context. */
  fun maskCellForModel(header: String, value: String): String {
    val clean = value.trim()
    if (clean.isEmpty()) return ""
    val h = normalizeKey(header)
    if ("@" in clean || "email" in h || "mail" in h) {
      val at = clean.indexOf('@')
      if (at > 1) {
        return clean.take(2) + "***" + clean.substring(at)
      }
    }
    if ("phone" in h || "sdt" in h || "dien_thoai" in h || "mobile" in h) {
      if (clean.length >= 4) return "***" + clean.takeLast(4)
    }
    return clean.take(60)
  }

  fun normalizeKey(raw: String): String {
    val nfd = Normalizer.normalize(raw.lowercase().trim(), Normalizer.Form.NFD)
    return nfd.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
      .replace('đ', 'd')
      .replace(Regex("[^a-z0-9]+"), "_")
      .trim('_')
  }

  fun detectEmailColumn(headers: List<String>, rows: List<Map<String, String>>): String? {
    val byName = headers.firstOrNull { h ->
      val n = normalizeKey(h)
      n == "email" || n == "e_mail" || n == "mail" || "email" in n
    }
    if (byName != null) return byName
    return headers.firstOrNull { h ->
      rows.take(10).any { r -> EmailValidator.isValid(r[h].orEmpty()) }
    }
  }

  fun validateRecipients(
    headers: List<String>,
    rows: List<Map<String, String>>,
    explicitEmailCol: String? = null,
    requiredFields: List<String> = emptyList(),
  ): RecipientValidationReport {
    val emailCol = explicitEmailCol?.takeIf { it in headers }
      ?: detectEmailColumn(headers, rows)
      ?: headers.firstOrNull().orEmpty()
    val seenEmails = mutableSetOf<String>()
    val valid = mutableListOf<Map<String, String>>()
    val invalid = mutableListOf<Pair<Int, String>>()
    val dupes = mutableListOf<String>()

    rows.forEachIndexed { idx, row ->
      val rowNum = idx + 2 // 1-based sheet row including header
      val email = row[emailCol].orEmpty().trim()
      if (email.isBlank()) {
        invalid += rowNum to "Thiếu email ở cột '$emailCol'"
        return@forEachIndexed
      }
      if (!EmailValidator.isValid(email)) {
        invalid += rowNum to "Email không hợp lệ: $email"
        return@forEachIndexed
      }
      val missingReq = requiredFields.filter { f -> row[f].orEmpty().isBlank() }
      if (missingReq.isNotEmpty()) {
        invalid += rowNum to "$email thiếu trường: ${missingReq.joinToString(", ")}"
        return@forEachIndexed
      }
      val lower = email.lowercase()
      if (!seenEmails.add(lower)) {
        dupes += lower
        invalid += rowNum to "Trùng email: $lower"
        return@forEachIndexed
      }
      valid += row
    }
    return RecipientValidationReport(
      validRows = valid,
      invalidReasons = invalid,
      duplicateEmails = dupes.distinct(),
      emailColumn = emailCol,
    )
  }

  /** Renders {{key}} placeholders case/accent-insensitively and reports missing placeholders. */
  fun renderTemplate(template: String, row: Map<String, String>): Pair<String, List<String>> {
    val normalizedMap = row.entries.associate { (k, v) -> normalizeKey(k) to v }
    val missing = linkedSetOf<String>()
    val regex = Regex("""\{\{\s*([^{}]+?)\s*}}""")
    val rendered = regex.replace(template) { match ->
      val rawKey = match.groupValues[1].trim()
      val exact = row[rawKey]
      val byNorm = normalizedMap[normalizeKey(rawKey)]
      val value = exact ?: byNorm
      if (value.isNullOrBlank()) {
        missing += rawKey
        ""
      } else {
        value
      }
    }
    return rendered to missing.toList()
  }
}
