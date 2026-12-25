package com.nexo.mailai.feature.assistant.impl

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexo.mailai.core.designsystem.BodyFontFamily
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import com.nexo.mailai.core.model.WebSourceReceipt
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Rich Markdown renderer:
 * - 15.sp/23.sp Inter prose with tiered block spacing
 * - Bundled JetBrains Mono for inline code and fenced code blocks (via RichMarkdownCards)
 * - Smart tables, callouts, checklists, clickable links, inline [1] citations, streaming cursor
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
