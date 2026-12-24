package com.nexo.mailai.feature.assistant.impl

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.PriorityHigh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.WrapText
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexo.mailai.core.designsystem.BodyFontFamily
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.MonoFontFamily
import com.nexo.mailai.core.model.WebSourceReceipt
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private enum class CalloutKind { NOTE, TIP, WARNING, IMPORTANT }

private sealed interface MdBlock {
  data class Paragraph(val text: String) : MdBlock
  data class Heading(val level: Int, val text: String) : MdBlock
  data class CodeBlock(val language: String, val code: String) : MdBlock
  data class BlockQuote(val text: String) : MdBlock
  data class Callout(val kind: CalloutKind, val title: String, val text: String) : MdBlock
  data class Bullet(val text: String) : MdBlock
  data class OrderedItem(val number: Int, val text: String) : MdBlock
  data class CheckItem(val id: Int, val checked: Boolean, val text: String) : MdBlock
  data object HorizontalRule : MdBlock
  data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock
}

private const val TAG_LINK = "URL"
private const val TAG_CITATION = "CIT"

/**
 * Upgraded Rich Markdown renderer (dexuatui2 §3.2):
 * - 15.sp/23.sp Inter prose with tiered block spacing
 * - Bundled JetBrains Mono for inline code (tinted pill) and fenced code blocks
 * - Syntax-highlighted code blocks with wrap toggle, Copy checkmark feedback, collapse > 20 lines
 * - Smart tables with min/max column widths, zebra striping, inline markdown, Copy MD/TSV
 * - Ordered lists, horizontal rules, callouts, strikethrough, clickable links, inline [1] citations
 * - Smooth pulsing streaming cursor
 */
