package com.nexo.mailai.feature.assistant.impl

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.model.AiArtifact
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream

internal val artifactJsonCodec = Json { ignoreUnknownKeys = true; isLenient = true }

private fun resolveWorkspaceArtifactFile(context: Context, artifact: AiArtifact): File? {
  val direct = artifact.filePath?.let { File(it) }
  if (direct != null && direct.exists() && direct.isFile) return direct
  val targetName = artifact.fileName?.takeIf { it.isNotBlank() } ?: return null
  val workspaceRoot = File(context.filesDir, "workspace")
  if (!workspaceRoot.exists()) return null
  return workspaceRoot.walkTopDown().firstOrNull { it.isFile && it.name == targetName }
}

private fun saveArtifactToDownloads(context: Context, file: File, mimeType: String): Result<String> = runCatching {
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
    val values = ContentValues().apply {
      put(MediaStore.Downloads.DISPLAY_NAME, file.name)
      put(MediaStore.Downloads.MIME_TYPE, mimeType)
      put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/MailAI")
      put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
      ?: error("Không tạo được tệp trong Tải xuống.")
    resolver.openOutputStream(uri)?.use { out -> FileInputStream(file).use { it.copyTo(out) } }
      ?: error("Không ghi được tệp.")
    values.clear()
    values.put(MediaStore.Downloads.IS_PENDING, 0)
    resolver.update(uri, values, null, null)
    "Đã lưu ${file.name} vào Tải xuống/MailAI"
  } else {
    val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "MailAI").apply { mkdirs() }
    val dest = File(dir, file.name)
    file.copyTo(dest, overwrite = true)
    "Đã lưu vào ${dest.absolutePath}"
  }
}

@Composable
fun FileArtifactCard(
  artifact: AiArtifact,
  onAttachToCompose: ((fileUri: String, fileName: String) -> Unit)? = null,
  onNotify: (String) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val file = remember(artifact.filePath, artifact.fileName) { resolveWorkspaceArtifactFile(context, artifact) }
  val mime = artifact.mimeType ?: "application/octet-stream"
  val extLabel = (artifact.fileName ?: artifact.title).substringAfterLast('.', "FILE").uppercase().take(5)
  var previewHtmlText by remember(artifact.id) { mutableStateOf<String?>(null) }
  var previewPlainText by remember(artifact.id) { mutableStateOf<String?>(null) }

  val safSaveLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument(mime),
  ) { targetUri: Uri? ->
    val source = file ?: return@rememberLauncherForActivityResult
    if (targetUri != null && source.exists()) {
      runCatching {
        context.contentResolver.openOutputStream(targetUri)?.use { out ->
          FileInputStream(source).use { it.copyTo(out) }
        }
      }.onSuccess { onNotify("Đã lưu tệp ${source.name}") }
        .onFailure { onNotify("Lưu tệp thất bại: ${it.localizedMessage}") }
    }
  }

  Surface(
    shape = MailAiChatShapes.RichCard,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
    modifier = modifier.fillMaxWidth().testTag("file_artifact_${artifact.id}"),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          modifier = Modifier.size(40.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Text(extLabel, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.onPrimaryContainer)
          }
        }
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = artifact.fileName ?: artifact.title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          val sizeLabel = when {
            artifact.sizeBytes >= 1024L * 1024L -> "%.1f MB".format(artifact.sizeBytes / (1024.0 * 1024.0))
            artifact.sizeBytes >= 1024L -> "${(artifact.sizeBytes + 512L) / 1024L} KB"
            artifact.sizeBytes > 0L -> "${artifact.sizeBytes} B"
            else -> ""
          }
          Text(
            text = listOfNotNull(sizeLabel.takeIf { it.isNotEmpty() }, if (file == null) "Tệp không còn trên máy" else null).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = if (file == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Icon(Icons.Outlined.InsertDriveFile, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
      }

      if (artifact.content.isNotBlank()) {
        Text(
          text = artifact.content,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      ) {
        OutlinedButton(
          onClick = {
            if (file == null) {
              onNotify("Tệp không còn trên thiết bị.")
              return@OutlinedButton
            }
            val lowerExt = file.extension.lowercase()
            if (lowerExt == "html" || lowerExt == "htm") {
              previewHtmlText = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("<p>Không đọc được HTML.</p>")
            } else {
              val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
              val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
              }
              runCatching { context.startActivity(viewIntent) }.onFailure {
                if (lowerExt in setOf("txt", "md", "csv", "json")) {
                  previewPlainText = runCatching { file.readText(Charsets.UTF_8).take(12_000) }.getOrNull()
                } else {
                  onNotify("Không tìm thấy ứng dụng mở tệp .${file.extension}")
                }
              }
            }
          },
          enabled = file != null,
          modifier = Modifier.heightIn(min = 48.dp).testTag("file_open_${artifact.id}"),
        ) {
          Icon(Icons.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Mở")
        }

        OutlinedButton(
          onClick = {
            if (file == null) {
              onNotify("Tệp không còn trên thiết bị.")
              return@OutlinedButton
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
              saveArtifactToDownloads(context, file, mime)
                .onSuccess(onNotify)
                .onFailure { onNotify("Lưu thất bại: ${it.localizedMessage}") }
            } else {
              safSaveLauncher.launch(file.name)
            }
          },
          enabled = file != null,
          modifier = Modifier.heightIn(min = 48.dp).testTag("file_download_${artifact.id}"),
        ) {
          Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Lưu vào Tải xuống")
        }

        OutlinedButton(
          onClick = {
            if (file == null) {
              onNotify("Tệp không còn trên thiết bị.")
              return@OutlinedButton
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
              type = mime
              putExtra(Intent.EXTRA_STREAM, uri)
              addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching {
              context.startActivity(Intent.createChooser(shareIntent, "Chia sẻ ${file.name}"))
            }.onFailure { onNotify("Không chia sẻ được tệp.") }
          },
          enabled = file != null,
          modifier = Modifier.heightIn(min = 48.dp).testTag("file_share_${artifact.id}"),
        ) {
          Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Chia sẻ")
        }

        if (onAttachToCompose != null) {
          Button(
            onClick = {
              if (file == null) {
                onNotify("Tệp không còn trên thiết bị.")
                return@Button
              }
              val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
              onAttachToCompose(uri.toString(), file.name)
            },
            enabled = file != null,
            modifier = Modifier.heightIn(min = 48.dp).testTag("file_attach_${artifact.id}"),
          ) {
            Icon(Icons.Outlined.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Đính vào thư")
          }
        }
      }
    }
  }

  previewHtmlText?.let { html ->
    AlertDialog(
      onDismissRequest = { previewHtmlText = null },
      title = { Text(artifact.fileName ?: artifact.title) },
      text = {
        Box(modifier = Modifier.fillMaxWidth().height(340.dp)) {
          AndroidView(
            factory = { ctx ->
              WebView(ctx).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
              }
            },
            modifier = Modifier.fillMaxWidth().height(340.dp),
          )
        }
      },
      confirmButton = {
        TextButton(onClick = { previewHtmlText = null }) { Text("Đóng") }
      },
    )
  }

  previewPlainText?.let { raw ->
    AlertDialog(
      onDismissRequest = { previewPlainText = null },
      title = { Text(artifact.fileName ?: artifact.title) },
      text = {
        Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
          Text(raw, style = MaterialTheme.typography.bodySmall)
        }
      },
      confirmButton = {
        TextButton(onClick = { previewPlainText = null }) { Text("Đóng") }
      },
    )
  }
}
