package com.nexo.mailai.feature.thread.impl

import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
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
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.designsystem.MonoFontFamily
import com.nexo.mailai.core.model.PhishingAssessment
import com.nexo.mailai.core.model.SmartCardData
import java.text.SimpleDateFormat
import java.util.Locale

/** G1 — Phishing & risk banner combining instant heuristic rules and deep AI analysis. */
@Composable
internal fun PhishingWarningBanner(
  assessment: PhishingAssessment,
  isAnalyzing: Boolean,
  onAnalyzeDeep: () -> Unit,
  onAskAi: () -> Unit,
  modifier: Modifier = Modifier,
) {
  if (assessment.riskLevel == "safe" && assessment.reasons.isEmpty()) return
  val isHigh = assessment.riskLevel == "high"
  val containerColor = if (isHigh) {
    MaterialTheme.colorScheme.errorContainer
  } else {
    MaterialTheme.colorScheme.tertiaryContainer
  }
  val contentColor = if (isHigh) {
    MaterialTheme.colorScheme.onErrorContainer
  } else {
    MaterialTheme.colorScheme.onTertiaryContainer
  }

  Surface(
    color = containerColor,
    shape = RoundedCornerShape(16.dp),
    modifier = modifier
      .fillMaxWidth()
      .testTag("phishing_warning_banner"),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = if (isHigh) Icons.Filled.WarningAmber else Icons.Filled.Security,
          contentDescription = null,
          tint = contentColor,
          modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
          text = if (isHigh) {
            "Cảnh báo rủi ro lừa đảo cao"
          } else {
            "Email có dấu hiệu đáng ngờ"
          },
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = contentColor,
          modifier = Modifier.weight(1f),
        )
        Text(
          text = if (assessment.source == "ai") "Phân tích AI" else "Quy tắc",
          style = MaterialTheme.typography.labelSmall,
          color = contentColor.copy(alpha = 0.8f),
        )
      }

      assessment.reasons.take(3).forEach { reason ->
        Text(
          text = "• $reason",
          style = MaterialTheme.typography.bodySmall,
          color = contentColor,
        )
      }

      if (assessment.recommendedAction.isNotBlank()) {
        Text(
          text = "Khuyến nghị: ${assessment.recommendedAction}",
          style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
          color = contentColor,
        )
      }

      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (assessment.source != "ai") {
          FilledTonalButton(
            onClick = onAnalyzeDeep,
            enabled = !isAnalyzing,
            modifier = Modifier.testTag("phishing_analyze_deep_button"),
          ) {
            if (isAnalyzing) {
              CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
              Spacer(Modifier.width(6.dp))
            } else {
              Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
            }
            Text(if (isAnalyzing) "Đang kiểm tra…" else "Phân tích sâu")
          }
        }
        TextButton(
          onClick = onAskAi,
          colors = ButtonDefaults.textButtonColors(contentColor = contentColor),
          modifier = Modifier.testTag("phishing_ask_ai_button"),
        ) {
          Text("Hỏi AI")
        }
      }
    }
  }
}

/** G2 — Structured smart card for invoices, flights, orders, OTPs, and meetings. */
@Composable
internal fun ThreadSmartCard(
  card: SmartCardData,
  onCopyText: (label: String, value: String) -> Unit,
  onAddToCalendar: (SmartCardData) -> Unit,
  onRemindPayment: (SmartCardData) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (card.type == "none") return

  val (icon, badgeLabel) = when (card.type) {
    "invoice" -> Icons.Filled.ReceiptLong to "Hóa đơn & thanh toán"
    "flight" -> Icons.Filled.Flight to "Vé bay / Đặt chỗ"
    "order" -> Icons.Filled.LocalShipping to "Đơn hàng / Giao nhận"
    "otp" -> Icons.Filled.Password to "Mã xác nhận (OTP)"
    "meeting" -> Icons.Filled.Event to "Lịch hẹn / Cuộc họp"
    else -> Icons.Filled.AutoAwesome to "Thông tin nổi bật"
  }

  Surface(
    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
    shape = RoundedCornerShape(16.dp),
    modifier = modifier
      .fillMaxWidth()
      .testTag("thread_smart_card_${card.type}"),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
          text = badgeLabel,
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.weight(1f),
        )
      }

      if (card.title.isNotBlank()) {
        Text(
          text = card.title,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color = MaterialTheme.colorScheme.onSecondaryContainer,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }

      if (card.otpCode.isNotBlank()) {
        Surface(
          color = MaterialTheme.colorScheme.surfaceContainerHighest,
          shape = RoundedCornerShape(12.dp),
        ) {
          Text(
            text = card.otpCode,
            style = MaterialTheme.typography.headlineSmall.copy(
              fontFamily = MonoFontFamily,
              fontWeight = FontWeight.Bold,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
          )
        }
      }

      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (card.amount.isNotBlank()) {
          val amountLine = listOf(card.amount, card.currency).filter { it.isNotBlank() }.joinToString(" ")
          Text(
            text = "Số tiền: $amountLine",
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSecondaryContainer,
          )
        }
        if (card.dueDateIso.isNotBlank()) {
          Text(
            text = "Hạn / Ngày: ${card.dueDateIso}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.9f),
          )
        }
        if (card.referenceCode.isNotBlank()) {
          Text(
            text = "Mã tham chiếu: ${card.referenceCode}",
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.9f),
          )
        }
        if (card.eventStartIso.isNotBlank()) {
          Text(
            text = "Thời gian: ${card.eventStartIso}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.9f),
          )
        }
        if (card.eventLocation.isNotBlank()) {
          Text(
            text = "Địa điểm: ${card.eventLocation}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.9f),
          )
        }
      }

      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (card.otpCode.isNotBlank()) {
          FilledTonalButton(
            onClick = { onCopyText("mã OTP", card.otpCode) },
            modifier = Modifier.testTag("smart_card_copy_otp"),
          ) {
            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Sao chép OTP")
          }
        }
        if (card.referenceCode.isNotBlank() && card.otpCode.isBlank()) {
          OutlinedButton(
            onClick = { onCopyText("mã tham chiếu", card.referenceCode) },
            modifier = Modifier.testTag("smart_card_copy_ref"),
          ) {
            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Sao chép mã")
          }
        }
        if (card.type == "flight" || card.type == "meeting") {
          FilledTonalButton(
            onClick = { onAddToCalendar(card) },
            modifier = Modifier.testTag("smart_card_add_calendar"),
          ) {
            Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Thêm vào Lịch")
          }
        }
        if (card.type == "invoice") {
          FilledTonalButton(
            onClick = { onRemindPayment(card) },
            modifier = Modifier.testTag("smart_card_remind_payment"),
          ) {
            Icon(Icons.Filled.Alarm, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Nhắc thanh toán")
          }
        }
      }
    }
  }
}

