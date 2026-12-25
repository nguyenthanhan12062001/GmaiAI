package com.nexo.mailai.feature.assistant.impl

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.AiArtifact
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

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

/** Pure-Kotlin sanitization, CSV formula escaping, Zip-Slip guard & OOXML XLSX writer. */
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
    if (f in setOf("txt", "md", "csv", "json", "html", "xlsx", "pdf", "zip")) return f
    val ext = fallbackName.substringAfterLast('.', "").trim().lowercase()
    return if (ext in setOf("txt", "md", "csv", "json", "html", "xlsx", "pdf", "zip")) ext else "txt"
  }

  fun mimeTypeForExtension(ext: String): String = when (ext.lowercase()) {
    "txt" -> "text/plain"
    "md" -> "text/markdown"
    "csv" -> "text/csv"
    "json" -> "application/json"
    "html" -> "text/html"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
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
    // Preserve leading zeros (phone numbers, postal codes, invoice IDs) as strings.
    if (t.length > 1 && t.startsWith("0") && t[1].isDigit()) return false
    if (t.startsWith("+")) return false
    val number = t.toDoubleOrNull() ?: return false
    if (!number.isFinite()) return false
    // Very long integer (>12 digits) stays text to preserve precision in Excel.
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
      // [Content_Types].xml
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

      // _rels/.rels
      val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        |<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
        |<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
        |</Relationships>""".trimMargin()
      putZipXml(zip, "_rels/.rels", rootRels)

      // xl/workbook.xml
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

      // xl/_rels/workbook.xml.rels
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

      // xl/styles.xml (bold header style index=1, normal index=0)
      val styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        |<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
        |<fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts>
        |<fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
        |<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
        |<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
        |<cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/></cellXfs>
        |</styleSheet>""".trimMargin()
      putZipXml(zip, "xl/styles.xml", styles)

      // xl/worksheets/sheetN.xml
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

  private fun putZipXml(zip: ZipOutputStream, entryName: String, content: String) {
    zip.putNextEntry(ZipEntry(entryName))
    zip.write(content.toByteArray(StandardCharsets.UTF_8))
    zip.closeEntry()
  }
}

