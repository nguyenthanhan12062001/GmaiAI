package com.nexo.mailai.feature.assistant.impl

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

data class TableSliceResult(
  val headers: List<String>,
  val rows: List<Map<String, String>>,
  val totalRows: Int,
  val offset: Int,
  val hasMore: Boolean,
)

data class TableDedupeResult(
  val headers: List<String>,
  val keptRows: List<Map<String, String>>,
  val removedCount: Int,
  val duplicateKeys: List<String>,
)

data class TableNumericStats(
  val valueColumn: String,
  val numericCount: Int,
  val skippedCount: Int,
  val sum: BigDecimal,
  val avg: BigDecimal,
  val min: BigDecimal,
  val max: BigDecimal,
)

data class TableGroupSummary(
  val groupKey: String,
  val rowCount: Int,
  val sum: BigDecimal? = null,
)

data class TableSummaryResult(
  val totalRows: Int,
  val columnCount: Int,
  val numericStats: TableNumericStats?,
  val groups: List<TableGroupSummary>,
)

/**
 * Pure-Kotlin structured table operations for CSV/XLSX sheets using [BigDecimal]
 * for exact monetary/numeric calculations.
 */
internal object AdvancedTableOps {

  fun resolveColumnName(headers: List<String>, requested: String): String? {
    val clean = requested.trim()
    if (clean.isEmpty()) return null
    headers.firstOrNull { it.equals(clean, ignoreCase = true) }?.let { return it }
    val folded = clean.lowercase(Locale.ROOT).replace(" ", "_")
    return headers.firstOrNull { it.lowercase(Locale.ROOT).replace(" ", "_") == folded }
  }

  fun sliceRows(sheet: ParsedSheet, offset: Int, limit: Int): TableSliceResult {
    val safeOffset = offset.coerceAtLeast(0).coerceAtMost(sheet.rows.size)
    val safeLimit = limit.coerceIn(1, 200)
    val end = (safeOffset + safeLimit).coerceAtMost(sheet.rows.size)
    return TableSliceResult(
      headers = sheet.headers,
      rows = sheet.rows.subList(safeOffset, end),
      totalRows = sheet.rows.size,
      offset = safeOffset,
      hasMore = end < sheet.rows.size,
    )
  }

  fun filterRows(
    sheet: ParsedSheet,
    column: String,
    op: String,
    value: String,
  ): Result<List<Map<String, String>>> = runCatching {
    val col = resolveColumnName(sheet.headers, column)
      ?: error("Không tìm thấy cột '$column'. Các cột hiện có: ${sheet.headers.joinToString(", ")}")
    val normOp = op.trim().lowercase(Locale.ROOT)
    val needle = value.trim()
    val needleLower = needle.lowercase(Locale.ROOT)
    val needleNum = parseNumberOrNull(needle)

    sheet.rows.filter { row ->
      val raw = row[col].orEmpty().trim()
      val rawLower = raw.lowercase(Locale.ROOT)
      when (normOp) {
        "equals", "eq", "=" -> rawLower == needleLower || (needleNum != null && parseNumberOrNull(raw)?.compareTo(needleNum) == 0)
        "not_equals", "neq", "!=" -> rawLower != needleLower
        "contains" -> needleLower.isNotEmpty() && rawLower.contains(needleLower)
        "not_contains" -> needleLower.isEmpty() || !rawLower.contains(needleLower)
        "starts_with" -> rawLower.startsWith(needleLower)
        "ends_with" -> rawLower.endsWith(needleLower)
        "empty", "is_empty" -> raw.isEmpty()
        "not_empty", "is_not_empty" -> raw.isNotEmpty()
        "gt", ">" -> compareNumeric(raw, needleNum, normOp) { it > 0 }
        "gte", ">=" -> compareNumeric(raw, needleNum, normOp) { it >= 0 }
        "lt", "<" -> compareNumeric(raw, needleNum, normOp) { it < 0 }
        "lte", "<=" -> compareNumeric(raw, needleNum, normOp) { it <= 0 }
        else -> error("Toán tử lọc không hợp lệ: '$op' (hỗ trợ equals, not_equals, contains, not_contains, starts_with, ends_with, gt, gte, lt, lte, empty, not_empty).")
      }
    }
  }

