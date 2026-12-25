package com.nexo.mailai.feature.assistant.impl

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexo.mailai.core.designsystem.BodyFontFamily
import com.nexo.mailai.core.designsystem.MailAiChatShapes
import java.util.Calendar

private data class EmptyPromptCard(
  val icon: ImageVector,
  val title: String,
  val subtitle: String,
  val prompt: String,
)

@Composable
internal fun CommandCenterEmptyState(
  hasGmail: Boolean,
  unreadCount: Int,
  importantCount: Int,
  onPickPrompt: (String) -> Unit,
) {
  val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
  val greeting = when {
    hour < 12 -> "Chào buổi sáng"
    hour < 18 -> "Chào buổi chiều"
    else -> "Chào buổi tối"
  }
  val cards = if (hasGmail) listOf(
    EmptyPromptCard(Icons.Outlined.WbSunny, "Bản tin sáng", "$unreadCount chưa đọc · $importantCount quan trọng", "Tạo bản tin sáng gồm 3 thư quan trọng nhất cần trả lời, hóa đơn/deadline sắp tới và nhắc việc hôm nay."),
    EmptyPromptCard(Icons.Outlined.ReceiptLong, "Lọc hóa đơn", "Tổng hợp thanh toán", "Tìm tất cả email hóa đơn hoặc thanh toán tháng này và tóm tắt thành bảng."),
    EmptyPromptCard(Icons.Outlined.MailOutline, "Soạn thư nhanh", "Viết nháp lịch sự", "Soạn bản nháp email xác nhận lịch họp lịch sự và ngắn gọn."),
    EmptyPromptCard(Icons.Outlined.TaskAlt, "Rút ra hạn chót", "Kiểm tra việc cần làm", "Kiểm tra email tuần này có deadline hoặc việc cần xử lý không."),
  ) else listOf(
    EmptyPromptCard(Icons.Outlined.AutoAwesome, "Tin tức hôm nay", "Tìm kiếm web mới nhất", "Tìm tin tức công nghệ đáng chú ý hôm nay."),
    EmptyPromptCard(Icons.Outlined.TaskAlt, "Lập kế hoạch", "Danh sách việc cần làm", "Lập danh sách việc cần làm hôm nay giúp tôi."),
    EmptyPromptCard(Icons.Outlined.MailOutline, "Viết email mẫu", "Nhanh & chuyên nghiệp", "Viết mẫu email xin phép nghỉ một ngày lịch sự."),
    EmptyPromptCard(Icons.Outlined.ReceiptLong, "Chống lừa đảo", "Tóm tắt 5 ý bảo mật", "Giải thích cách bảo mật email khỏi lừa đảo phishing trong 5 ý."),
  )

  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
    modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
  ) {
    Box(
      contentAlignment = Alignment.Center,
      modifier = Modifier
        .size(48.dp)
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)),
    ) {
      Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
    }
    Spacer(Modifier.height(14.dp))
    Text(
      text = greeting,
      style = MaterialTheme.typography.headlineSmall,
      color = MaterialTheme.colorScheme.onSurface,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(4.dp))
    Text(
      text = if (hasGmail) "Mình giúp gì cho hộp thư của bạn?" else "Bạn muốn hỏi hoặc tìm gì hôm nay?",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(24.dp))
    cards.chunked(2).forEach { pair ->
      Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
      ) {
        pair.forEachIndexed { cIdx, card ->
          Surface(
            shape = MailAiChatShapes.RichCard,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            onClick = { onPickPrompt(card.prompt) },
            modifier = Modifier.weight(1f),
          ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Icon(
                card.icon,
                contentDescription = null,
                tint = if (cIdx == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(18.dp),
              )
              Text(card.title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(card.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      }
    }
  }
}

internal fun isUserMessagePendingDelivery(
  isUser: Boolean,
  isLatestUserMessage: Boolean,
  state: AssistantUiState,
): Boolean {
  if (!isUser || !isLatestUserMessage || !state.isRunning) return false
  if (state.isSentToModel) return false
  val streamMsg = state.streamingMessage ?: return true
  val modelHasActivity = streamMsg.content.isNotBlank() ||
    !streamMsg.reasoningContent.isNullOrBlank() ||
    streamMsg.steps.isNotEmpty() ||
    streamMsg.errorMessage != null
  return !modelHasActivity
}

/** Floating ChatGPT/Claude-style Composer Pill with safe bottom navigation inset. */
@Composable
internal fun ComposerInputLayout(
  text: String,
  isRunning: Boolean,
  isListening: Boolean,
  onTextChange: (String) -> Unit,
  onOpenContextPicker: () -> Unit,
  onToggleVoice: () -> Unit,
  onImprove: () -> Unit,
  onSend: (steer: Boolean) -> Unit,
  onStop: () -> Unit,
) {
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .navigationBarsPadding()
      .padding(horizontal = 12.dp, vertical = 10.dp),
  ) {
    Surface(
      shape = MailAiChatShapes.ComposerPill,
      color = MaterialTheme.colorScheme.surfaceContainer,
      border = BorderStroke(MailAiChatShapes.HairlineWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)),
      tonalElevation = 2.dp,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        verticalAlignment = Alignment.Bottom,
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
      ) {
        IconButton(
          onClick = onOpenContextPicker,
          modifier = Modifier.testTag("composer_context_button"),
        ) {
          Icon(Icons.Outlined.Add, contentDescription = "Đính kèm ngữ cảnh", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(
          contentAlignment = Alignment.CenterStart,
          modifier = Modifier
            .weight(1f)
            .padding(vertical = 12.dp, horizontal = 2.dp),
        ) {
          if (text.isEmpty()) {
            Text(
              text = when {
                isListening -> "Đang nghe giọng nói…"
                isRunning -> "Gửi để chèn hướng dẫn…"
                else -> "Nhắn MailAI…"
              },
              style = TextStyle(fontFamily = BodyFontFamily, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          BasicTextField(
            value = text,
            onValueChange = onTextChange,
            maxLines = 5,
            textStyle = TextStyle(
              fontFamily = BodyFontFamily,
              fontSize = 15.sp,
              lineHeight = 22.sp,
              color = MaterialTheme.colorScheme.onSurface,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth().testTag("composer_input"),
          )
        }
        if (text.isNotBlank()) {
          IconButton(
            onClick = onImprove,
            modifier = Modifier.testTag("composer_improve_button"),
          ) {
            Icon(Icons.Rounded.AutoFixHigh, contentDescription = "Cải thiện câu lệnh", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
          }
        }
        if (isRunning && text.isBlank()) {
          IconButton(onClick = onStop, modifier = Modifier.testTag("composer_stop_button")) {
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface),
            ) {
              Icon(Icons.Rounded.Stop, contentDescription = "Dừng xử lý", tint = MaterialTheme.colorScheme.surface, modifier = Modifier.size(18.dp))
            }
          }
        } else if (text.isBlank()) {
          IconButton(onClick = onToggleVoice, modifier = Modifier.testTag("composer_mic_button")) {
            Icon(
              Icons.Outlined.Mic,
              contentDescription = if (isListening) "Dừng nghe" else "Nhập liệu giọng nói",
              tint = if (isListening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        } else {
          IconButton(
            onClick = { onSend(isRunning) },
            modifier = Modifier.testTag("composer_send_button"),
          ) {
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface),
            ) {
              Icon(Icons.Rounded.ArrowUpward, contentDescription = "Gửi", tint = MaterialTheme.colorScheme.surface, modifier = Modifier.size(18.dp))
            }
          }
        }
      }
    }
  }
}
