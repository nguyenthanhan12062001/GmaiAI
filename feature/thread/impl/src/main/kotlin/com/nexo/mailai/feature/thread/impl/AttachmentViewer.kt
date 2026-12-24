package com.nexo.mailai.feature.thread.impl

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.nexo.mailai.core.common.formatByteSize
import com.nexo.mailai.core.common.safeId
import com.nexo.mailai.core.model.MailAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object AttachmentFileHelper {
  fun writeToCache(context: Context, attachment: MailAttachment, bytes: ByteArray): File {
    val dir = File(context.cacheDir, "attachments").apply { mkdirs() }
    val safeName = attachment.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "attachment.bin" }
    val file = File(dir, "${safeId(attachment.id)}_$safeName")
    file.writeBytes(bytes)
    return file
  }

  fun saveToDownloads(context: Context, file: File, displayName: String, mimeType: String): Result<String> = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, displayName)
        put(MediaStore.Downloads.MIME_TYPE, mimeType.ifBlank { "application/octet-stream" })
        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MailAI")
      }
      val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?: error("Không thể tạo tệp trong thư mục Tải xuống.")
      context.contentResolver.openOutputStream(uri)?.use { out ->
        file.inputStream().use { it.copyTo(out) }
      } ?: error("Không thể ghi dữ liệu tệp.")
      "Đã lưu vào Downloads/MailAI/$displayName"
    } else {
      val destDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
      destDir.mkdirs()
      val dest = File(destDir, displayName)
      file.copyTo(dest, overwrite = true)
      "Đã lưu vào Downloads/$displayName"
    }
  }

  fun shareFile(context: Context, file: File, mimeType: String) {
    val authority = "${context.packageName}.fileprovider"
    val uri: Uri = FileProvider.getUriForFile(context, authority, file)
    val intent = Intent(Intent.ACTION_SEND).apply {
      type = mimeType.ifBlank { "application/octet-stream" }
      putExtra(Intent.EXTRA_STREAM, uri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Chia sẻ tệp đính kèm"))
  }

  fun isImage(att: MailAttachment): Boolean =
    att.mimeType.startsWith("image/", true) ||
      att.fileName.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

  fun isPdf(att: MailAttachment): Boolean =
    att.mimeType.equals("application/pdf", true) || att.fileName.endsWith(".pdf", true)

  fun isTextLike(att: MailAttachment): Boolean =
    att.mimeType.startsWith("text/", true) ||
      att.mimeType.contains("json", true) ||
      att.mimeType.contains("csv", true) ||
      att.mimeType.contains("xml", true) ||
      att.fileName.substringAfterLast('.', "").lowercase() in setOf("txt", "md", "csv", "json", "xml", "log", "html", "htm")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachmentPreviewDialog(
  attachment: MailAttachment,
  file: File,
  onSave: () -> Unit,
  onShare: () -> Unit,
  onDismiss: () -> Unit,
) {
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      color = MaterialTheme.colorScheme.background,
      modifier = Modifier.fillMaxSize(),
    ) {
      Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
          colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
          navigationIcon = {
            IconButton(onClick = onDismiss, modifier = Modifier.testTag("attachment_preview_close")) {
              Icon(Icons.Filled.Close, contentDescription = "Đóng xem trước")
            }
          },
          title = {
            Column {
              Text(attachment.fileName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(formatByteSize(file.length()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          },
          actions = {
            IconButton(onClick = onSave, modifier = Modifier.testTag("attachment_save_button")) {
              Icon(Icons.Filled.Download, contentDescription = "Lưu vào Downloads")
            }
            IconButton(onClick = onShare, modifier = Modifier.testTag("attachment_share_button")) {
              Icon(Icons.Filled.Share, contentDescription = "Chia sẻ")
            }
          },
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
          when {
            AttachmentFileHelper.isImage(attachment) -> ImagePreviewBody(file)
            AttachmentFileHelper.isPdf(attachment) -> PdfPreviewBody(file)
            AttachmentFileHelper.isTextLike(attachment) -> TextPreviewBody(file)
            else -> Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
              modifier = Modifier.fillMaxSize().padding(24.dp),
            ) {
              Text("Chưa hỗ trợ xem trước trực tiếp định dạng ${attachment.mimeType}.", style = MaterialTheme.typography.bodyMedium)
              Spacer(Modifier.height(8.dp))
              Text("Dùng nút Lưu hoặc Chia sẻ ở góc trên để mở bằng ứng dụng khác.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ImagePreviewBody(file: File) {
  var bitmap by remember(file.absolutePath) { mutableStateOf<Bitmap?>(null) }
  LaunchedEffect(file.absolutePath) {
    bitmap = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull() }
  }
  Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize().background(Color.Black).padding(12.dp)) {
    val bmp = bitmap
    if (bmp != null) {
      Image(bitmap = bmp.asImageBitmap(), contentDescription = file.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
    } else {
      CircularProgressIndicator()
    }
  }
}

@Composable
private fun PdfPreviewBody(file: File) {
  var pageIndex by remember(file.absolutePath) { mutableIntStateOf(0) }
  var pageCount by remember(file.absolutePath) { mutableIntStateOf(0) }
  var pageBitmap by remember(file.absolutePath) { mutableStateOf<Bitmap?>(null) }
  var error by remember(file.absolutePath) { mutableStateOf<String?>(null) }
  var renderer by remember { mutableStateOf<PdfRenderer?>(null) }
  var pfd by remember { mutableStateOf<ParcelFileDescriptor?>(null) }

  DisposableEffect(file.absolutePath) {
    runCatching {
      val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
      val r = PdfRenderer(descriptor)
      pfd = descriptor
      renderer = r
      pageCount = r.pageCount
    }.onFailure {
      error = "Không thể mở tệp PDF: ${it.localizedMessage}"
    }
    onDispose {
      runCatching { renderer?.close() }
      runCatching { pfd?.close() }
    }
  }

  LaunchedEffect(renderer, pageIndex) {
    val r = renderer ?: return@LaunchedEffect
    if (r.pageCount <= 0) return@LaunchedEffect
    pageBitmap = withContext(Dispatchers.IO) {
      runCatching {
        r.openPage(pageIndex.coerceIn(0, r.pageCount - 1)).use { page ->
          val w = (page.width * 2).coerceAtMost(1440)
          val h = (page.height * (w.toFloat() / page.width.coerceAtLeast(1))).toInt().coerceAtLeast(1)
          val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
          bmp.eraseColor(android.graphics.Color.WHITE)
          page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
          bmp
        }
      }.getOrNull()
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.weight(1f).fillMaxWidth().padding(12.dp)) {
      when {
        error != null -> Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
        pageBitmap != null -> Image(
          bitmap = pageBitmap!!.asImageBitmap(),
          contentDescription = "Trang ${pageIndex + 1}",
          contentScale = ContentScale.Fit,
          modifier = Modifier.fillMaxSize(),
        )
        else -> CircularProgressIndicator()
      }
    }
    if (pageCount > 1) {
      Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
          modifier = Modifier.fillMaxWidth().padding(8.dp),
        ) {
          IconButton(onClick = { if (pageIndex > 0) pageIndex-- }, enabled = pageIndex > 0) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Trang trước")
          }
          Spacer(Modifier.width(12.dp))
          Text("Trang ${pageIndex + 1} / $pageCount", style = MaterialTheme.typography.labelLarge)
          Spacer(Modifier.width(12.dp))
          IconButton(onClick = { if (pageIndex < pageCount - 1) pageIndex++ }, enabled = pageIndex < pageCount - 1) {
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Trang sau")
          }
        }
      }
    }
  }
}

@Composable
private fun TextPreviewBody(file: File) {
  var content by remember(file.absolutePath) { mutableStateOf<String?>(null) }
  LaunchedEffect(file.absolutePath) {
    content = withContext(Dispatchers.IO) {
      runCatching { file.readText(Charsets.UTF_8).take(120_000) }.getOrDefault("Không thể đọc nội dung văn bản.")
    }
  }
  SelectionContainer {
    Text(
      text = content.orEmpty(),
      style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(16.dp),
    )
  }
}
