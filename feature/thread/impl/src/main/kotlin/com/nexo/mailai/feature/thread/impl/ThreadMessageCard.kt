package com.nexo.mailai.feature.thread.impl

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.nexo.mailai.core.common.formatByteSize
import com.nexo.mailai.core.common.formatMailTimestamp
import com.nexo.mailai.core.designsystem.SenderAvatar
import com.nexo.mailai.core.model.MailAttachment
import com.nexo.mailai.core.model.MailMessage
import kotlin.math.abs

@Composable
internal fun MessageCard(
  message: MailMessage,
  translatedOverrideText: String? = null,
  downloadingAttachmentId: String? = null,
  onOpenAttachment: (MailAttachment) -> Unit = {},
) {
  var showHtml by remember(message.messageId) { mutableStateOf(!message.htmlBody.isNullOrBlank()) }
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(18.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        SenderAvatar(name = message.fromName, colorIndex = abs(message.fromEmail.hashCode()), size = 38.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = message.fromName,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "đến ${message.toList.joinToString(", ").ifBlank { "tôi" }}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Text(
          text = formatMailTimestamp(message.dateMs),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (!message.htmlBody.isNullOrBlank() && translatedOverrideText == null) {
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = { showHtml = !showHtml }) {
          Text(if (showHtml) "Xem văn bản thuần" else "Xem định dạng HTML")
        }
      }
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 8.dp))
      if (translatedOverrideText != null) {
        Text(
          text = translatedOverrideText,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
      } else if (showHtml && !message.htmlBody.isNullOrBlank()) {
        SandboxedEmailWebView(html = message.htmlBody.orEmpty())
      } else {
        Text(
          text = message.plainText,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
      if (message.attachments.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          message.attachments.forEach { att ->
            val isLoadingAtt = downloadingAttachmentId == att.id
            Surface(
              color = MaterialTheme.colorScheme.surfaceContainerHighest,
              shape = RoundedCornerShape(10.dp),
              modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !isLoadingAtt) { onOpenAttachment(att) }
                .testTag("attachment_chip_${att.id}"),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
              ) {
                if (isLoadingAtt) {
                  CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                  Icon(Icons.Filled.AttachFile, contentDescription = "Tệp đính kèm", modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text(att.fileName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  if (att.sizeBytes > 0L) {
                    Text(formatByteSize(att.sizeBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                }
                Text("Xem", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
              }
            }
          }
        }
      }
    }
  }
}

/** Sandboxed HTML email renderer: JS disabled, file/content access blocked, dark theme safe wrapper. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SandboxedEmailWebView(html: String) {
  val wrappedHtml = remember(html) {
    """
    <!doctype html>
    <html><head>
      <meta name="viewport" content="width=device-width, initial-scale=1.0">
      <meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src https: data:; style-src 'unsafe-inline';">
      <style>
        body { background:#1D202A; color:#E5E7EE; font-family:sans-serif; font-size:14px; line-height:1.5; margin:0; word-wrap:break-word; }
        a { color:#B4C2FF; }
        img { max-width:100%; height:auto; border-radius:8px; }
        table { max-width:100% !important; }
      </style>
    </head><body>$html</body></html>
    """.trimIndent()
  }
  AndroidView(
    factory = { ctx ->
      WebView(ctx).apply {
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        settings.apply {
          javaScriptEnabled = false
          allowFileAccess = false
          allowContentAccess = false
          mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
          loadWithOverviewMode = true
          useWideViewPort = true
        }
        webViewClient = object : WebViewClient() {
          override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
        }
      }
    },
    update = { webView ->
      webView.loadDataWithBaseURL(null, wrappedHtml, "text/html", "UTF-8", null)
    },
    modifier = Modifier
      .fillMaxWidth()
      .height(340.dp),
  )
}
