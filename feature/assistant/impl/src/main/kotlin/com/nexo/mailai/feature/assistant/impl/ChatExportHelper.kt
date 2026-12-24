package com.nexo.mailai.feature.assistant.impl

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.nexo.mailai.core.model.ChatConversation
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import java.io.File

/**
 * Export & Share AI responses or full conversations as Plain Text, Markdown (.md), or PDF (.pdf)
 * with privacy toggles to hide tool steps and redact email addresses (6.5).
 */
object ChatExportHelper {
  private val EMAIL_REGEX = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")

  fun formatMarkdown(
    title: String,
    messages: List<ChatMessage>,
    includeSteps: Boolean,
    redactEmails: Boolean,
  ): String {
    val raw = buildString {
      appendLine("# $title")
      appendLine()
      messages.filter { !it.isSystemNotice }.forEach { msg ->
        val speaker = if (msg.role == MessageRole.USER) "Bạn" else "MailAI"
        appendLine("## $speaker")
        if (includeSteps && msg.steps.isNotEmpty()) {
          appendLine("> Bước đã chạy:")
          msg.steps.forEach { s -> appendLine("> - ${s.title}") }
          appendLine()
        }
        appendLine(msg.content)
        appendLine()
      }
    }.trim()
    return if (redactEmails) raw.replace(EMAIL_REGEX, "[email-đã-ẩn]") else raw
  }

  fun sharePlainText(context: Context, title: String, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
      type = "text/plain"
      putExtra(Intent.EXTRA_SUBJECT, title)
      putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, "Chia sẻ nội dung"))
  }

  fun shareMarkdownFile(context: Context, title: String, markdown: String) {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val safeName = title.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32).ifBlank { "mailai_chat" }
    val file = File(dir, "$safeName.md")
    file.writeText(markdown, Charsets.UTF_8)
    shareCachedFile(context, file, "text/markdown", title)
  }

  fun sharePdfFile(context: Context, title: String, text: String) {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val safeName = title.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32).ifBlank { "mailai_chat" }
    val file = File(dir, "$safeName.pdf")

    val doc = PdfDocument()
    val pageWidth = 595
    val pageHeight = 842
    val margin = 40f
    val lineHeight = 16f
    val paint = Paint().apply { textSize = 11f; isAntiAlias = true }
    val titlePaint = Paint().apply { textSize = 15f; isAntiAlias = true; isFakeBoldText = true }

    val wrappedLines = wrapLines(text, maxChars = 78)
    var pageNum = 1
    var idx = 0
    while (idx < wrappedLines.size || pageNum == 1) {
      val page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
      var y = margin + 12f
      if (pageNum == 1) {
        page.canvas.drawText(title.take(60), margin, y, titlePaint)
        y += 28f
      }
      while (idx < wrappedLines.size && y + lineHeight < pageHeight - margin) {
        page.canvas.drawText(wrappedLines[idx], margin, y, paint)
        y += lineHeight
        idx++
      }
      doc.finishPage(page)
      pageNum++
      if (idx >= wrappedLines.size || pageNum > 20) break
    }
    file.outputStream().use { doc.writeTo(it) }
    doc.close()
    shareCachedFile(context, file, "application/pdf", title)
  }

  private fun shareCachedFile(context: Context, file: File, mime: String, title: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
      type = mime
      putExtra(Intent.EXTRA_SUBJECT, title)
      putExtra(Intent.EXTRA_STREAM, uri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Xuất & chia sẻ"))
  }

  private fun wrapLines(text: String, maxChars: Int): List<String> {
    val out = mutableListOf<String>()
    text.replace("\r\n", "\n").split("\n").forEach { para ->
      if (para.length <= maxChars) {
        out += para
      } else {
        var rest = para
        while (rest.length > maxChars) {
          val cut = rest.lastIndexOf(' ', maxChars).takeIf { it > 10 } ?: maxChars
          out += rest.substring(0, cut)
          rest = rest.substring(cut).trimStart()
        }
        if (rest.isNotEmpty()) out += rest
      }
    }
    return out
  }

  fun exportConversationTitle(conv: ChatConversation?): String =
    conv?.title?.ifBlank { "Hội thoại MailAI" } ?: "Hội thoại MailAI"
}
