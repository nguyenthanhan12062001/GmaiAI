package com.nexo.mailai.feature.assistant.impl

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.PriorityHigh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.WrapText
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.MonoFontFamily
import com.nexo.mailai.core.model.WebSourceReceipt
import kotlinx.coroutines.delay

@Suppress("DEPRECATION")
@Composable
internal fun RichInlineText(
  annotated: AnnotatedString,
  style: TextStyle,
  onOpenUrl: (String) -> Unit,
  onCitationClick: ((Int) -> Unit)?,
  webSources: List<WebSourceReceipt>,
  modifier: Modifier = Modifier,
) {
  val hasAnnotations = remember(annotated) {
    annotated.getStringAnnotations(TAG_LINK, 0, annotated.length).isNotEmpty() ||
      annotated.getStringAnnotations(TAG_CITATION, 0, annotated.length).isNotEmpty()
  }
  if (!hasAnnotations) {
    Text(text = annotated, style = style, modifier = modifier)
  } else {
    ClickableText(
      text = annotated,
      style = style,
      modifier = modifier,
      onClick = { offset ->
        annotated.getStringAnnotations(TAG_LINK, offset, offset).firstOrNull()?.let { ann ->
          onOpenUrl(ann.item)
          return@ClickableText
        }
        annotated.getStringAnnotations(TAG_CITATION, offset, offset).firstOrNull()?.let { ann ->
          val idx = ann.item.toIntOrNull()
          if (idx != null) {
            if (onCitationClick != null) {
              onCitationClick(idx)
            } else {
              webSources.getOrNull(idx - 1)?.url?.let(onOpenUrl)
            }
          }
        }
      },
    )
  }
}

@Composable
internal fun CalloutCard(
  block: MdBlock.Callout,
  proseStyle: TextStyle,
  inlineCodeBg: Color,
  inlineCodeFg: Color,
  linkColor: Color,
  citationBg: Color,
  citationFg: Color,
  strikeColor: Color,
  webSources: List<WebSourceReceipt>,
  onOpenUrl: (String) -> Unit,
  onCitationClick: ((Int) -> Unit)?,
) {
  val (accent, icon, defaultLabel) = when (block.kind) {
    CalloutKind.NOTE -> Triple(MaterialTheme.colorScheme.primary, Icons.Outlined.Info, "Ghi chú")
    CalloutKind.TIP -> Triple(MailAiPalette.SuccessMint, Icons.Outlined.Lightbulb, "Mẹo")
    CalloutKind.WARNING -> Triple(MailAiPalette.WarningAmber, Icons.Outlined.WarningAmber, "Cảnh báo")
    CalloutKind.IMPORTANT -> Triple(MaterialTheme.colorScheme.error, Icons.Outlined.PriorityHigh, "Quan trọng")
  }
  Surface(
    shape = MailAiChatShapes.Callout,
    color = accent.copy(alpha = 0.10f),
    border = BorderStroke(MailAiChatShapes.HairlineWidth, accent.copy(alpha = 0.30f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(modifier = Modifier.height(IntrinsicSize.Min)) {
      Box(Modifier.width(3.dp).fillMaxHeight().background(accent))
      Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(block.title.ifBlank { defaultLabel }, style = MaterialTheme.typography.labelMedium, color = accent)
        }
        val annotated = remember(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size) {
          parseInlineMarkdown(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size)
        }
        RichInlineText(annotated, proseStyle.copy(fontSize = 14.sp, lineHeight = 21.sp), onOpenUrl, onCitationClick, webSources)
      }
    }
  }
}

@Composable
internal fun IdeCodeBlockCard(
  block: MdBlock.CodeBlock,
  isDark: Boolean,
  highlightSyntax: Boolean = true,
  onCopy: () -> Unit,
) {
  var wrap by remember { mutableStateOf(false) }
  var copied by remember { mutableStateOf(false) }
  var expanded by remember { mutableStateOf(false) }
  val lines = remember(block.code) { block.code.split('\n') }
  val collapsible = lines.size > 20
  val displayedCode = remember(block.code, expanded, collapsible) {
    if (collapsible && !expanded) lines.take(16).joinToString("\n") else block.code
  }
  val highlighted = remember(displayedCode, block.language, isDark, highlightSyntax) {
    if (highlightSyntax) {
      SyntaxHighlighter.highlight(displayedCode, block.language, isDark)
    } else {
      AnnotatedString(displayedCode)
    }
  }

  LaunchedEffect(copied) {
    if (copied) {
      delay(2_000L)
      copied = false
    }
  }

  val bodyBg = if (isDark) MailAiPalette.CodeCanvasDark else MaterialTheme.colorScheme.surfaceContainerLowest
  Surface(
    shape = MailAiChatShapes.CodeBlock,
    color = bodyBg,
    border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .fillMaxWidth()
          .background(MaterialTheme.colorScheme.surfaceContainerLow)
          .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
      ) {
        Text(
          text = block.language.ifBlank { "code" }.lowercase(),
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { wrap = !wrap }) {
          Icon(
            Icons.Outlined.WrapText,
            contentDescription = if (wrap) "Tắt ngắt dòng" else "Bật ngắt dòng",
            tint = if (wrap) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
          )
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier
            .clickable { onCopy(); copied = true }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        ) {
          Icon(
            imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
            contentDescription = "Sao chép mã",
            tint = if (copied) MailAiPalette.SuccessMint else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp),
          )
          Spacer(Modifier.width(4.dp))
          Text(
            text = if (copied) "Đã chép ✓" else "Chép",
            style = MaterialTheme.typography.labelSmall,
            color = if (copied) MailAiPalette.SuccessMint else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      val textMod = if (wrap) {
        Modifier.fillMaxWidth().padding(12.dp)
      } else {
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp)
      }
      Text(
        text = highlighted,
        style = TextStyle(
          fontFamily = MonoFontFamily,
          fontSize = 12.5.sp,
          lineHeight = 19.sp,
          color = MaterialTheme.colorScheme.onSurface,
        ),
        softWrap = wrap,
        modifier = textMod,
      )
      if (collapsible) {
        HorizontalDivider(thickness = MailAiChatShapes.HairlineWidth, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
        TextButton(
          onClick = { expanded = !expanded },
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = if (expanded) "Thu gọn" else "Xem thêm (${lines.size - 16} dòng)",
            style = MaterialTheme.typography.labelMedium,
          )
        }
      }
    }
  }
}