  private fun compareNumeric(raw: String, target: BigDecimal?, op: String, predicate: (Int) -> Boolean): Boolean {
    if (target == null) error("Toán tử '$op' yêu cầu giá trị số hợp lệ.")
    val actual = parseNumberOrNull(raw) ?: return false
    return predicate(actual.compareTo(target))
  }

  fun dedupeRows(
    sheet: ParsedSheet,
    keyColumn: String,
    keep: String = "first",
  ): Result<TableDedupeResult> = runCatching {
    val col = resolveColumnName(sheet.headers, keyColumn)
      ?: error("Không tìm thấy cột khóa '$keyColumn'. Các cột hiện có: ${sheet.headers.joinToString(", ")}")
    val keepLast = keep.trim().lowercase(Locale.ROOT) == "last"
    val duplicates = linkedSetOf<String>()
    val seen = linkedMapOf<String, Int>()
    val kept = mutableListOf<Map<String, String>>()

    if (!keepLast) {
      for (row in sheet.rows) {
        val rawKey = row[col].orEmpty().trim()
        val normKey = rawKey.lowercase(Locale.ROOT)
        if (normKey.isEmpty()) {
          kept += row
          continue
        }
        if (seen.containsKey(normKey)) {
          duplicates += rawKey
        } else {
          seen[normKey] = kept.size
          kept += row
        }
      }
    } else {
      val reversedKept = mutableListOf<Map<String, String>>()
      for (row in sheet.rows.asReversed()) {
        val rawKey = row[col].orEmpty().trim()
        val normKey = rawKey.lowercase(Locale.ROOT)
        if (normKey.isEmpty()) {
          reversedKept += row
          continue
        }
        if (seen.containsKey(normKey)) {
          duplicates += rawKey
        } else {
          seen[normKey] = reversedKept.size
          reversedKept += row
        }
      }
      kept.addAll(reversedKept.asReversed())
    }

    TableDedupeResult(
      headers = sheet.headers,
      keptRows = kept,
      removedCount = sheet.rows.size - kept.size,
      duplicateKeys = duplicates.toList(),
    )
  }

  fun summarizeTable(
    sheet: ParsedSheet,
    groupByColumn: String? = null,
    valueColumn: String? = null,
  ): Result<TableSummaryResult> = runCatching {
    val groupCol = groupByColumn?.takeIf { it.isNotBlank() }?.let { req ->
      resolveColumnName(sheet.headers, req)
        ?: error("Không tìm thấy cột nhóm '$req'. Các cột hiện có: ${sheet.headers.joinToString(", ")}")
    }
    val valCol = valueColumn?.takeIf { it.isNotBlank() }?.let { req ->
      resolveColumnName(sheet.headers, req)
        ?: error("Không tìm thấy cột số liệu '$req'. Các cột hiện có: ${sheet.headers.joinToString(", ")}")
    }

    val numericStats = valCol?.let { col ->
      var count = 0
      var skipped = 0
      var sum = BigDecimal.ZERO
      var min: BigDecimal? = null
      var max: BigDecimal? = null
      for (row in sheet.rows) {
        val num = parseNumberOrNull(row[col].orEmpty())
        if (num == null) {
          skipped++
        } else {
          count++
          sum = sum.add(num)
          if (min == null || num < min) min = num
          if (max == null || num > max) max = num
        }
      }
      if (count > 0) {
        TableNumericStats(
          valueColumn = col,
          numericCount = count,
          skippedCount = skipped,
          sum = sum,
          avg = sum.divide(BigDecimal.valueOf(count.toLong()), 2, RoundingMode.HALF_UP),
          min = min ?: BigDecimal.ZERO,
          max = max ?: BigDecimal.ZERO,
        )
      } else {
        TableNumericStats(col, 0, skipped, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)
      }
    }

    val groups = if (groupCol != null) {
      val grouped = linkedMapOf<String, Pair<Int, BigDecimal>>()
      for (row in sheet.rows) {
        val key = row[groupCol].orEmpty().trim().ifEmpty { "(trống)" }
        val prev = grouped[key] ?: (0 to BigDecimal.ZERO)
        val num = if (valCol != null) parseNumberOrNull(row[valCol].orEmpty()) ?: BigDecimal.ZERO else BigDecimal.ZERO
        grouped[key] = (prev.first + 1) to prev.second.add(num)
      }
      grouped.entries
        .map { (k, pair) ->
          TableGroupSummary(
            groupKey = k,
            rowCount = pair.first,
            sum = if (valCol != null) pair.second else null,
          )
        }
        .sortedWith(compareByDescending<TableGroupSummary> { it.sum ?: BigDecimal.ZERO }.thenByDescending { it.rowCount })
    } else {
      emptyList()
    }

    TableSummaryResult(
      totalRows = sheet.rows.size,
      columnCount = sheet.headers.size,
      numericStats = numericStats,
      groups = groups,
    )
  }

