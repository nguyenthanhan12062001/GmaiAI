package com.nexo.mailai.feature.assistant.impl

import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Reply
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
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
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.AiArtifact
import com.nexo.mailai.core.model.CalendarProposalMeta
import com.nexo.mailai.core.model.ChartArtifactData
import com.nexo.mailai.core.model.TriageDeckMeta
import kotlin.math.max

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
                    cornerRadius = CornerRadius(10f, 10f),
                  )
                  drawRoundRect(
                    color = barColor,
                    size = Size(size.width * ratio, size.height),
                    cornerRadius = CornerRadius(10f, 10f),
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