/** G8 — Compact inline bar to translate non-Vietnamese emails and toggle original text. */
@Composable
internal fun InlineTranslateBar(
  isTranslating: Boolean,
  isTranslated: Boolean,
  showTranslated: Boolean,
  errorMessage: String?,
  onTranslate: () -> Unit,
  onToggleOriginal: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = RoundedCornerShape(14.dp),
    modifier = modifier
      .fillMaxWidth()
      .testTag("inline_translate_bar"),
  ) {
    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Icon(
          imageVector = Icons.Filled.Translate,
          contentDescription = null,
          tint = MailAiPalette.MintBadge,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
          text = when {
            isTranslating -> "Đang dịch sang tiếng Việt…"
            isTranslated && showTranslated -> "Đang hiện bản dịch tiếng Việt"
            isTranslated -> "Đang hiện bản gốc"
            else -> "Phát hiện nội dung ngoại ngữ"
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.weight(1f),
        )
        if (isTranslating) {
          CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        } else if (isTranslated) {
          TextButton(
            onClick = onToggleOriginal,
            modifier = Modifier.testTag("inline_translate_toggle"),
          ) {
            Text(if (showTranslated) "Xem bản gốc" else "Xem bản dịch")
          }
        } else {
          TextButton(
            onClick = onTranslate,
            modifier = Modifier.testTag("inline_translate_button"),
          ) {
            Text("Dịch sang TV")
          }
        }
      }
      if (!errorMessage.isNullOrBlank()) {
        Spacer(Modifier.height(2.dp))
        Text(
          text = errorMessage,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.error,
        )
      }
    }
  }
}

/** Zero-permission Calendar insert Intent (Play Creator Program compliant). */
internal fun openCalendarInsertIntent(context: Context, fallbackSubject: String, card: SmartCardData): Boolean {
  val title = card.title.ifBlank { fallbackSubject }.ifBlank { "Sự kiện từ MailAI" }
  val startMs = parseIsoDateTimeToMs(card.eventStartIso.ifBlank { card.dueDateIso })
  val intent = Intent(Intent.ACTION_INSERT).apply {
    data = CalendarContract.Events.CONTENT_URI
    putExtra(CalendarContract.Events.TITLE, title)
    if (card.eventLocation.isNotBlank()) {
      putExtra(CalendarContract.Events.EVENT_LOCATION, card.eventLocation)
    }
    if (card.referenceCode.isNotBlank()) {
      putExtra(CalendarContract.Events.DESCRIPTION, "Mã tham chiếu: ${card.referenceCode}")
    }
    if (startMs != null) {
      putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
      putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMs + 60L * 60L * 1000L)
    }
  }
  return runCatching { context.startActivity(intent) }.isSuccess
}

private fun parseIsoDateTimeToMs(raw: String): Long? {
  val clean = raw.trim()
  if (clean.isEmpty()) return null
  val patterns = listOf(
    "yyyy-MM-dd'T'HH:mm:ss",
    "yyyy-MM-dd'T'HH:mm",
    "yyyy-MM-dd HH:mm",
    "yyyy-MM-dd",
    "dd/MM/yyyy HH:mm",
    "dd/MM/yyyy",
  )
  for (pattern in patterns) {
    val parsed = runCatching {
      SimpleDateFormat(pattern, Locale.US).apply { isLenient = true }.parse(clean)?.time
    }.getOrNull()
    if (parsed != null) return parsed
  }
  return null
}