@Composable
fun RichMarkdownContent(
  markdown: String,
  isStreaming: Boolean = false,
  webSources: List<WebSourceReceipt> = emptyList(),
  messageKey: String = "",
  onCitationClick: ((Int) -> Unit)? = null,
  onLinkError: ((String) -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
  val clipboard = LocalClipboardManager.current
  val context = LocalContext.current
  val checkedOverrides = remember(messageKey) { mutableStateMapOf<Int, Boolean>() }
  val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

  val proseStyle = TextStyle(
    fontFamily = BodyFontFamily,
    fontSize = 15.sp,
    lineHeight = 23.sp,
    color = MaterialTheme.colorScheme.onSurface,
  )
  val inlineCodeBg = MaterialTheme.colorScheme.surfaceContainerHighest
  val inlineCodeFg = MaterialTheme.colorScheme.primary
  val linkColor = MaterialTheme.colorScheme.primary
  val citationBg = MaterialTheme.colorScheme.primaryContainer
  val citationFg = MaterialTheme.colorScheme.onPrimaryContainer
  val strikeColor = MaterialTheme.colorScheme.onSurfaceVariant

  val openSafeUrl: (String) -> Unit = remember(context, onLinkError) {
    { rawUrl ->
      val parsed = rawUrl.toHttpUrlOrNull()
      if (parsed == null || parsed.scheme !in setOf("http", "https")) {
        onLinkError?.invoke("Liên kết không hợp lệ.")
      } else {
        runCatching {
          val intent = Intent(Intent.ACTION_VIEW, Uri.parse(parsed.toString()))
            .addCategory(Intent.CATEGORY_BROWSABLE)
          context.startActivity(intent)
        }.onFailure {
          onLinkError?.invoke("Không tìm thấy trình duyệt để mở liên kết.")
        }
      }
    }
  }

  val content: @Composable (Modifier) -> Unit = { colModifier ->
    Column(modifier = colModifier) {
      blocks.forEachIndexed { idx, block ->
        val topPad = when {
          idx == 0 -> 0.dp
          block is MdBlock.Heading -> 12.dp
          block is MdBlock.CodeBlock || block is MdBlock.Table || block is MdBlock.Callout -> 10.dp
          block is MdBlock.HorizontalRule -> 12.dp
          else -> 8.dp
        }
        val bottomPad = when {
          block is MdBlock.Heading -> 4.dp
          block is MdBlock.CodeBlock || block is MdBlock.Table || block is MdBlock.Callout -> 10.dp
          block is MdBlock.HorizontalRule -> 12.dp
          else -> 0.dp
        }
        Box(modifier = Modifier.padding(top = topPad, bottom = bottomPad)) {
          when (block) {
            is MdBlock.Heading -> {
              val style = when (block.level) {
                1 -> MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                2 -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                else -> MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
              }
              val annotated = remember(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size) {
                parseInlineMarkdown(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size)
              }
              RichInlineText(annotated, style, openSafeUrl, onCitationClick, webSources)
            }
            is MdBlock.Paragraph -> {
              val annotated = remember(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size) {
                parseInlineMarkdown(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size)
              }
              RichInlineText(annotated, proseStyle, openSafeUrl, onCitationClick, webSources)
            }
            is MdBlock.Bullet -> {
              Row(modifier = Modifier.fillMaxWidth()) {
                Text("•", style = proseStyle.copy(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold), modifier = Modifier.width(18.dp))
                val annotated = remember(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size) {
                  parseInlineMarkdown(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size)
                }
                Box(Modifier.weight(1f)) {
                  RichInlineText(annotated, proseStyle, openSafeUrl, onCitationClick, webSources)
                }
              }
            }
            is MdBlock.OrderedItem -> {
              Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                  text = "${block.number}.",
                  style = proseStyle.copy(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold),
                  textAlign = TextAlign.End,
                  modifier = Modifier.width(26.dp).padding(end = 6.dp),
                )
                val annotated = remember(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size) {
                  parseInlineMarkdown(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size)
                }
                Box(Modifier.weight(1f)) {
                  RichInlineText(annotated, proseStyle, openSafeUrl, onCitationClick, webSources)
                }
              }
            }
            is MdBlock.CheckItem -> {
              val checked = checkedOverrides[block.id] ?: block.checked
              Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Checkbox(checked = checked, onCheckedChange = { checkedOverrides[block.id] = it })
                val annotated = remember(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size) {
                  parseInlineMarkdown(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size)
                }
                RichInlineText(
                  annotated = annotated,
                  style = proseStyle.copy(
                    textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
                    color = if (checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                  ),
                  onOpenUrl = openSafeUrl,
                  onCitationClick = onCitationClick,
                  webSources = webSources,
                  modifier = Modifier.weight(1f),
                )
              }
            }
            is MdBlock.HorizontalRule -> {
              HorizontalDivider(
                thickness = MailAiChatShapes.HairlineWidth,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
              )
            }
            is MdBlock.BlockQuote -> {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .height(IntrinsicSize.Min)
                  .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(10.dp))
                  .padding(end = 12.dp, top = 8.dp, bottom = 8.dp),
              ) {
                Box(
                  modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
                )
                Spacer(Modifier.width(10.dp))
                val annotated = remember(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size) {
                  parseInlineMarkdown(block.text, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources.size)
                }
                RichInlineText(annotated, proseStyle.copy(fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant), openSafeUrl, onCitationClick, webSources)
              }
            }
            is MdBlock.Callout -> {
              CalloutCard(block, proseStyle, inlineCodeBg, inlineCodeFg, linkColor, citationBg, citationFg, strikeColor, webSources, openSafeUrl, onCitationClick)
            }
            is MdBlock.CodeBlock -> {
              val shouldHighlight = !(isStreaming && idx == blocks.lastIndex)
              IdeCodeBlockCard(
                block = block,
                isDark = isDark,
                highlightSyntax = shouldHighlight,
                onCopy = { clipboard.setText(AnnotatedString(block.code)) },
              )
            }
            is MdBlock.Table -> {
              SmartTableCard(
                block = block,
                inlineCodeBg = inlineCodeBg,
                inlineCodeFg = inlineCodeFg,
                linkColor = linkColor,
                citationBg = citationBg,
                citationFg = citationFg,
                strikeColor = strikeColor,
                webSources = webSources,
                onCopyText = { clipboard.setText(AnnotatedString(it)) },
                onOpenUrl = openSafeUrl,
                onCitationClick = onCitationClick,
              )
            }
          }
        }
      }
      if (isStreaming) {
        Spacer(Modifier.height(2.dp))
        AnimatedStreamingCursor()
      }
    }
  }

  if (isStreaming) {
    content(modifier)
  } else {
    SelectionContainer(modifier = modifier) {
      content(Modifier)
    }
  }
}

