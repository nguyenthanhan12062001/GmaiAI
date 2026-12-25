package com.nexo.mailai.feature.assistant.impl

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round

/**
 * On-device deterministic calculator & financial/tabular statistics tool (`calculate_stats`).
 * Avoids LLM mental-math mistakes on invoice sums, currency amounts (VND/USD), averages, medians,
 * grouped totals, and arithmetic expressions without introducing external engines.
 */
internal object MathAndStatsTool {
  private val thousandsDotRegex = Regex("^-?[1-9]\\d{0,2}(\\.\\d{3})+$")
  private val thousandsCommaRegex = Regex("^-?[1-9]\\d{0,2}(,\\d{3})+$")
  private val spaceGroupingRegex = Regex("^-?\\d{1,3}([ \\u00A0]\\d{3})+([.,]\\d+)?$")
  private val currencyStripRegex = Regex("(?i)(vnd|vnđ|đ|₫|usd|eur|\\$|€|\\s)+")

  data class NamedItem(val label: String, val amount: BigDecimal)

  fun execute(args: JsonObject): ToolExecutionResult {
    val expression = args["expression"]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }?.trim().orEmpty()
    val currency = args["currency"]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }?.trim().orEmpty()

    val numbers = mutableListOf<BigDecimal>()
    val namedItems = mutableListOf<NamedItem>()
    val unparsed = mutableListOf<String>()

    (args["values"] as? JsonArray)?.forEach { elem ->
      parseElementNumber(elem, unparsed)?.let { numbers += it }
    }

    (args["items"] as? JsonArray)?.forEach { elem ->
      val obj = elem as? JsonObject
      if (obj != null) {
        val label = obj["label"]?.jsonPrimitive?.contentOrNull?.takeUnless { it == "null" }?.trim()
          ?.ifBlank { "Mục" } ?: "Mục"
        val amtElem = obj["amount"] ?: obj["value"] ?: obj["price"]
        if (amtElem != null) {
          val parsed = parseElementNumber(amtElem, unparsed)
          if (parsed != null) {
            numbers += parsed
            namedItems += NamedItem(label, parsed)
          }
        }
      } else {
        parseElementNumber(elem, unparsed)?.let { numbers += it }
      }
    }

    if (numbers.isEmpty() && expression.isBlank()) {
      return ToolExecutionResult(
        outputForModel = "Cần cung cấp ít nhất một trong: 'values', 'items', hoặc 'expression'.",
        previewForUi = "Thiếu dữ liệu tính toán",
        isError = true,
      )
    }

    val stats = computeStats(numbers)
    val exprResult: BigDecimal? = if (expression.isNotBlank()) {
      runCatching {
        val doubleValues = numbers.map { it.toDouble() }
        val vars = if (stats != null) {
          mapOf(
            "sum" to stats.sum.toDouble(),
            "total" to stats.sum.toDouble(),
            "avg" to stats.avg.toDouble(),
            "average" to stats.avg.toDouble(),
            "min" to stats.min.toDouble(),
            "max" to stats.max.toDouble(),
            "count" to stats.count.toDouble(),
            "median" to stats.median.toDouble(),
          )
        } else emptyMap()
        val evaluated = ExprParser(expression, doubleValues, vars).parse()
        if (evaluated.isNaN() || evaluated.isInfinite()) error("Kết quả không xác định (NaN/Infinity)")
        BigDecimal.valueOf(evaluated).stripTrailingZeros()
      }.getOrElse { err ->
        return ToolExecutionResult(
          outputForModel = "Lỗi biểu thức '$expression': ${err.message}",
          previewForUi = "Lỗi biểu thức toán học",
          isError = true,
        )
      }
    } else null

    val suffix = if (currency.isNotBlank()) " $currency" else ""
    val out = buildString {
      if (stats != null) {
        appendLine("Thống kê (${stats.count} giá trị):")
        appendLine("- Tổng (sum): ${formatNumber(stats.sum)}$suffix")
        appendLine("- Trung bình (avg): ${formatNumber(stats.avg)}$suffix")
        appendLine("- Nhỏ nhất (min): ${formatNumber(stats.min)}$suffix")
        appendLine("- Lớn nhất (max): ${formatNumber(stats.max)}$suffix")
        append("- Trung vị (median): ${formatNumber(stats.median)}$suffix")
      }
      if (namedItems.isNotEmpty()) {
        val grouped = namedItems.groupBy { it.label }
        if (grouped.size < namedItems.size || namedItems.size <= 12) {
          appendLine()
          appendLine("Chi tiết theo nhóm/mục:")
          grouped.forEach { (label, list) ->
            val sub = list.fold(BigDecimal.ZERO) { acc, item -> acc + item.amount }
            val countTag = if (list.size > 1) " (${list.size} mục)" else ""
            appendLine("• $label$countTag: ${formatNumber(sub)}$suffix")
          }
        }
      }
      if (exprResult != null) {
        if (isNotEmpty()) appendLine()
        append("Biểu thức `$expression` = ${formatNumber(exprResult)}$suffix")
      }
      if (unparsed.isNotEmpty()) {
        appendLine()
        append("⚠ Không đọc được ${unparsed.size} giá trị: ${unparsed.take(5).joinToString(", ")}")
      }
    }.trim()

    val preview = when {
      exprResult != null && stats != null -> "Tổng ${formatNumber(stats.sum)}$suffix | KQ: ${formatNumber(exprResult)}$suffix"
      exprResult != null -> "Kết quả: ${formatNumber(exprResult)}$suffix"
      stats != null -> "Tổng ${stats.count} mục: ${formatNumber(stats.sum)}$suffix"
      else -> "Đã tính toán"
    }
    return ToolExecutionResult(outputForModel = out, previewForUi = preview, fullOutput = out)
  }

  private data class StatsSummary(
    val count: Int,
    val sum: BigDecimal,
    val avg: BigDecimal,
    val min: BigDecimal,
    val max: BigDecimal,
    val median: BigDecimal,
  )

  private fun computeStats(values: List<BigDecimal>): StatsSummary? {
    if (values.isEmpty()) return null
    val sorted = values.sorted()
    val sum = values.fold(BigDecimal.ZERO) { acc, v -> acc + v }
    val count = values.size
    val avg = sum.divide(BigDecimal(count), 4, RoundingMode.HALF_UP).stripTrailingZeros()
    val median = if (count % 2 == 1) {
      sorted[count / 2]
    } else {
      (sorted[count / 2 - 1] + sorted[count / 2])
        .divide(BigDecimal(2), 4, RoundingMode.HALF_UP)
        .stripTrailingZeros()
    }
    return StatsSummary(
      count = count,
      sum = sum.stripTrailingZeros(),
      avg = avg,
      min = sorted.first().stripTrailingZeros(),
      max = sorted.last().stripTrailingZeros(),
      median = median,
    )
  }

  private fun parseElementNumber(elem: JsonElement, unparsed: MutableList<String>): BigDecimal? {
    val prim = elem as? JsonPrimitive ?: run {
      unparsed += elem.toString().take(32)
      return null
    }
    if (!prim.isString) {
      val d = prim.doubleOrNull
      return if (d != null && !d.isNaN() && !d.isInfinite()) {
        runCatching { BigDecimal(prim.content) }.getOrNull() ?: BigDecimal.valueOf(d)
      } else {
        unparsed += prim.content.take(32)
        null
      }
    }
    val parsed = parseCurrencyOrNumber(prim.content)
    if (parsed == null) unparsed += prim.content.take(32)
    return parsed
  }

  internal fun parseCurrencyOrNumber(raw: String): BigDecimal? {
    var s = raw.trim()
    if (s.isEmpty()) return null
    var multiplier = BigDecimal.ONE
    val lower = s.lowercase(Locale.ROOT)
    when {
      lower.endsWith("triệu") || lower.endsWith("trieu") -> {
        multiplier = BigDecimal(1_000_000)
        s = s.dropLast(if (lower.endsWith("triệu")) 5 else 5).trim()
      }
      lower.endsWith("tr") && s.dropLast(2).any { it.isDigit() } -> {
        multiplier = BigDecimal(1_000_000)
        s = s.dropLast(2).trim()
      }
      lower.endsWith("k") && s.dropLast(1).any { it.isDigit() } -> {
        multiplier = BigDecimal(1_000)
        s = s.dropLast(1).trim()
      }
    }

    s = currencyStripRegex.replace(s, "")
    if (s.isEmpty()) return null
    if (spaceGroupingRegex.matches(s)) {
      s = s.replace(" ", "").replace("\u00A0", "")
    }

    val normalized = when {
      thousandsDotRegex.matches(s) -> s.replace(".", "")
      thousandsCommaRegex.matches(s) -> s.replace(",", "")
      ',' in s && '.' in s -> {
        val lastDot = s.lastIndexOf('.')
        val lastComma = s.lastIndexOf(',')
        if (lastDot > lastComma) {
          s.replace(",", "")
        } else {
          s.replace(".", "").replace(',', '.')
        }
      }
      ',' in s && s.count { it == ',' } == 1 -> {
        val frac = s.substringAfter(',')
        if (frac.length in 1..2 || frac.length > 3) s.replace(',', '.') else s.replace(",", "")
      }
      else -> s.replace(",", "")
    }
    return runCatching {
      BigDecimal(normalized).multiply(multiplier).stripTrailingZeros()
    }.getOrNull()
  }

  internal fun formatNumber(value: BigDecimal): String {
    val clean = value.stripTrailingZeros()
    val symbols = DecimalFormatSymbols(Locale.US).apply {
      groupingSeparator = ','
      decimalSeparator = '.'
    }
    val df = DecimalFormat("#,##0.####", symbols)
    return df.format(clean)
  }

  private class ExprParser(
    private val input: String,
    private val values: List<Double>,
    private val vars: Map<String, Double>,
  ) {
    private var pos = 0

    fun parse(): Double {
      val result = parseAddSub()
      skipWhitespace()
      if (pos < input.length) {
        throw IllegalArgumentException("Ký tự không hợp lệ '${input[pos]}' ở vị trí $pos")
      }
      return result
    }

    private fun skipWhitespace() {
      while (pos < input.length && input[pos].isWhitespace()) pos++
    }

    private fun parseAddSub(): Double {
      var x = parseMulDiv()
      while (true) {
        skipWhitespace()
        x = when (peek()) {
          '+' -> { pos++; x + parseMulDiv() }
          '-' -> { pos++; x - parseMulDiv() }
          else -> return x
        }
      }
    }

    private fun parseMulDiv(): Double {
      var x = parsePower()
      while (true) {
        skipWhitespace()
        x = when (peek()) {
          '*', '×' -> { pos++; x * parsePower() }
          '/', '÷' -> {
            pos++
            val denom = parsePower()
            if (denom == 0.0) throw ArithmeticException("Chia cho 0")
            x / denom
          }
          '%' -> {
            pos++
            val denom = parsePower()
            if (denom == 0.0) throw ArithmeticException("Chia lấy dư cho 0")
            x % denom
          }
          else -> return x
        }
      }
    }

    private fun parsePower(): Double {
      val base = parseUnary()
      skipWhitespace()
      if (peek() == '^') {
        pos++
        return base.pow(parsePower())
      }
      return base
    }

    private fun parseUnary(): Double {
      skipWhitespace()
      return when (peek()) {
        '+' -> { pos++; parseUnary() }
        '-' -> { pos++; -parseUnary() }
        else -> parsePrimary()
      }
    }

    private fun parsePrimary(): Double {
      skipWhitespace()
      if (peek() == '(') {
        pos++
        val inner = parseAddSub()
        skipWhitespace()
        if (peek() != ')') throw IllegalArgumentException("Thiếu dấu ')' đóng ngoặc")
        pos++
        return inner
      }
      if (pos < input.length && (input[pos].isDigit() || input[pos] == '.')) {
        val start = pos
        while (pos < input.length && (input[pos].isDigit() || input[pos] == '.' || input[pos] == '_')) {
          pos++
        }
        val token = input.substring(start, pos).replace("_", "")
        return token.toDoubleOrNull() ?: throw IllegalArgumentException("Số không hợp lệ: $token")
      }
      if (pos < input.length && (input[pos].isLetter() || input[pos] == '_')) {
        val start = pos
        while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '_')) pos++
        val ident = input.substring(start, pos).lowercase(Locale.ROOT)
        skipWhitespace()
        if (peek() == '(') {
          pos++
          val fnArgs = mutableListOf<Double>()
          skipWhitespace()
          if (peek() != ')') {
            while (true) {
              skipWhitespace()
              // Support shorthand `sum(values)` / `avg(values)`
              if (input.substring(pos).startsWith("values", ignoreCase = true) &&
                (pos + 6 >= input.length || !input[pos + 6].isLetterOrDigit())
              ) {
                pos += 6
                fnArgs.addAll(values)
              } else {
                fnArgs.add(parseAddSub())
              }
              skipWhitespace()
              if (peek() == ',') {
                pos++
              } else {
                break
              }
            }
          }
          if (peek() != ')') throw IllegalArgumentException("Thiếu ')' cho hàm $ident")
          pos++
          return evalFunction(ident, fnArgs)
        }
        return vars[ident] ?: throw IllegalArgumentException("Biến không xác định: $ident")
      }
      throw IllegalArgumentException("Biểu thức không hợp lệ quanh vị trí $pos")
    }

    private fun evalFunction(name: String, fnArgs: List<Double>): Double {
      val target = if (fnArgs.isEmpty() && name in setOf("sum", "avg", "average", "min", "max", "count", "median")) {
        values
      } else {
        fnArgs
      }
      return when (name) {
        "sum" -> target.sum()
        "count" -> target.size.toDouble()
        "avg", "average" -> if (target.isEmpty()) 0.0 else target.sum() / target.size
        "min" -> target.minOrNull() ?: throw IllegalArgumentException("min() cần ít nhất 1 số")
        "max" -> target.maxOrNull() ?: throw IllegalArgumentException("max() cần ít nhất 1 số")
        "median" -> {
          if (target.isEmpty()) throw IllegalArgumentException("median() cần ít nhất 1 số")
          val sorted = target.sorted()
          val m = sorted.size / 2
          if (sorted.size % 2 == 1) sorted[m] else (sorted[m - 1] + sorted[m]) / 2.0
        }
        "abs" -> {
          val v = target.firstOrNull() ?: throw IllegalArgumentException("abs() cần 1 tham số")
          abs(v)
        }
        "round" -> {
          val v = target.firstOrNull() ?: throw IllegalArgumentException("round() cần ít nhất 1 tham số")
          val decimals = target.getOrNull(1)?.toInt()?.coerceIn(0, 6) ?: 0
          val factor = 10.0.pow(decimals)
          round(v * factor) / factor
        }
        else -> throw IllegalArgumentException("Hàm không hỗ trợ: $name")
      }
    }

    private fun peek(): Char? = if (pos < input.length) input[pos] else null
  }
}