  fun applyColumnMapping(
    sheet: ParsedSheet,
    columnMap: Map<String, String>,
  ): Pair<List<String>, List<Map<String, String>>> {
    val cleanMap = columnMap.entries
      .filter { (k, v) -> k.isNotBlank() && v.isNotBlank() }
      .associate { (k, v) -> k.trim().lowercase(Locale.ROOT) to v.trim() }

    val newHeaders = linkedSetOf<String>()
    sheet.headers.forEach { h ->
      newHeaders += cleanMap[h.trim().lowercase(Locale.ROOT)] ?: h
    }
    val newRows = sheet.rows.map { row ->
      val mapped = linkedMapOf<String, String>()
      row.forEach { (k, v) ->
        val target = cleanMap[k.trim().lowercase(Locale.ROOT)] ?: k
        if (mapped[target].isNullOrBlank()) mapped[target] = v
      }
      mapped
    }
    return newHeaders.toList() to newRows
  }

  /**
   * Parses plain numbers and Vietnamese/international currency strings (e.g. "1.250.000đ", "1,250.50 USD", "-450").
   */
  internal fun parseNumberOrNull(raw: String): BigDecimal? {
    val cleaned = raw
      .replace(Regex("""[₫đ$€£\s]""", RegexOption.IGNORE_CASE), "")
      .replace(Regex("""(VND|VNĐ|USD|EUR|GBP|TR|TRIỆU|K)$""", RegexOption.IGNORE_CASE), "")
      .trim()
    if (cleaned.isEmpty()) return null
    val hasDot = '.' in cleaned
    val hasComma = ',' in cleaned
    val normalized = when {
      hasDot && hasComma -> {
        if (cleaned.lastIndexOf(',') > cleaned.lastIndexOf('.')) {
          cleaned.replace(".", "").replace(',', '.')
        } else {
          cleaned.replace(",", "")
        }
      }
      hasComma -> {
        val parts = cleaned.split(',')
        if (parts.size > 2 || (parts.size == 2 && parts[1].length == 3)) cleaned.replace(",", "")
        else cleaned.replace(',', '.')
      }
      hasDot -> {
        val parts = cleaned.split('.')
        if (parts.size > 2 || (parts.size == 2 && parts[1].length == 3 && parts[0].replace("-", "").length in 1..3)) {
          cleaned.replace(".", "")
        } else {
          cleaned
        }
      }
      else -> cleaned
    }
    return normalized.toBigDecimalOrNull()
  }

  fun formatBigDecimal(value: BigDecimal): String =
    value.stripTrailingZeros().toPlainString()
}