@Suppress("DEPRECATION")
@Composable
private fun RichInlineText(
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
private fun CalloutCard(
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
private fun IdeCodeBlockCard(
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
private fun SmartTableCard(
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
private fun AnimatedStreamingCursor() {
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

private val orderedListRegex = Regex("""^(\d+)\.\s+(.*)$""")
private val calloutHeaderRegex = Regex("""^\[!(NOTE|TIP|WARNING|IMPORTANT)\]\s*(.*)$""", RegexOption.IGNORE_CASE)
private val hrRegex = Regex("""^(\-{3,}|\*{3,}|_{3,})$""")

private fun parseMarkdownBlocks(raw: String): List<MdBlock> {
  val lines = raw.replace("\r\n", "\n").split("\n")
  val out = mutableListOf<MdBlock>()
  var i = 0
  var checkId = 0
  while (i < lines.size) {
    val line = lines[i]
    val trimmed = line.trim()
    when {
      trimmed.isEmpty() -> i++
      hrRegex.matches(trimmed) -> {
        out += MdBlock.HorizontalRule
        i++
      }
      trimmed.startsWith("```") -> {
        val lang = trimmed.removePrefix("```").trim()
        val buf = StringBuilder()
        i++
        while (i < lines.size && !lines[i].trim().startsWith("```")) {
          if (buf.isNotEmpty()) buf.append('\n')
          buf.append(lines[i])
          i++
        }
        if (i < lines.size) i++
        out += MdBlock.CodeBlock(lang, buf.toString())
      }
      trimmed.startsWith("|") && i + 1 < lines.size && lines[i + 1].trim().contains("---") -> {
        val headers = splitTableRow(trimmed)
        i += 2
        val rows = mutableListOf<List<String>>()
        while (i < lines.size && lines[i].trim().startsWith("|")) {
          rows += splitTableRow(lines[i].trim())
          i++
        }
        out += MdBlock.Table(headers, rows)
      }
      trimmed.startsWith("### ") -> { out += MdBlock.Heading(3, trimmed.drop(4)); i++ }
      trimmed.startsWith("## ") -> { out += MdBlock.Heading(2, trimmed.drop(3)); i++ }
      trimmed.startsWith("# ") -> { out += MdBlock.Heading(1, trimmed.drop(2)); i++ }
      trimmed.startsWith("- [x] ", ignoreCase = true) -> {
        out += MdBlock.CheckItem(checkId++, true, trimmed.drop(6)); i++
      }
      trimmed.startsWith("- [ ] ") -> {
        out += MdBlock.CheckItem(checkId++, false, trimmed.drop(6)); i++
      }
      trimmed.startsWith("> ") || trimmed == ">" -> {
        val buf = mutableListOf<String>()
        while (i < lines.size && (lines[i].trim().startsWith("> ") || lines[i].trim() == ">")) {
          buf += lines[i].trim().removePrefix(">").trimStart()
          i++
        }
        val firstMatch = buf.firstOrNull()?.let { calloutHeaderRegex.matchEntire(it.trim()) }
        if (firstMatch != null) {
          val kind = runCatching { CalloutKind.valueOf(firstMatch.groupValues[1].uppercase()) }.getOrDefault(CalloutKind.NOTE)
          val title = firstMatch.groupValues[2].trim()
          val body = buf.drop(1).joinToString("\n").trim()
          out += MdBlock.Callout(kind, title, body)
        } else {
          out += MdBlock.BlockQuote(buf.joinToString("\n"))
        }
      }
      orderedListRegex.matches(trimmed) -> {
        val m = orderedListRegex.matchEntire(trimmed)!!
        out += MdBlock.OrderedItem(m.groupValues[1].toIntOrNull() ?: 1, m.groupValues[2])
        i++
      }
      trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
        out += MdBlock.Bullet(trimmed.drop(2)); i++
      }
      else -> {
        val buf = mutableListOf<String>()
        while (i < lines.size) {
          val cur = lines[i].trim()
          if (cur.isEmpty() || hrRegex.matches(cur) || cur.startsWith("```") || cur.startsWith("#") ||
            cur.startsWith("- ") || cur.startsWith("* ") || cur.startsWith("> ") || cur == ">" ||
            orderedListRegex.matches(cur) ||
            (cur.startsWith("|") && i + 1 < lines.size && lines[i + 1].trim().contains("---"))
          ) break
          buf += lines[i]
          i++
        }
        out += MdBlock.Paragraph(buf.joinToString("\n"))
      }
    }
  }
  return out
}

private fun splitTableRow(row: String): List<String> =
  row.trim().trim('|').split('|').map { it.trim() }

private val citationRegex = Regex("""\[(\d{1,2})]""")

private fun parseInlineMarkdown(
  text: String,
  inlineCodeBg: Color,
  inlineCodeFg: Color,
  linkColor: Color,
  citationBg: Color,
  citationFg: Color,
  strikeColor: Color,
  webSourceCount: Int,
): AnnotatedString = buildAnnotatedString {
  var i = 0
  while (i < text.length) {
    when {
      // Bold **...**
      text.startsWith("**", i) -> {
        val end = text.indexOf("**", i + 2)
        if (end > i + 2) {
          withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text.substring(i + 2, end)) }
          i = end + 2
        } else {
          append("**"); i += 2
        }
      }
      // Strikethrough ~~...~~
      text.startsWith("~~", i) -> {
        val end = text.indexOf("~~", i + 2)
        if (end > i + 2) {
          withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = strikeColor)) {
            append(text.substring(i + 2, end))
          }
          i = end + 2
        } else {
          append("~~"); i += 2
        }
      }
      // Inline code `...`
      text.startsWith("`", i) -> {
        val end = text.indexOf('`', i + 1)
        if (end > i + 1) {
          withStyle(
            SpanStyle(
              fontFamily = MonoFontFamily,
              fontSize = 13.5.sp,
              background = inlineCodeBg,
              color = inlineCodeFg,
            ),
          ) {
            append(" ${text.substring(i + 1, end)} ")
          }
          i = end + 1
        } else {
          append('`'); i++
        }
      }
      // Markdown link [label](https://...)
      text[i] == '[' -> {
        val closeBracket = text.indexOf(']', i + 1)
        if (closeBracket > i + 1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
          val closeParen = text.indexOf(')', closeBracket + 2)
          if (closeParen > closeBracket + 2) {
            val label = text.substring(i + 1, closeBracket)
            val url = text.substring(closeBracket + 2, closeParen).trim()
            if (url.startsWith("http://") || url.startsWith("https://")) {
              pushStringAnnotation(tag = TAG_LINK, annotation = url)
              withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
                append(label)
              }
              pop()
              i = closeParen + 1
              continue
            }
          }
        }
        // Inline citation chip [1], [2] when web sources exist
        val citMatch = if (webSourceCount > 0) citationRegex.matchAt(text, i) else null
        val citNum = citMatch?.groupValues?.get(1)?.toIntOrNull()
        if (citMatch != null && citNum != null && citNum in 1..webSourceCount) {
          pushStringAnnotation(tag = TAG_CITATION, annotation = citNum.toString())
          withStyle(
            SpanStyle(
              background = citationBg,
              color = citationFg,
              fontSize = 11.5.sp,
              fontWeight = FontWeight.SemiBold,
            ),
          ) {
            append(" $citNum ")
          }
          pop()
          i += citMatch.value.length
        } else {
          append('['); i++
        }
      }
      // Italic *...*
      text.startsWith("*", i) -> {
        val end = text.indexOf('*', i + 1)
        if (end > i + 1) {
          withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(text.substring(i + 1, end)) }
          i = end + 1
        } else {
          append('*'); i++
        }
      }
      else -> {
        append(text[i]); i++
      }
    }
  }
}
