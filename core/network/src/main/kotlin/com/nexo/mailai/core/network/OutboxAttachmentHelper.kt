package com.nexo.mailai.core.network

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/** Scheduler abstraction implemented in :app via WorkManager so outbox sends run even when sync is off. */
interface OutboxWorkScheduler {
  fun schedule(outboxId: String, scheduledAtMs: Long)
  fun cancel(outboxId: String)
}

/** Scheduler abstraction for Section 3.5 wait-for-reply checks at due time. */
interface WaitReplyScheduler {
  fun schedule(recordId: String, checkAtMs: Long)
  fun cancel(recordId: String)
}

/**
 * Shared helper for reading content:// or file:// attachment URIs into MIME attachments and
 * copying transient picker URIs into app-private storage when queuing Outbox emails.
 */
object OutboxAttachmentHelper {
  private const val OUTBOX_DIR = "outbox_attachments"
  private const val MAX_SINGLE_BYTES = 18 * 1024 * 1024
  private const val MAX_TOTAL_BYTES = 24 * 1024 * 1024

  fun persistForOutbox(context: Context, outboxId: String, uriStrings: List<String>): List<String> {
    if (uriStrings.isEmpty()) return emptyList()
    val safeId = outboxId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80)
    val dir = File(context.filesDir, "$OUTBOX_DIR/$safeId").apply { mkdirs() }
    val persisted = mutableListOf<String>()
    var totalCopied = 0L

    for ((idx, raw) in uriStrings.withIndex()) {
      val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: continue
      val remaining = (MAX_TOTAL_BYTES - totalCopied).coerceAtLeast(0L)
      if (remaining <= 0L) break
      val cap = minOf(MAX_SINGLE_BYTES.toLong(), remaining).toInt()

      // Keep already-persisted files in this outbox directory as-is.
      if (uri.scheme == "file" && uri.path?.startsWith(dir.absolutePath) == true && File(uri.path!!).exists()) {
        totalCopied += File(uri.path!!).length()
        persisted += raw
        continue
      }

      val name = sanitizeFileName(resolveDisplayName(context, uri, "file_$idx"))
      val target = File(dir, "${idx}_$name")
      val copied = runCatching {
        openInputStream(context, uri)?.use { input ->
          FileOutputStream(target).use { output ->
            val buf = ByteArray(8192)
            var sum = 0
            while (sum < cap) {
              val n = input.read(buf, 0, minOf(buf.size, cap - sum))
              if (n <= 0) break
              output.write(buf, 0, n)
              sum += n
            }
            sum
          }
        } ?: 0
      }.getOrDefault(0)

      if (copied > 0 && target.exists()) {
        totalCopied += copied
        persisted += Uri.fromFile(target).toString()
      } else {
        target.delete()
      }
    }
    return persisted
  }

  fun readAttachments(context: Context, uriStrings: List<String>): List<MimeAttachment> {
    if (uriStrings.isEmpty()) return emptyList()
    val result = mutableListOf<MimeAttachment>()
    var totalBytes = 0

    for ((idx, raw) in uriStrings.withIndex()) {
      val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: continue
      val remaining = (MAX_TOTAL_BYTES - totalBytes).coerceAtLeast(0)
      if (remaining <= 0) break
      val cap = minOf(MAX_SINGLE_BYTES, remaining)

      val bytes = runCatching {
        openInputStream(context, uri)?.use { input ->
          val out = ByteArrayOutputStream()
          val buf = ByteArray(8192)
          var sum = 0
          while (sum < cap) {
            val n = input.read(buf, 0, minOf(buf.size, cap - sum))
            if (n <= 0) break
            out.write(buf, 0, n)
            sum += n
          }
          out.toByteArray()
        }
      }.getOrNull() ?: continue
      if (bytes.isEmpty()) continue

      val rawName = resolveDisplayName(context, uri, "attachment_$idx")
      // Strip synthetic index prefix added by persistForOutbox when presenting to recipient.
      val displayName = rawName.replaceFirst(Regex("^\\d+_"), "").ifBlank { rawName }
      val mimeType = resolveMimeType(context, uri, displayName)
      result += MimeAttachment(fileName = displayName, mimeType = mimeType, bytes = bytes)
      totalBytes += bytes.size
    }
    return result
  }

  fun deleteOutboxAttachments(context: Context, outboxId: String) {
    val safeId = outboxId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80)
    runCatching {
      val dir = File(context.filesDir, "$OUTBOX_DIR/$safeId")
      if (dir.exists()) dir.deleteRecursively()
    }
  }

  fun resolveDisplayName(context: Context, uri: Uri, fallback: String): String {
    if (uri.scheme == "content") {
      val queried = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
          if (c.moveToFirst()) c.getString(0) else null
        }
      }.getOrNull()
      if (!queried.isNullOrBlank()) return queried
    }
    return uri.path?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
      ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
      ?: fallback
  }

  fun resolveMimeType(context: Context, uri: Uri, fileName: String): String {
    if (uri.scheme == "content") {
      val fromResolver = runCatching { context.contentResolver.getType(uri) }.getOrNull()
      if (!fromResolver.isNullOrBlank()) return fromResolver
    }
    val ext = fileName.substringAfterLast('.', "").lowercase()
    if (ext.isNotBlank()) {
      MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
    }
    return "application/octet-stream"
  }

  private fun openInputStream(context: Context, uri: Uri) =
    if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
      val file = File(uri.path!!)
      if (file.exists() && file.isFile) FileInputStream(file) else null
    } else {
      context.contentResolver.openInputStream(uri)
    }

  private fun sanitizeFileName(name: String): String =
    name.replace(Regex("""[^a-zA-Z0-9._\-\s\p{L}]"""), "_").trim().take(80).ifBlank { "file.bin" }
}
