package com.nexo.mailai.feature.assistant.impl

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.CalendarContract
import android.provider.MediaStore
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Reply
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.CalendarProposalMeta
import com.nexo.mailai.core.model.ChartArtifactData
import com.nexo.mailai.core.model.TriageDeckMeta
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import kotlin.math.max

private val artifactJsonCodec = Json { ignoreUnknownKeys = true; isLenient = true }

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

@Composable
fun ChartArtifactCard(
  artifact: AiArtifact,
  modifier: Modifier = Modifier,
) {
  val chart = remember(artifact.chartJson) {
    artifact.chartJson?.let { raw -> runCatching { artifactJsonCodec.decodeFromString<ChartArtifactData>(raw) }.getOrNull() }
  }
  if (chart == null || chart.points.isEmpty()) return

  val palette = listOf(
    MaterialTheme.colorScheme.primary,
    MailAiPalette.MintBadge,
    MaterialTheme.colorScheme.tertiary,
    MaterialTheme.colorScheme.secondary,
    Color(0xFFFFB74D),
    Color(0xFF4DD0E1),
  )
  val maxVal = max(1e-9, chart.points.maxOf { kotlin.math.abs(it.value) })
  val totalVal = max(1e-9, chart.points.sumOf { kotlin.math.abs(it.value) })
  val axisColor = MaterialTheme.colorScheme.outlineVariant
  val surfaceColor = MaterialTheme.colorScheme.surfaceContainerLow

  Surface(
    shape = MailAiChatShapes.RichCard,
    color = surfaceColor,
    border = BorderStroke(MailAiChatShapes.HairlineWidth, axisColor.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
    modifier = modifier
      .fillMaxWidth()
      .semantics { contentDescription = "Biểu đồ ${chart.title}" }
      .testTag("chart_artifact_${artifact.id}"),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Outlined.BarChart, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(chart.title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
          if (chart.subtitle.isNotBlank()) {
            Text(chart.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }

      when (chart.chartType) {
        "pie" -> {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Canvas(modifier = Modifier.size(120.dp)) {
              var startAngle = -90f
              chart.points.forEachIndexed { idx, p ->
                val sweep = ((kotlin.math.abs(p.value) / totalVal) * 360.0).toFloat()
                drawArc(
                  color = palette[idx % palette.size],
                  startAngle = startAngle,
                  sweepAngle = sweep.coerceAtLeast(1f),
                  useCenter = false,
                  style = Stroke(width = 26f, cap = StrokeCap.Butt),
                )
                startAngle += sweep
              }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
              chart.points.forEachIndexed { idx, p ->
                val pct = ((kotlin.math.abs(p.value) / totalVal) * 100.0).toInt()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  Box(Modifier.size(8.dp).clip(CircleShape).background(palette[idx % palette.size]))
                  Text("${p.label} ($pct%)", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                  Text(p.valueFormatted.ifBlank { p.value.toString() }, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold))
                }
              }
            }
          }
        }
        "line" -> {
          val lineColor = palette.first()
          Canvas(modifier = Modifier.fillMaxWidth().height(140.dp)) {
            val leftPad = 8f
            val rightPad = 8f
            val topPad = 14f
            val bottomPad = 14f
            val w = (size.width - leftPad - rightPad).coerceAtLeast(1f)
            val h = (size.height - topPad - bottomPad).coerceAtLeast(1f)
            drawLine(axisColor, Offset(leftPad, topPad + h), Offset(leftPad + w, topPad + h), strokeWidth = 2f)

            val coords = chart.points.mapIndexed { idx, p ->
              val x = if (chart.points.size == 1) leftPad + w / 2f else leftPad + (idx.toFloat() / (chart.points.size - 1)) * w
              val y = topPad + h - ((p.value / maxVal).toFloat().coerceIn(0f, 1f) * h)
              Offset(x, y)
            }
            if (coords.size > 1) {
              val path = Path().apply {
                moveTo(coords.first().x, coords.first().y)
                coords.drop(1).forEach { lineTo(it.x, it.y) }
              }
              val fillPath = Path().apply {
                addPath(path)
                lineTo(coords.last().x, topPad + h)
                lineTo(coords.first().x, topPad + h)
                close()
              }
              drawPath(
                fillPath,
                brush = Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.02f))),
              )
              drawPath(path, color = lineColor, style = Stroke(width = 4f, cap = StrokeCap.Round))
            }
            coords.forEach { c ->
              drawCircle(lineColor, radius = 6f, center = c)
            }
          }
          chart.points.forEach { p ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text(p.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              Text(p.valueFormatted.ifBlank { p.value.toString() }, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold))
            }
          }
        }
        else -> {
          // Horizontal high-legibility Compose bars
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            chart.points.forEachIndexed { idx, p ->
              val ratio = (kotlin.math.abs(p.value) / maxVal).toFloat().coerceIn(0.03f, 1f)
              val barColor = palette[idx % palette.size]
              Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                  Text(p.label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                  Spacer(Modifier.width(8.dp))
                  Text(p.valueFormatted.ifBlank { p.value.toString() }, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold))
                }
                Canvas(modifier = Modifier.fillMaxWidth().height(10.dp)) {
                  drawRoundRect(
                    color = axisColor.copy(alpha = 0.25f),
                    size = size,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f),
                  )
                  drawRoundRect(
                    color = barColor,
                    size = Size(size.width * ratio, size.height),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f),
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun CalendarArtifactCard(
  artifact: AiArtifact,
  onNotify: (String) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val meta = remember(artifact.metaJson) {
    artifact.metaJson?.let { raw -> runCatching { artifactJsonCodec.decodeFromString<CalendarProposalMeta>(raw) }.getOrNull() }
  }
  Surface(
    shape = MailAiChatShapes.RichCard,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
    modifier = modifier.fillMaxWidth().testTag("calendar_artifact_${artifact.id}"),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Outlined.CalendarToday, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Text(meta?.title ?: artifact.title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
      }
      Text(artifact.content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Button(
        onClick = {
          val start = meta?.startAtMs?.takeIf { it > 0L } ?: System.currentTimeMillis()
          val end = meta?.endAtMs?.takeIf { it > start } ?: (start + 3_600_000L)
          val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, meta?.title ?: artifact.title)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, meta?.allDay ?: false)
            if (!meta?.location.isNullOrBlank()) putExtra(CalendarContract.Events.EVENT_LOCATION, meta?.location)
            if (!meta?.description.isNullOrBlank()) putExtra(CalendarContract.Events.DESCRIPTION, meta?.description)
            if (!meta?.attendees.isNullOrEmpty()) putExtra(Intent.EXTRA_EMAIL, meta?.attendees?.joinToString(","))
          }
          runCatching { context.startActivity(intent) }
            .onFailure { onNotify("Không tìm thấy ứng dụng Lịch trên thiết bị.") }
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag("cal_add_${artifact.id}"),
      ) {
        Icon(Icons.Outlined.CalendarToday, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("Thêm vào Lịch")
      }
    }
  }
}