@Composable
internal fun SmartTableCard(
  block: MdBlock.Table,
  inlineCodeBg: Color,
  inlineCodeFg: Color,
  linkColor: Color,
  citationBg: Color,
  citationFg: Color,
  strikeColor: Color,
  webSources: List<WebSourceReceipt>,
  onCopyText: (String) -> Unit,
  onOpenUrl: (String) -> Unit,
  onCitationClick: ((Int) -> Unit)?,
) {
  var copiedMode by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(copiedMode) {
    if (copiedMode != null) {
      delay(1_800L)
      copiedMode = null
    }
  }
  val toMarkdown = remember(block) {
    buildString {
      appendLine("| ${block.headers.joinToString(" | ")} |")
      appendLine("| ${block.headers.joinToString(" | ") { "---" }} |")
      block.rows.forEach { r ->
        appendLine("| ${block.headers.indices.joinToString(" | ") { r.getOrNull(it).orEmpty() }} |")
      }
    }.trim()
  }
  val toTsv = remember(block) {
    buildString {
      appendLine(block.headers.joinToString("\t"))
      block.rows.forEach { r ->
        appendLine(block.headers.indices.joinToString("\t") { r.getOrNull(it).orEmpty() })
      }
    }.trim()
  }

  Surface(
    shape = MailAiChatShapes.CodeBlock,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = MailAiChatShapes.SoftBorderAlpha)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .fillMaxWidth()
          .background(MaterialTheme.colorScheme.surfaceContainer)
          .padding(horizontal = 12.dp, vertical = 4.dp),
      ) {
        Text(
          text = "${block.headers.size} cột × ${block.rows.size} dòng",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.weight(1f),
        )
        Text(
          text = if (copiedMode == "md") "Đã chép ✓" else "MD",
          style = MaterialTheme.typography.labelSmall,
          color = if (copiedMode == "md") MailAiPalette.SuccessMint else MaterialTheme.colorScheme.primary,
          modifier = Modifier.clickable { onCopyText(toMarkdown); copiedMode = "md" }.padding(horizontal = 8.dp, vertical = 6.dp),
        )
        Text(
          text = if (copiedMode == "tsv") "Đã chép ✓" else "TSV",
          style = MaterialTheme.typography.labelSmall,
          color = if (copiedMode == "tsv") MailAiPalette.SuccessMint else MaterialTheme.colorScheme.primary,
          modifier = Modifier.clickable { onCopyText(toTsv); copiedMode = "tsv" }.padding(horizontal = 8.dp, vertical = 6.dp),
        )
      }
      Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
        Row(
          modifier = Modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f))
            .padding(vertical = 8.dp),
        ) {
          block.headers.forEach { h ->
            val annotated = remember(h, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size) {
              parseInlineMarkdown(h, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size)
            }
            RichInlineText(
              annotated = annotated,
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface),
              onOpenUrl = onOpenUrl,
              onCitationClick = onCitationClick,
              webSources = webSources,
              modifier = Modifier.widthIn(min = 84.dp, max = 260.dp).padding(horizontal = 10.dp),
            )
          }
        }
        HorizontalDivider(thickness = MailAiChatShapes.HairlineWidth, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        block.rows.forEachIndexed { rIdx, row ->
          val zebraBg = if (rIdx % 2 == 1) MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.45f) else Color.Transparent
          Row(modifier = Modifier.background(zebraBg).padding(vertical = 7.dp)) {
            block.headers.indices.forEach { cIdx ->
              val cellText = row.getOrNull(cIdx).orEmpty()
              val annotated = remember(cellText, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size) {
                parseInlineMarkdown(cellText, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size)
              }
              RichInlineText(
                annotated = annotated,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurface),
                onOpenUrl = onOpenUrl,
                onCitationClick = onCitationClick,
                webSources = webSources,
                modifier = Modifier.widthIn(min = 84.dp, max = 260.dp).padding(horizontal = 10.dp),
              )
            }
          }
          if (rIdx < block.rows.lastIndex) {
            HorizontalDivider(thickness = MailAiChatShapes.HairlineWidth, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
          }
        }
      }
    }
  }
}

@Composable
internal fun AnimatedStreamingCursor() {
  val infinite = rememberInfiniteTransition(label = "stream_cursor")
  val alpha by infinite.animateFloat(
    initialValue = 1f,
    targetValue = 0.15f,
    animationSpec = infiniteRepeatable(animation = tween(700), repeatMode = RepeatMode.Reverse),
    label = "cursor_alpha",
  )
  Box(
    modifier = Modifier
      .width(8.dp)
      .height(15.dp)
      .background(MaterialTheme.colorScheme.primary.copy(alpha = alpha), RoundedCornerShape(2.dp)),
  )
}
