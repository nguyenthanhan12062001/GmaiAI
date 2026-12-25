package com.nexo.mailai.feature.assistant.impl

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import com.nexo.mailai.core.designsystem.MonoFontFamily

internal enum class CalloutKind { NOTE, TIP, WARNING, IMPORTANT }

internal sealed interface MdBlock {
  data class Paragraph(val text: String) : MdBlock
  data class Heading(val level: Int, val text: String) : MdBlock
  data class CodeBlock(val language: String, val code: String) : MdBlock
  data class BlockQuote(val text: String) : MdBlock
  data class Callout(val kind: CalloutKind, val title: String, val text: String) : MdBlock
  data class Bullet(val text: String) : MdBlock
  data class OrderedItem(val number: Int, val text: String) : MdBlock
  data class CheckItem(val id: Int, val checked: Boolean, val text: String) : MdBlock
  data object HorizontalRule : MdBlock
  data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock
}

internal const val TAG_LINK = "URL"
internal const val TAG_CITATION = "CIT"

private val orderedListRegex = Regex("""^(\d+)\.\s+(.*)$""")
private val calloutHeaderRegex = Regex("""^\[!(NOTE|TIP|WARNING|IMPORTANT)\]\s*(.*)$""", RegexOption.IGNORE_CASE)
private val hrRegex = Regex("""^(\-{3,}|\*{3,}|_{3,})$""")
private val citationRegex = Regex("""\[(\d{1,2})]""")

internal fun parseMarkdownBlocks(raw: String): List<MdBlock> {
  val lines = raw.replace("\r\n", "\n").split("\n")
  val out = mutableListOf<MdBlock>()
  var i = 0
  var checkId = 0
  while (i < lines.size) {
    val line = lines[i]
    val trimmed = line.trim()
    when {
      trimmed.isEmpty() -> i++
      hrRegex.matches(trimmed) -> {
        out += MdBlock.HorizontalRule
        i++
      }
      trimmed.startsWith("```") -> {
        val lang = trimmed.removePrefix("```").trim()
        val buf = StringBuilder()
        i++
        while (i < lines.size && !lines[i].trim().startsWith("```")) {
          if (buf.isNotEmpty()) buf.append('\n')
          buf.append(lines[i])
          i++
        }
        if (i < lines.size) i++
        out += MdBlock.CodeBlock(lang, buf.toString())
      }
      trimmed.startsWith("|") && i + 1 < lines.size && lines[i + 1].trim().contains("---") -> {
        val headers = splitTableRow(trimmed)
        i += 2
        val rows = mutableListOf<List<String>>()
        while (i < lines.size && lines[i].trim().startsWith("|")) {
          rows += splitTableRow(lines[i].trim())
          i++
        }
        out += MdBlock.Table(headers, rows)
      }
      trimmed.startsWith("### ") -> { out += MdBlock.Heading(3, trimmed.drop(4)); i++ }
      trimmed.startsWith("## ") -> { out += MdBlock.Heading(2, trimmed.drop(3)); i++ }
      trimmed.startsWith("# ") -> { out += MdBlock.Heading(1, trimmed.drop(2)); i++ }
      trimmed.startsWith("- [x] ", ignoreCase = true) -> {
        out += MdBlock.CheckItem(checkId++, true, trimmed.drop(6)); i++
      }
      trimmed.startsWith("- [ ] ") -> {
        out += MdBlock.CheckItem(checkId++, false, trimmed.drop(6)); i++
      }
      trimmed.startsWith("> ") || trimmed == ">" -> {
        val buf = mutableListOf<String>()
        while (i < lines.size && (lines[i].trim().startsWith("> ") || lines[i].trim() == ">")) {
          buf += lines[i].trim().removePrefix(">").trimStart()
          i++
        }
        val firstMatch = buf.firstOrNull()?.let { calloutHeaderRegex.matchEntire(it.trim()) }
        if (firstMatch != null) {
          val kind = runCatching { CalloutKind.valueOf(firstMatch.groupValues[1].uppercase()) }.getOrDefault(CalloutKind.NOTE)
          val title = firstMatch.groupValues[2].trim()
          val body = buf.drop(1).joinToString("\n").trim()
          out += MdBlock.Callout(kind, title, body)
        } else {
          out += MdBlock.BlockQuote(buf.joinToString("\n"))
        }
      }
      orderedListRegex.matches(trimmed) -> {
        val m = orderedListRegex.matchEntire(trimmed)!!
        out += MdBlock.OrderedItem(m.groupValues[1].toIntOrNull() ?: 1, m.groupValues[2])
        i++
      }
      trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
        out += MdBlock.Bullet(trimmed.drop(2)); i++
      }
      else -> {
        val buf = mutableListOf<String>()
        while (i < lines.size) {
          val cur = lines[i].trim()
          if (cur.isEmpty() || hrRegex.matches(cur) || cur.startsWith("```") || cur.startsWith("#") ||
            cur.startsWith("- ") || cur.startsWith("* ") || cur.startsWith("> ") || cur == ">" ||
            orderedListRegex.matches(cur) ||
            (cur.startsWith("|") && i + 1 < lines.size && lines[i + 1].trim().contains("---"))
          ) break
          buf += lines[i]
          i++
        }
        out += MdBlock.Paragraph(buf.joinToString("\n"))
      }
    }
  }
  return out
}

