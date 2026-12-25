package com.nexo.mailai.feature.assistant.impl

import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.model.ChatMessage
import com.nexo.mailai.core.model.MessageRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Pure-Kotlin contextual follow-up chip generator (2.6). */
object FollowUpSuggester {
  fun suggest(msg: ChatMessage?, hasGmail: Boolean): List<String> {
    if (msg == null || msg.role != MessageRole.ASSISTANT || msg.isStreaming || msg.isSystemNotice) {
      return emptyList()
    }
    val lower = msg.content.lowercase()
    val out = linkedSetOf<String>()
    if (msg.citations.isNotEmpty() && hasGmail) {
      out += "Tạo bản nháp trả lời"
      out += "Đặt lời nhắc theo dõi"
      if (msg.citations.size > 1) out += "Lưu trữ các thư này"
    }
    if (msg.artifacts.any { it.kind == "draft" && !it.isSent }) {
      out += "Viết ngắn gọn hơn"
      out += "Dịch sang tiếng Anh"
    }
    if (msg.webSources.isNotEmpty()) {
      out += "Đối chiếu thêm nguồn mới"
      out += "Tóm tắt thành 3 ý chính"
    }
    if (lower.contains("hóa đơn") || lower.contains("thanh toán") || lower.contains("invoice")) {
      out += "Kiểm tra hạn thanh toán"
    }
    if (lower.contains("họp") || lower.contains("lịch") || lower.contains("deadline")) {
      out += "Nhắc tôi trước hạn chót"
    }
    if (out.isEmpty()) {
      out += if (hasGmail) "Tìm email liên quan" else "Giải thích ngắn gọn hơn"
      out += "Lập danh sách việc cần làm"
    }
    return out.take(3)
  }
}

internal data class WatchdogOutcome(
  val error: Throwable? = null,
  val timedOut: Boolean = false,
)

/**
 * Isolates turn work in a child coroutine so a stall watchdog timeout cancels ONLY the stalled
 * work without cancelling the caller coroutine (allowing error cards & interrupted state to persist).
 */
internal suspend fun executeWithStallWatchdog(
  watchdogScope: CoroutineScope,
  timeoutMs: Long,
  noticeMs: Long,
  pollIntervalMs: Long = 2_000L,
  nowMs: () -> Long = { System.currentTimeMillis() },
  isPaused: () -> Boolean,
  lastActivityMs: () -> Long,
  resetActivityMs: () -> Unit,
  onNotice: (idleMs: Long) -> Unit,
  timeoutErrorFactory: () -> Throwable,
  block: suspend () -> Unit,
): WatchdogOutcome {
  val timedOut = AtomicBoolean(false)
  val capturedError = AtomicReference<Throwable?>(null)
  val workJob = AtomicReference<Job?>(null)

  val watchdog = watchdogScope.launch {
    while (isActive) {
      delay(pollIntervalMs)
      if (isPaused()) {
        resetActivityMs()
        continue
      }
      val idle = nowMs() - lastActivityMs()
      if (idle >= timeoutMs) {
        timedOut.set(true)
        capturedError.set(timeoutErrorFactory())
        workJob.get()?.cancel()
        break
      } else if (idle >= noticeMs) {
        onNotice(idle)
      }
    }
  }

  try {
    coroutineScope {
      workJob.set(
        launch {
          block()
        },
      )
    }
  } catch (e: CancellationException) {
    if (!timedOut.get() || !currentCoroutineContext().isActive) throw e
    if (capturedError.get() == null) capturedError.set(timeoutErrorFactory())
  } catch (t: Throwable) {
    capturedError.set(t)
  } finally {
    watchdog.cancel()
  }
  return WatchdogOutcome(error = capturedError.get(), timedOut = timedOut.get())
}

internal data class ContinuationPlan(
  val assistantPartialText: String?,
  val nudgeUserPrompt: String,
  val disableThinking: Boolean = true,
)

internal object TurnResponseRecovery {
  const val MAX_CONTINUATIONS = 2

  fun nextContinuation(
    roundText: String,
    roundReasoning: String,
    roundTruncated: Boolean,
    hasPriorToolsOrToolResult: Boolean,
    continuationsUsed: Int,
    maxContinuations: Int = MAX_CONTINUATIONS,
  ): ContinuationPlan? {
    if (continuationsUsed >= maxContinuations) return null
    if (roundText.isBlank()) {
      val prompt = when {
        roundReasoning.isNotBlank() -> {
          val tail = roundReasoning.trim().takeLast(1_400)
          "Bạn đã suy luận xong (hoặc vừa chạm giới hạn token suy nghĩ) nhưng chưa xuất câu trả lời cuối cùng cho người dùng. Không cần suy luận lại từ đầu — hãy dựa trên mạch suy nghĩ ngay dưới đây để viết thẳng câu trả lời hoàn chỉnh, rõ ràng ngay:\n\n[Mạch suy nghĩ trước đó]\n$tail"
        }
        hasPriorToolsOrToolResult ->
          "Hãy trả lời ngắn gọn kết quả hoặc tóm tắt các bước vừa thực hiện cho người dùng."
        else ->
          "Bạn chưa trả lời nội dung nào. Hãy đưa ra câu trả lời trực tiếp, ngắn gọn cho yêu cầu trên ngay bây giờ."
      }
      return ContinuationPlan(
        assistantPartialText = null,
        nudgeUserPrompt = prompt,
        disableThinking = true,
      )
    }
    if (roundTruncated) {
      return ContinuationPlan(
        assistantPartialText = roundText,
        nudgeUserPrompt = "Câu trả lời vừa bị cắt ngang do đạt giới hạn độ dài token. Hãy viết TIẾP NỐI ngay lập tức từ điểm đang dừng, không lặp lại phần đã viết ở trên.",
        disableThinking = true,
      )
    }
    return null
  }

  fun emptyCompletionError(reasoningChars: Int): AppError.Unknown = AppError.Unknown(
    if (reasoningChars > 0) {
      "Mô hình đã suy luận ($reasoningChars ký tự) nhưng hết giới hạn token hoặc dừng trước khi xuất câu trả lời cuối cùng. Bạn có thể bấm \"Thử lại\" hoặc chuyển sang Gemini / chọn mô hình khác."
    } else {
      "Mô hình đã kết thúc phản hồi nhưng không trả về nội dung nào. Vui lòng bấm \"Thử lại\" hoặc đổi mô hình khác."
    },
  )
}