@Singleton
class WorkspaceFileManager @Inject constructor(
  @ApplicationContext private val context: Context,
) {

  private fun workspaceRoot(): File = File(context.filesDir, "workspace").apply { mkdirs() }

  fun conversationDir(accountId: String, conversationId: String): File =
    File(workspaceRoot(), "${WorkspaceFilePolicy.safeSegment(accountId)}/${WorkspaceFilePolicy.safeSegment(conversationId)}")
      .apply { mkdirs() }

  fun listFiles(accountId: String, conversationId: String): List<WorkspaceFileInfo> {
    val dir = conversationDir(accountId, conversationId)
    return dir.walkTopDown()
      .filter { it.isFile }
      .map { toInfo(dir, it) }
      .sortedByDescending { it.modifiedAtMs }
      .toList()
  }

  fun resolveFile(accountId: String, conversationId: String, fileIdOrName: String): File? {
    val clean = fileIdOrName.trim().trimStart('/')
    if (clean.isEmpty()) return null
    val dir = conversationDir(accountId, conversationId)
    val direct = File(dir, clean)
    val canonicalRoot = runCatching { dir.canonicalPath }.getOrNull() ?: return null
    val canonicalDirect = runCatching { direct.canonicalPath }.getOrNull()
    if (canonicalDirect != null && canonicalDirect.startsWith(canonicalRoot + File.separator) && direct.isFile) {
      return direct
    }
    // Search matching relative path or file name inside conversation workspace
    return dir.walkTopDown()
      .filter { it.isFile }
      .firstOrNull { f ->
        val rel = f.relativeTo(dir).path.replace('\\', '/')
        rel == clean || f.name.equals(clean, ignoreCase = true)
      }
  }

  fun resolveFileAcrossWorkspace(filePath: String): File? {
    val f = File(filePath)
    if (f.isFile && runCatching { f.canonicalPath.startsWith(workspaceRoot().canonicalPath) }.getOrDefault(false)) {
      return f
    }
    return null
  }

  fun createFile(
    accountId: String,
    conversationId: String,
    name: String,
    format: String?,
    textContent: String? = null,
    sheets: List<XlsxSheetInput> = emptyList(),
  ): Result<Pair<WorkspaceFileInfo, AiArtifact>> = runCatching {
    val ext = WorkspaceFilePolicy.normalizeFormat(format, name)
    val bytes: ByteArray = when (ext) {
      "xlsx" -> {
        val effectiveSheets = if (sheets.isNotEmpty()) sheets else parseMarkdownOrTextToSheet(textContent.orEmpty())
        WorkspaceFilePolicy.buildXlsxBytes(effectiveSheets)
      }
      "csv" -> {
        if (sheets.isNotEmpty()) {
          val first = sheets.first()
          WorkspaceFilePolicy.encodeCsvWithBom(first.headers, first.rows)
        } else {
          val raw = textContent.orEmpty()
          val withBom = if (raw.startsWith("\uFEFF")) raw else "\uFEFF$raw"
          withBom.toByteArray(StandardCharsets.UTF_8)
        }
      }
      "pdf" -> buildPdfBytes(name.substringBeforeLast('.').ifBlank { "Tài liệu MailAI" }, textContent.orEmpty())
      else -> textContent.orEmpty().toByteArray(StandardCharsets.UTF_8)
    }

    val saved = writeVersionedFile(accountId, conversationId, name, ext, bytes).getOrThrow()
    val artifact = AiArtifact(
      id = safeId("file_${System.nanoTime()}"),
      kind = "file",
      title = saved.fileName,
      content = textContent?.take(280).orEmpty().ifBlank { "Tệp ${ext.uppercase()} (${formatBytes(saved.sizeBytes)})" },
      fileName = saved.fileName,
      filePath = saved.absolutePath,
      mimeType = saved.mimeType,
      sizeBytes = saved.sizeBytes,
    )
    saved to artifact
  }

  fun writeVersionedFile(
    accountId: String,
    conversationId: String,
    requestedName: String,
    forcedExt: String? = null,
    bytes: ByteArray,
    subDir: String = "",
  ): Result<WorkspaceFileInfo> = runCatching {
    require(bytes.size <= WorkspaceFilePolicy.MAX_FILE_BYTES) {
      "Kích thước tệp vượt quá giới hạn 5 MB (${bytes.size / 1024} KB)."
    }
    val dir = conversationDir(accountId, conversationId)
    val usedBytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    require(usedBytes + bytes.size <= WorkspaceFilePolicy.MAX_CONVERSATION_BYTES) {
      "Dung lượng tệp của cuộc trò chuyện vượt giới hạn 50 MB."
    }

    val targetDir = if (subDir.isBlank()) dir else File(dir, WorkspaceFilePolicy.safeSegment(subDir)).apply { mkdirs() }
    val sanitized = WorkspaceFilePolicy.sanitizeFileName(requestedName, forcedExt)
    val dotIdx = sanitized.lastIndexOf('.')
    val stem = if (dotIdx > 0) sanitized.substring(0, dotIdx) else sanitized
    val ext = if (dotIdx > 0) sanitized.substring(dotIdx) else ""

    var candidate = File(targetDir, sanitized)
    var version = 2
    while (candidate.exists() && version <= 99) {
      candidate = File(targetDir, "${stem}_v$version$ext")
      version++
    }
    FileOutputStream(candidate).use { it.write(bytes) }
    toInfo(dir, candidate)
  }

  fun unzipFile(
    accountId: String,
    conversationId: String,
    zipFileId: String,
  ): Result<List<WorkspaceFileInfo>> = runCatching {
    val zipFile = resolveFile(accountId, conversationId, zipFileId)
      ?: error("Không tìm thấy tệp ZIP: $zipFileId")
    val convDir = conversationDir(accountId, conversationId)
    val extractFolderName = WorkspaceFilePolicy.safeSegment(zipFile.nameWithoutExtension)
    val destRoot = File(convDir, "unzipped_$extractFolderName").apply { mkdirs() }
    val destCanonical = destRoot.canonicalPath

    val extracted = mutableListOf<WorkspaceFileInfo>()
    var totalUncompressed = 0L
    var entryCount = 0

    ZipInputStream(FileInputStream(zipFile)).use { zis ->
      var entry = zis.nextEntry
      while (entry != null) {
        if (!entry.isDirectory) {
          entryCount++
          require(entryCount <= WorkspaceFilePolicy.MAX_ZIP_ENTRIES) {
            "Tệp ZIP có quá ${WorkspaceFilePolicy.MAX_ZIP_ENTRIES} tệp bên trong."
          }
          require(WorkspaceFilePolicy.isSafeZipEntryPath(entry.name)) {
            "Đường dẫn không an toàn trong ZIP: ${entry.name}"
          }
          val outFile = File(destRoot, entry.name)
          val outCanonical = outFile.canonicalPath
          require(outCanonical.startsWith(destCanonical + File.separator)) {
            "Phát hiện đường dẫn thoát thư mục (Zip-Slip): ${entry.name}"
          }
          outFile.parentFile?.mkdirs()
          val buf = ByteArray(8192)
          FileOutputStream(outFile).use { fos ->
            while (true) {
              val n = zis.read(buf)
              if (n <= 0) break
              totalUncompressed += n
              require(totalUncompressed <= WorkspaceFilePolicy.MAX_UNZIP_TOTAL_BYTES) {
                "Tổng dung lượng sau giải nén vượt quá 25 MB."
              }
              fos.write(buf, 0, n)
            }
          }
          extracted += toInfo(convDir, outFile)
        }
        zis.closeEntry()
        entry = zis.nextEntry
      }
    }
    extracted
  }

  fun zipFiles(
    accountId: String,
    conversationId: String,
    fileIds: List<String>,
    outputName: String,
  ): Result<Pair<WorkspaceFileInfo, AiArtifact>> = runCatching {
    val files = fileIds.mapNotNull { resolveFile(accountId, conversationId, it) }.distinctBy { it.canonicalPath }
    require(files.isNotEmpty()) { "Không tìm thấy tệp nào để nén." }
    val convDir = conversationDir(accountId, conversationId)
    val baos = ByteArrayOutputStream()
    ZipOutputStream(baos).use { zos ->
      files.forEach { file ->
        val rel = file.relativeTo(convDir).path.replace('\\', '/')
        zos.putNextEntry(ZipEntry(rel))
        FileInputStream(file).use { it.copyTo(zos) }
        zos.closeEntry()
      }
    }
    val saved = writeVersionedFile(accountId, conversationId, outputName, "zip", baos.toByteArray()).getOrThrow()
    val artifact = AiArtifact(
      id = safeId("zip_${System.nanoTime()}"),
      kind = "file",
      title = saved.fileName,
      content = "Gói nén ${files.size} tệp (${formatBytes(saved.sizeBytes)})",
      fileName = saved.fileName,
      filePath = saved.absolutePath,
      mimeType = "application/zip",
      sizeBytes = saved.sizeBytes,
    )
    saved to artifact
  }

  fun deleteFile(accountId: String, conversationId: String, fileId: String): Boolean {
    val f = resolveFile(accountId, conversationId, fileId) ?: return false
    return f.delete()
  }

  fun deleteConversationWorkspace(accountId: String, conversationId: String) {
    runCatching {
      val dir = File(workspaceRoot(), "${WorkspaceFilePolicy.safeSegment(accountId)}/${WorkspaceFilePolicy.safeSegment(conversationId)}")
      if (dir.exists()) dir.deleteRecursively()
    }
  }

  fun deleteConversationWorkspaceById(conversationId: String) {
    val seg = WorkspaceFilePolicy.safeSegment(conversationId)
    runCatching {
      workspaceRoot().listFiles()?.forEach { accDir ->
        if (accDir.isDirectory) {
          val target = File(accDir, seg)
          if (target.exists()) target.deleteRecursively()
        }
      }
    }
  }

  fun getFileProviderUri(file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

  fun saveToDownloads(file: File, mimeType: String): Result<String> = runCatching {
    require(file.exists() && file.isFile) { "Tệp không còn tồn tại." }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, file.name)
        put(MediaStore.Downloads.MIME_TYPE, mimeType)
        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/MailAI")
        put(MediaStore.Downloads.IS_PENDING, 1)
      }
      val resolver = context.contentResolver
      val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?: error("Không thể tạo tệp trong thư mục Tải xuống.")
      resolver.openOutputStream(uri)?.use { out ->
        FileInputStream(file).use { it.copyTo(out) }
      } ?: error("Không thể ghi vào thư mục Tải xuống.")
      values.clear()
      values.put(MediaStore.Downloads.IS_PENDING, 0)
      resolver.update(uri, values, null, null)
      "Đã lưu ${file.name} vào Tải xuống/MailAI"
    } else {
      val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "MailAI").apply { mkdirs() }
      val dest = File(fallbackDir, file.name)
      file.copyTo(dest, overwrite = true)
      "Đã lưu vào ${dest.absolutePath}"
    }
  }

  private fun toInfo(root: File, file: File): WorkspaceFileInfo {
    val rel = file.relativeTo(root).path.replace('\\', '/')
    val ext = file.extension.lowercase()
    return WorkspaceFileInfo(
      fileId = rel,
      fileName = file.name,
      relativePath = rel,
      absolutePath = file.absolutePath,
      mimeType = WorkspaceFilePolicy.mimeTypeForExtension(ext),
      sizeBytes = file.length(),
      modifiedAtMs = file.lastModified(),
    )
  }

  private fun parseMarkdownOrTextToSheet(text: String): List<XlsxSheetInput> {
    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("|---") }
    if (lines.any { it.contains('|') }) {
      val parsed = lines.map { line ->
        line.trim('|').split('|').map { it.trim() }
      }
      val headers = parsed.firstOrNull().orEmpty()
      val rows = if (parsed.size > 1) parsed.drop(1) else emptyList()
      return listOf(XlsxSheetInput("Sheet1", headers, rows))
    }
    if (lines.any { it.contains(',') }) {
      val parsed = lines.map { it.split(',').map { c -> c.trim() } }
      return listOf(XlsxSheetInput("Sheet1", parsed.firstOrNull().orEmpty(), parsed.drop(1)))
    }
    return listOf(XlsxSheetInput("Sheet1", listOf("Nội dung"), lines.map { listOf(it) }))
  }

  private fun buildPdfBytes(title: String, body: String): ByteArray {
    val pdf = PdfDocument()
    val pageW = 595
    val pageH = 842
    val margin = 42f
    val maxTextW = pageW - margin * 2
    val titlePaint = Paint().apply { color = Color.BLACK; textSize = 15f; isFakeBoldText = true; isAntiAlias = true }
    val bodyPaint = Paint().apply { color = Color.DKGRAY; textSize = 10.5f; isAntiAlias = true }

    val wrapped = wrapLines(body.ifBlank { "(Trống)" }, bodyPaint, maxTextW)
    var pageNum = 1
    var page = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
    var y = margin + 12f
    page.canvas.drawText(title.take(64), margin, y, titlePaint)
    y += 24f

    for (line in wrapped) {
      if (y > pageH - margin) {
        pdf.finishPage(page)
        pageNum++
        page = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
        y = margin + 12f
      }
      page.canvas.drawText(line, margin, y, bodyPaint)
      y += 15f
    }
    pdf.finishPage(page)
    val out = ByteArrayOutputStream()
    pdf.writeTo(out)
    pdf.close()
    return out.toByteArray()
  }

  private fun wrapLines(text: String, paint: Paint, maxW: Float): List<String> {
    val result = mutableListOf<String>()
    text.lines().forEach { para ->
      if (para.isBlank()) {
        result += ""
        return@forEach
      }
      val words = para.split(' ')
      var cur = StringBuilder()
      for (w in words) {
        val candidate = if (cur.isEmpty()) w else "$cur $w"
        if (paint.measureText(candidate) <= maxW) {
          cur = StringBuilder(candidate)
        } else {
          if (cur.isNotEmpty()) result += cur.toString()
          cur = StringBuilder(w)
        }
      }
      if (cur.isNotEmpty()) result += cur.toString()
    }
    return result
  }

  fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "${(bytes + 512L) / 1024L} KB"
    else -> "$bytes B"
  }
}
