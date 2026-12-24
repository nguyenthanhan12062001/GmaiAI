package com.nexo.mailai.feature.assistant.impl

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight

/**
 * Lightweight pure-Kotlin syntax highlighter (One Dark / Catppuccin Mocha inspired)
 * with zero extra dependencies, supporting dark and light palettes.
 */
object SyntaxHighlighter {

  private data class SyntaxPalette(
    val keyword: Color,
    val string: Color,
    val comment: Color,
    val number: Color,
    val type: Color,
    val annotation: Color,
  )

  private val DarkPalette = SyntaxPalette(
    keyword = Color(0xFFCBA6F7),    // Soft lavender
    string = Color(0xFFA6E3A1),     // Mint green
    comment = Color(0xFF6C7086),    // Muted slate
    number = Color(0xFFFAB387),     // Peach
    type = Color(0xFF89DCEB),       // Sky cyan
    annotation = Color(0xFFF9E2AF), // Soft amber
  )

  private val LightPalette = SyntaxPalette(
    keyword = Color(0xFF6B21A8),
    string = Color(0xFF15803D),
    comment = Color(0xFF64748B),
    number = Color(0xFFC2410C),
    type = Color(0xFF0369A1),
    annotation = Color(0xFFA16207),
  )

  private val COMMON_KEYWORDS = setOf(
    "fun", "val", "var", "class", "object", "interface", "sealed", "data", "enum", "override",
    "private", "public", "internal", "protected", "return", "if", "else", "when", "for", "while",
    "do", "break", "continue", "try", "catch", "finally", "throw", "import", "package", "suspend",
    "companion", "in", "is", "as", "null", "true", "false", "this", "super", "by", "lazy",
    "def", "lambda", "from", "with", "yield", "async", "await", "elif", "pass", "None", "True", "False",
    "function", "const", "let", "export", "default", "new", "typeof", "void", "switch", "case",
    "SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE", "CREATE",
    "TABLE", "ALTER", "DROP", "JOIN", "LEFT", "RIGHT", "INNER", "ON", "AND", "OR", "NOT", "ORDER",
    "BY", "GROUP", "LIMIT", "AS", "INDEX", "PRIMARY", "KEY", "DEFAULT", "NULL",
    "select", "where", "insert", "into", "values", "update", "set", "delete", "create", "table",
    "alter", "drop", "join", "left", "right", "inner", "on", "and", "or", "not", "order", "group", "limit",
    "echo", "fi", "then", "done", "esac", "local", "sudo", "export",
  )

  internal const val MAX_HIGHLIGHT_CHARS = 12_000

  private fun isFollowedByColon(code: String, startIndex: Int): Boolean {
    var k = startIndex
    val n = code.length
    while (k < n && code[k].isWhitespace()) k++
    return k < n && code[k] == ':'
  }

  fun highlight(code: String, language: String, isDark: Boolean): AnnotatedString {
    if (code.isEmpty()) return AnnotatedString("")
    val lang = language.trim().lowercase()
    val p = if (isDark) DarkPalette else LightPalette
    val hashCommentLang = lang in setOf("py", "python", "sh", "bash", "zsh", "shell", "yaml", "yml", "toml", "rb", "ruby")
    val sqlCommentLang = lang == "sql"
    val jsonLike = lang == "json"

    return buildAnnotatedString {
      val n = code.length
      val limit = minOf(n, MAX_HIGHLIGHT_CHARS)
      var i = 0
      while (i < limit) {
        val ch = code[i]
        when {
          // Single-line comment // or # or --
          (ch == '/' && i + 1 < n && code[i + 1] == '/') ||
            (hashCommentLang && ch == '#') ||
            (sqlCommentLang && ch == '-' && i + 1 < n && code[i + 1] == '-') -> {
            val end = code.indexOf('\n', i).let { if (it < 0) n else it }
            pushStyle(SpanStyle(color = p.comment, fontStyle = FontStyle.Italic))
            append(code.substring(i, end))
            pop()
            i = end
          }
          // Block comment /* ... */
          ch == '/' && i + 1 < n && code[i + 1] == '*' -> {
            val end = code.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
            pushStyle(SpanStyle(color = p.comment, fontStyle = FontStyle.Italic))
            append(code.substring(i, end))
            pop()
            i = end
          }
          // Strings "...", '...', `...`
          ch == '"' || ch == '\'' || (ch == '`' && !sqlCommentLang) -> {
            val quote = ch
            var j = i + 1
            while (j < n) {
              if (code[j] == '\\' && j + 1 < n) {
                j += 2
              } else if (code[j] == quote) {
                j++
                break
              } else {
                j++
              }
            }
            val token = code.substring(i, j)
            val isJsonKey = jsonLike && quote == '"' && isFollowedByColon(code, j)
            pushStyle(
              SpanStyle(
                color = if (isJsonKey) p.type else p.string,
                fontWeight = if (isJsonKey) FontWeight.Medium else FontWeight.Normal,
              ),
            )
            append(token)
            pop()
            i = j
          }
          // Annotations @Composable, @Inject
          !jsonLike && ch == '@' && i + 1 < n && code[i + 1].isLetter() -> {
            var j = i + 1
            while (j < n && (code[j].isLetterOrDigit() || code[j] == '_')) j++
            pushStyle(SpanStyle(color = p.annotation))
            append(code.substring(i, j))
            pop()
            i = j
          }
          // Numbers
          ch.isDigit() && (i == 0 || !code[i - 1].isLetterOrDigit() && code[i - 1] != '_') -> {
            var j = i + 1
            while (j < n && (code[j].isLetterOrDigit() || code[j] == '.' || code[j] == '_')) j++
            pushStyle(SpanStyle(color = p.number))
            append(code.substring(i, j))
            pop()
            i = j
          }
          // Identifiers / keywords / PascalCase types
          ch.isLetter() || ch == '_' -> {
            var j = i + 1
            while (j < n && (code[j].isLetterOrDigit() || code[j] == '_')) j++
            val word = code.substring(i, j)
            when {
              word in COMMON_KEYWORDS -> {
                pushStyle(SpanStyle(color = p.keyword, fontWeight = FontWeight.Medium))
                append(word)
                pop()
              }
              word.first().isUpperCase() && word.any { it.isLowerCase() } -> {
                pushStyle(SpanStyle(color = p.type))
                append(word)
                pop()
              }
              else -> append(word)
            }
            i = j
          }
          else -> {
            append(ch)
            i++
          }
        }
      }
      if (i < n) {
        append(code.substring(i))
      }
    }
  }
}