@Composable
fun TriageDeckArtifactCard(
  artifact: AiArtifact,
  onOpenThread: (threadId: String) -> Unit,
  onOpenCompose: (to: String, subject: String, body: String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val deck = remember(artifact.metaJson) {
    artifact.metaJson?.let { raw -> runCatching { artifactJsonCodec.decodeFromString<TriageDeckMeta>(raw) }.getOrNull() }
  }
  if (deck == null || deck.items.isEmpty()) return

  Surface(
    shape = MailAiChatShapes.RichCard,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
    modifier = modifier.fillMaxWidth().testTag("triage_artifact_${artifact.id}"),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(artifact.title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
      deck.items.forEachIndexed { idx, item ->
        if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (item.priority == "high") {
              Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.errorContainer) {
                Text("Ưu tiên", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
              }
            }
            Text(item.senderName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
          }
          Text(item.subject, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
          if (item.summary.isNotBlank()) {
            Text(item.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
              onClick = { onOpenThread(item.threadId) },
              modifier = Modifier.heightIn(min = 48.dp).testTag("triage_open_${item.threadId}"),
            ) { Text("Mở thư") }
            if (item.senderEmail.isNotBlank()) {
              Button(
                onClick = {
                  val replySubj = if (item.subject.startsWith("Re:", ignoreCase = true)) item.subject else "Re: ${item.subject}"
                  onOpenCompose(item.senderEmail, replySubj, item.suggestedReply)
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("triage_reply_${item.threadId}"),
              ) {
                Icon(Icons.Outlined.Reply, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Trả lời")
              }
            }
          }
        }
      }
    }
  }
}
