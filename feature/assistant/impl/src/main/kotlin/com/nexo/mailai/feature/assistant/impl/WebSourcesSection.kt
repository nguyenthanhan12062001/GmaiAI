package com.nexo.mailai.feature.assistant.impl

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.model.WebSourceReceipt
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Clickable web citation chips attached to assistant messages, opening verified http(s) URLs
 * in the user's browser safely.
 */
@Composable
fun WebSourcesRow(
  sources: List<WebSourceReceipt>,
  onOpenError: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (sources.isEmpty()) return
  val context = LocalContext.current
  Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = modifier.fillMaxWidth()) {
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
        val domainLabel = source.domain.ifBlank {
          source.url.toHttpUrlOrNull()?.host ?: "web"
        }.removePrefix("www.")
        val shortTitle = source.title.trim().take(28).ifBlank { domainLabel }
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.secondaryContainer,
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
          modifier = Modifier.testTag("web_source_pill_$idx"),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
          ) {
            Icon(
              imageVector = Icons.Outlined.Language,
              contentDescription = "Mở nguồn $domainLabel",
              tint = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Column {
              Text(
                text = shortTitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              val sub = buildString {
                append(domainLabel)
                source.via?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
              }
              Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }
    }
  }
}