private fun splitTableRow(row: String): List<String> =
  row.trim().trim('|').split('|').map { it.trim() }

internal fun parseInlineMarkdown(
  text: String,
  inlineCodeBg: Color,
  inlineCodeFg: Color,
  linkColor: Color,
  citationBg: Color,
  citationFg: Color,
  strikeColor: Color,
  webSourceCount: Int,
): AnnotatedString = buildAnnotatedString {
  var i = 0
  while (i < text.length) {
    when {
      text.startsWith("**", i) -> {
        val end = text.indexOf("**", i + 2)
        if (end > i + 2) {
          withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text.substring(i + 2, end)) }
          i = end + 2
        } else {
          append("**"); i += 2
        }
      }
      text.startsWith("~~", i) -> {
        val end = text.indexOf("~~", i + 2)
        if (end > i + 2) {
          withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = strikeColor)) {
            append(text.substring(i + 2, end))
          }
          i = end + 2
        } else {
          append("~~"); i += 2
        }
      }
      text.startsWith("`", i) -> {
        val end = text.indexOf('`', i + 1)
        if (end > i + 1) {
          withStyle(
            SpanStyle(
              fontFamily = MonoFontFamily,
              fontSize = 13.5.sp,
              background = inlineCodeBg,
              color = inlineCodeFg,
            ),
          ) {
            append(" ${text.substring(i + 1, end)} ")
          }
          i = end + 1
        } else {
          append('`'); i++
        }
      }
      text[i] == '[' -> {
        val closeBracket = text.indexOf(']', i + 1)
        if (closeBracket > i + 1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
          val closeParen = text.indexOf(')', closeBracket + 2)
          if (closeParen > closeBracket + 2) {
            val label = text.substring(i + 1, closeBracket)
            val url = text.substring(closeBracket + 2, closeParen).trim()
            if (url.startsWith("http://") || url.startsWith("https://")) {
              pushStringAnnotation(tag = TAG_LINK, annotation = url)
              withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
                append(label)
              }
              pop()
              i = closeParen + 1
              continue
            }
          }
        }
        val citMatch = if (webSourceCount > 0) citationRegex.matchAt(text, i) else null
        val citNum = citMatch?.groupValues?.get(1)?.toIntOrNull()
        if (citMatch != null && citNum != null && citNum in 1..webSourceCount) {
          pushStringAnnotation(tag = TAG_CITATION, annotation = citNum.toString())
          withStyle(
            SpanStyle(
              background = citationBg,
              color = citationFg,
              fontSize = 11.5.sp,
              fontWeight = FontWeight.SemiBold,
            ),
          ) {
            append(" $citNum ")
          }
          pop()
          i += citMatch.value.length
        } else {
          append('['); i++
        }
      }
      text.startsWith("*", i) -> {
        val end = text.indexOf('*', i + 1)
        if (end > i + 1) {
          withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(text.substring(i + 1, end)) }
          i = end + 1
        } else {
          append('*'); i++
        }
      }
      else -> {
        append(text[i]); i++
      }
    }
  }
}
