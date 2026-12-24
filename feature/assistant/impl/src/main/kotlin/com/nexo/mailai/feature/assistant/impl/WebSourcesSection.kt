package com.nexo.mailai.feature.assistant.impl

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.model.WebSourceReceipt
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Compact horizontal carousel of web source cards synchronized with inline [1], [2] citations.
 */
@Composable
fun WebSourcesRow(
  sources: List<WebSourceReceipt>,
  onOpenError: (String) -> Unit,
  highlightedIndex: Int? = null,
  modifier: Modifier = Modifier,
) {
  if (sources.isEmpty()) return
  val context = LocalContext.current
  Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = modifier.fillMaxWidth()) {
    Text(
      text = "Nguồn web (${sources.size})",
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
    ) {
      sources.forEachIndexed { idx, source ->
        val citNum = idx + 1
        val isHighlighted = highlightedIndex == citNum
        val domainLabel = source.domain.ifBlank {
          source.url.toHttpUrlOrNull()?.host ?: "web"
        }.removePrefix("www.")
        val shortTitle = source.title.trim().ifBlank { domainLabel }
        Surface(
          shape = MailAiChatShapes.RichCard,
          color = if (isHighlighted) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
          else MaterialTheme.colorScheme.surfaceContainerLow,
          border = BorderStroke(
            width = if (isHighlighted) 1.dp else MailAiChatShapes.HairlineWidth,
            color = if (isHighlighted) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha),
          ),
          onClick = {
            val parsed = source.url.toHttpUrlOrNull()
            if (parsed == null || parsed.scheme !in setOf("http", "https")) {
              onOpenError("Liên kết nguồn không hợp lệ.")
            } else {
              runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(parsed.toString()))
                  .addCategory(Intent.CATEGORY_BROWSABLE)
                context.startActivity(intent)
              }.onFailure {
                onOpenError("Không tìm thấy trình duyệt để mở $domainLabel.")
              }
            }
          },
          modifier = Modifier
            .widthIn(min = 175.dp, max = 215.dp)
            .testTag("web_source_pill_$idx"),
        ) {
          Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(10.dp),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                  .size(18.dp)
                  .clip(RoundedCornerShape(6.dp))
                  .background(MaterialTheme.colorScheme.primaryContainer),
              ) {
                Text(
                  text = "$citNum",
                  style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
              }
              Spacer(Modifier.width(6.dp))
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                  .size(16.dp)
                  .clip(CircleShape)
                  .background(MaterialTheme.colorScheme.surfaceContainerHighest),
              ) {
                Icon(
                  imageVector = Icons.Outlined.Language,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(11.dp),
                )
              }
              Spacer(Modifier.width(4.dp))
              Text(
                text = domainLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
              )
            }
            Text(
              text = shortTitle,
              style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}
