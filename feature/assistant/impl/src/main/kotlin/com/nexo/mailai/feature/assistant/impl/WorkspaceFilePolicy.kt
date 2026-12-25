package com.nexo.mailai.feature.assistant.impl

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class XlsxSheetInput(
  val name: String,
  val headers: List<String>,
  val rows: List<List<String>>,
)

data class WorkspaceFileInfo(
  val fileId: String,
  val fileName: String,
  val relativePath: String,
  val absolutePath: String,
  val mimeType: String,
  val sizeBytes: Long,
  val modifiedAtMs: Long,
)

/** Pure-Kotlin sanitization, CSV formula escaping, Zip-Slip guard & OOXML XLSX/DOCX writer. */
internal object WorkspaceFilePolicy {
  const val MAX_FILE_BYTES = 5L * 1024L * 1024L
  const val MAX_CONVERSATION_BYTES = 50L * 1024L * 1024L
  const val MAX_ZIP_ENTRIES = 50
  const val MAX_UNZIP_TOTAL_BYTES = 25L * 1024L * 1024L

  private val signedNumberRegex = Regex("""^[+-]?\d+([.,]\d+)?$""")

  fun safeSegment(raw: String): String =
    raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").trim('.').take(72).ifBlank { "default" }

  fun normalizeFormat(rawFormat: String?, fallbackName: String): String {
    val f = rawFormat?.trim()?.lowercase().orEmpty().removePrefix(".")
    if (f in setOf("txt", "md", "csv", "json", "html", "xlsx", "docx", "pdf", "zip")) return f
    val ext = fallbackName.substringAfterLast('.', "").trim().lowercase()
    return if (ext in setOf("txt", "md", "csv", "json", "html", "xlsx", "docx", "pdf", "zip")) ext else "txt"
  }

  fun mimeTypeForExtension(ext: String): String = when (ext.lowercase()) {
    "txt" -> "text/plain"
    "md" -> "text/markdown"
    "csv" -> "text/csv"
    "json" -> "application/json"
    "html" -> "text/html"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "pdf" -> "application/pdf"
    "zip" -> "application/zip"
    else -> "application/octet-stream"
  }

  fun sanitizeFileName(rawName: String, forcedExt: String? = null): String {
    val stripped = rawName
      .replace('\\', '/')
      .substringAfterLast('/')
      .replace("..", "")
      .replace(Regex("[\\u0000-\\u001F<>:\"|?*]"), "_")
      .trim(' ', '.')
    val baseRaw = if (forcedExt != null) {
      stripped.substringBeforeLast('.').ifBlank { stripped }
    } else {
      stripped
    }
    val safeBase = baseRaw
      .replace(Regex("[^\\p{L}0-9._\\-\\s()]"), "_")
      .replace(Regex("\\s+"), "_")
      .trim('_', '.', ' ')
      .take(64)
      .ifBlank { "tep_tin" }
    val ext = forcedExt?.lowercase()?.trim('.')?.takeIf { it.isNotBlank() }
    return if (ext != null) "$safeBase.$ext" else safeBase
  }

