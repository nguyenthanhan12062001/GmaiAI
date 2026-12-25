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
      "docx" -> WorkspaceFilePolicy.buildDocxBytes(
        title = name.substringBeforeLast('.').ifBlank { "Tài liệu MailAI" },
        body = textContent.orEmpty(),
        sheets = sheets,
      )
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
      val parsed = lines.map { line -> line.trim('|').split('|').map { it.trim() } }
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