  /** Prevents CSV/Excel formula injection (=, +, -, @, tab, CR) unless plain signed number. */
  fun escapeCsvCell(value: String): String {
    val clean = value.replace("\r\n", "\n").replace('\r', '\n')
    val trimmed = clean.trimStart()
    val neutralized = if (
      trimmed.isNotEmpty() &&
      trimmed[0] in charArrayOf('=', '+', '-', '@', '\t') &&
      !signedNumberRegex.matches(trimmed)
    ) {
      "'$clean"
    } else {
      clean
    }
    val needsQuotes = neutralized.any { it == ',' || it == '"' || it == '\n' || it == ';' }
    return if (needsQuotes) "\"${neutralized.replace("\"", "\"\"")}\"" else neutralized
  }

  fun encodeCsvWithBom(headers: List<String>, rows: List<List<String>>): ByteArray {
    val sb = StringBuilder()
    sb.append('\uFEFF')
    if (headers.isNotEmpty()) {
      sb.append(headers.joinToString(",") { escapeCsvCell(it) }).append("\r\n")
    }
    rows.forEach { row ->
      sb.append(row.joinToString(",") { escapeCsvCell(it) }).append("\r\n")
    }
    return sb.toString().toByteArray(StandardCharsets.UTF_8)
  }

  fun isSafeZipEntryPath(entryName: String): Boolean {
    if (entryName.isBlank()) return false
    if (entryName.contains('\u0000')) return false
    if (entryName.startsWith("/") || entryName.startsWith("\\")) return false
    if (entryName.contains(':')) return false
    val normalized = entryName.replace('\\', '/')
    val segments = normalized.split('/')
    return segments.none { it == ".." || it == "." }
  }

  fun columnIndexToLetters(indexZeroBased: Int): String {
    var n = indexZeroBased + 1
    val sb = StringBuilder()
    while (n > 0) {
      val rem = (n - 1) % 26
      sb.append(('A'.code + rem).toChar())
      n = (n - 1) / 26
    }
    return sb.reverse().toString()
  }

  private fun xmlEscape(text: String): String = buildString(text.length) {
    text.forEach { ch ->
      when (ch) {
        '&' -> append("&amp;")
        '<' -> append("&lt;")
        '>' -> append("&gt;")
        '"' -> append("&quot;")
        '\'' -> append("&apos;")
        else -> {
          val code = ch.code
          if (code == 0x9 || code == 0xA || code == 0xD || code >= 0x20) append(ch)
        }
      }
    }
  }

  private fun shouldWriteAsNumericCell(raw: String): Boolean {
    val t = raw.trim()
    if (t.isEmpty()) return false
    if (t.length > 1 && t.startsWith("0") && t[1].isDigit()) return false
    if (t.startsWith("+")) return false
    val number = t.toDoubleOrNull() ?: return false
    if (!number.isFinite()) return false
    if (t.count { it.isDigit() } > 12) return false
    return true
  }

  /** Builds a minimal valid OOXML .xlsx package with inline strings & safe numeric cells (zero formulas). */
  fun buildXlsxBytes(sheetsInput: List<XlsxSheetInput>): ByteArray {
    val sheets = if (sheetsInput.isEmpty()) {
      listOf(XlsxSheetInput("Sheet1", emptyList(), emptyList()))
    } else {
      sheetsInput.mapIndexed { idx, s ->
        val cleanName = s.name.replace(Regex("[\\\\/?*\\[\\]:]"), "_").trim().take(28).ifBlank { "Sheet${idx + 1}" }
        s.copy(name = cleanName)
      }
    }
    val baos = ByteArrayOutputStream()
    ZipOutputStream(baos).use { zip ->
      val contentTypes = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
        append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
        append("""<Default Extension="xml" ContentType="application/xml"/>""")
        append("""<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""")
        append("""<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""")
        sheets.indices.forEach { i ->
          append("""<Override PartName="/xl/worksheets/sheet${i + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
        }
        append("""</Types>""")
      }
      putZipXml(zip, "[Content_Types].xml", contentTypes)

      val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        |<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
        |<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
        |</Relationships>""".trimMargin()
      putZipXml(zip, "_rels/.rels", rootRels)

      val workbook = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""")
        append("""<sheets>""")
        sheets.forEachIndexed { idx, s ->
          append("""<sheet name="${xmlEscape(s.name)}" sheetId="${idx + 1}" r:id="rId${idx + 1}"/>""")
        }
        append("""</sheets></workbook>""")
      }
      putZipXml(zip, "xl/workbook.xml", workbook)

      val wbRels = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        sheets.indices.forEach { idx ->
          append("""<Relationship Id="rId${idx + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${idx + 1}.xml"/>""")
        }
        append("""<Relationship Id="rId${sheets.size + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""")
        append("""</Relationships>""")
      }
      putZipXml(zip, "xl/_rels/workbook.xml.rels", wbRels)

      val styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        |<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
        |<fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts>
        |<fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
        |<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
        |<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
        |<cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/></cellXfs>
        |</styleSheet>""".trimMargin()
      putZipXml(zip, "xl/styles.xml", styles)

      sheets.forEachIndexed { idx, sheet ->
        val allRows = buildList {
          if (sheet.headers.isNotEmpty()) add(sheet.headers to true)
          sheet.rows.forEach { add(it to false) }
        }
        val xml = buildString {
          append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
          append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
          allRows.forEachIndexed { rowIdx, (cells, isHeader) ->
            val rNum = rowIdx + 1
            append("""<row r="$rNum">""")
            cells.forEachIndexed { colIdx, rawCell ->
              val ref = "${columnIndexToLetters(colIdx)}$rNum"
              val styleAttr = if (isHeader) """ s="1"""" else ""
              val safeRaw = if (rawCell.trimStart().startsWith("=")) "'$rawCell" else rawCell
              if (!isHeader && shouldWriteAsNumericCell(safeRaw)) {
                append("""<c r="$ref" t="n"><v>${safeRaw.trim()}</v></c>""")
              } else {
                append("""<c r="$ref" t="inlineStr"$styleAttr><is><t xml:space="preserve">${xmlEscape(safeRaw)}</t></is></c>""")
              }
            }
            append("""</row>""")
          }
          append("""</sheetData></worksheet>""")
        }
        putZipXml(zip, "xl/worksheets/sheet${idx + 1}.xml", xml)
      }
    }
    return baos.toByteArray()
  }

  /** Builds a minimal valid OOXML .docx package supporting headings, bullets, paragraphs, and tables. */
  fun buildDocxBytes(
    title: String,
    body: String,
    sheets: List<XlsxSheetInput> = emptyList(),
  ): ByteArray {
    val baos = ByteArrayOutputStream()
    ZipOutputStream(baos).use { zip ->
      val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        |<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
        |<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
        |<Default Extension="xml" ContentType="application/xml"/>
        |<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
        |</Types>""".trimMargin()
      putZipXml(zip, "[Content_Types].xml", contentTypes)

      val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        |<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
        |<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
        |</Relationships>""".trimMargin()
      putZipXml(zip, "_rels/.rels", rootRels)

      val docXml = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")
        if (title.isNotBlank()) {
          append(docxParagraph(title.trim(), bold = true, sizeHalfPoints = 32))
        }
        val lines = body.replace("\r\n", "\n").lines()
        lines.forEach { rawLine ->
          val trimmed = rawLine.trim()
          when {
            trimmed.isEmpty() -> append("""<w:p/>""")
            trimmed.startsWith("### ") -> append(docxParagraph(trimmed.removePrefix("### "), bold = true, sizeHalfPoints = 24))
            trimmed.startsWith("## ") -> append(docxParagraph(trimmed.removePrefix("## "), bold = true, sizeHalfPoints = 26))
            trimmed.startsWith("# ") -> append(docxParagraph(trimmed.removePrefix("# "), bold = true, sizeHalfPoints = 30))
            trimmed.startsWith("- ") || trimmed.startsWith("* ") ->
              append(docxParagraph("• " + trimmed.drop(2), bold = false, sizeHalfPoints = 22))
            else -> append(docxParagraph(rawLine.trimEnd(), bold = false, sizeHalfPoints = 22))
          }
        }
        sheets.forEach { sheet ->
          if (sheet.name.isNotBlank()) {
            append(docxParagraph(sheet.name, bold = true, sizeHalfPoints = 24))
          }
          append("""<w:tbl><w:tblPr><w:tblW w:w="0" w:type="auto"/><w:tblBorders>""")
          append("""<w:top w:val="single" w:sz="4" w:space="0" w:color="auto"/>""")
          append("""<w:left w:val="single" w:sz="4" w:space="0" w:color="auto"/>""")
          append("""<w:bottom w:val="single" w:sz="4" w:space="0" w:color="auto"/>""")
          append("""<w:right w:val="single" w:sz="4" w:space="0" w:color="auto"/>""")
          append("""<w:insideH w:val="single" w:sz="4" w:space="0" w:color="auto"/>""")
          append("""<w:insideV w:val="single" w:sz="4" w:space="0" w:color="auto"/>""")
          append("""</w:tblBorders></w:tblPr>""")
          if (sheet.headers.isNotEmpty()) {
            append(docxTableRow(sheet.headers, bold = true))
          }
          sheet.rows.forEach { r ->
            append(docxTableRow(r, bold = false))
          }
          append("""</w:tbl><w:p/>""")
        }
        append("""<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/></w:sectPr>""")
        append("""</w:body></w:document>""")
      }
      putZipXml(zip, "word/document.xml", docXml)
    }
    return baos.toByteArray()
  }

  private fun docxParagraph(text: String, bold: Boolean, sizeHalfPoints: Int): String = buildString {
    append("""<w:p><w:r><w:rPr>""")
    if (bold) append("""<w:b/>""")
    append("""<w:sz w:val="$sizeHalfPoints"/><w:szCs w:val="$sizeHalfPoints"/>""")
    append("""</w:rPr><w:t xml:space="preserve">${xmlEscape(text)}</w:t></w:r></w:p>""")
  }

  private fun docxTableRow(cells: List<String>, bold: Boolean): String = buildString {
    append("""<w:tr>""")
    cells.forEach { cell ->
      append("""<w:tc><w:p><w:r><w:rPr>""")
      if (bold) append("""<w:b/>""")
      append("""<w:sz w:val="20"/></w:rPr><w:t xml:space="preserve">${xmlEscape(cell)}</w:t></w:r></w:p></w:tc>""")
    }
    append("""</w:tr>""")
  }

  private fun putZipXml(zip: ZipOutputStream, entryName: String, content: String) {
    zip.putNextEntry(ZipEntry(entryName))
    zip.write(content.toByteArray(StandardCharsets.UTF_8))
    zip.closeEntry()
  }
}
