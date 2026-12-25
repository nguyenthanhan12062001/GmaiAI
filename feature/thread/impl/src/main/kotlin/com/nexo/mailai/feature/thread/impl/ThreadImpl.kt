package com.nexo.mailai.feature.thread.impl

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.ReplyAll
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Unsubscribe
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexo.mailai.core.common.FollowUpState
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.MailAttachment
import com.nexo.mailai.core.model.SmartReplySuggestion
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadDetailScreen(
  accountId: String,
  threadId: String,
  onBack: () -> Unit,
  onReply: (to: String, subject: String, body: String, replyThreadId: String, inReplyTo: String?) -> Unit,
  onAskAi: (threadId: String, subject: String) -> Unit,
  onContactBrief: (contactEmail: String, contactName: String) -> Unit = { _, _ -> },
  onAskAiPrompt: ((String) -> Unit)? = null,
  showBackButton: Boolean = true,
  viewModel: ThreadViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  var previewAttachment by remember { mutableStateOf<Pair<MailAttachment, File>?>(null) }
  var showUnsubConfirm by remember { mutableStateOf(false) }

  LaunchedEffect(accountId, threadId) {
    viewModel.load(accountId, threadId)
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    containerColor = MaterialTheme.colorScheme.background,
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        navigationIcon = {
          if (showBackButton) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("thread_back_button")) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
            }
          }
        },
        title = {},
        actions = {
          IconButton(onClick = { viewModel.archive(onBack) }, modifier = Modifier.testTag("thread_archive_button")) {
            Icon(Icons.Filled.Archive, contentDescription = "Lưu trữ")
          }
          IconButton(onClick = { viewModel.trash(onBack) }, modifier = Modifier.testTag("thread_trash_button")) {
            Icon(Icons.Filled.DeleteOutline, contentDescription = "Chuyển vào Thùng rác")
          }
          IconButton(onClick = { viewModel.markUnread(onBack) }) {
            Icon(Icons.Filled.MarkEmailUnread, contentDescription = "Đánh dấu chưa đọc")
          }
          IconButton(onClick = viewModel::toggleStar) {
            val starred = state.thread?.isStarred == true
            Icon(
              imageVector = if (starred) Icons.Filled.Star else Icons.Outlined.StarOutline,
              contentDescription = "Gắn dấu sao",
              tint = if (starred) MailAiPalette.WarningAmber else MaterialTheme.colorScheme.onSurface,
            )
          }
        },
      )
    },
    bottomBar = {
      val lastMsg = state.thread?.messages?.lastOrNull()
      if (lastMsg != null) {
        Surface(
          color = MaterialTheme.colorScheme.surfaceContainer,
          tonalElevation = 2.dp,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.navigationBarsPadding()) {
            val replyChips = remember(state.aiSmartReplies, state.quickTemplates) {
              when {
                state.aiSmartReplies.isNotEmpty() -> state.aiSmartReplies
                state.quickTemplates.isNotEmpty() -> state.quickTemplates.take(4).map { SmartReplySuggestion(it.name, it.body) }
                else -> listOf(
                  SmartReplySuggestion("Đã nhận", "Cảm ơn bạn, mình đã nhận được thông tin."),
                  SmartReplySuggestion("Sẽ phản hồi sau", "Cảm ơn bạn đã gửi. Mình sẽ kiểm tra và phản hồi sớm nhất."),
                )
              }
            }
            Row(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
              if (state.isLoadingSmartReplies) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
              }
              replyChips.forEachIndexed { idx, tpl ->
                AssistChip(
                  onClick = {
                    onReply(
                      lastMsg.fromEmail,
                      if (lastMsg.subject.startsWith("Re:", true)) lastMsg.subject else "Re: ${lastMsg.subject}",
                      tpl.body,
                      threadId,
                      lastMsg.rfcMessageId,
                    )
                  },
                  leadingIcon = if (state.aiSmartReplies.isNotEmpty()) {
                    { Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp), tint = MailAiPalette.MintBadge) }
                  } else null,
                  label = { Text(tpl.label, maxLines = 1) },
                  modifier = Modifier.testTag("thread_smart_reply_$idx"),
                )
              }
            }
            Row(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            ) {
              OutlinedButton(
                onClick = {
                  onReply(
                    lastMsg.fromEmail,
                    if (lastMsg.subject.startsWith("Re:", true)) lastMsg.subject else "Re: ${lastMsg.subject}",
                    "",
                    threadId,
                    lastMsg.rfcMessageId,
                  )
                },
                modifier = Modifier.weight(1f).testTag("thread_reply_button"),
              ) {
                Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Trả lời", maxLines = 1)
              }
              OutlinedButton(
                onClick = {
                  val all = (listOf(lastMsg.fromEmail) + lastMsg.ccList).distinct().joinToString(", ")
                  onReply(
                    all,
                    if (lastMsg.subject.startsWith("Re:", true)) lastMsg.subject else "Re: ${lastMsg.subject}",
                    "",
                    threadId,
                    lastMsg.rfcMessageId,
                  )
                },
                modifier = Modifier.weight(1f),
              ) {
                Icon(Icons.AutoMirrored.Filled.ReplyAll, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Tất cả", maxLines = 1)
              }
              OutlinedButton(
                onClick = {
                  onReply(
                    "",
                    if (lastMsg.subject.startsWith("Fwd:", true)) lastMsg.subject else "Fwd: ${lastMsg.subject}",
                    "\n\n---------- Thư được chuyển tiếp ----------\nTừ: ${lastMsg.fromName} <${lastMsg.fromEmail}>\nTiêu đề: ${lastMsg.subject}\n\n${lastMsg.plainText}",
                    "",
                    null,
                  )
                },
                modifier = Modifier.weight(1f),
              ) {
                Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Chuyển", maxLines = 1)
              }
            }
          }
        }
      }
    },
  ) { innerPadding ->
    when {
      state.isLoading -> Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
      }
      state.errorMessage != null -> Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(24.dp),
      ) {
        Text(state.errorMessage.orEmpty(), color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = { viewModel.load(accountId, threadId) }) { Text("Thử lại") }
      }
      state.thread != null -> {
        val thread = state.thread!!
        LazyColumn(
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(horizontal = 16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          item {
            Text(
              text = thread.subject,
              style = MaterialTheme.typography.titleLarge,
              color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(10.dp))
            val lastSender = thread.messages.lastOrNull()
            Row(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
              AssistChip(
                onClick = viewModel::summarize,
                leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = { Text(if (state.summaryText == null) "Tóm tắt AI" else "Tóm tắt lại") },
                modifier = Modifier.testTag("thread_summarize_chip"),
              )
              AssistChip(
                onClick = { onAskAi(thread.threadId, thread.subject) },
                leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp), tint = MailAiPalette.MintBadge) },
                label = { Text("Hỏi AI về thư này") },
                modifier = Modifier.testTag("thread_ask_ai_chip"),
              )
              if (lastSender != null && lastSender.fromEmail.isNotBlank()) {
                AssistChip(
                  onClick = { onContactBrief(lastSender.fromEmail, lastSender.fromName) },
                  leadingIcon = { Icon(Icons.Filled.PersonSearch, contentDescription = null, modifier = Modifier.size(18.dp)) },
                  label = { Text("Tóm tắt liên hệ") },
                  modifier = Modifier.testTag("thread_contact_brief_chip"),
                )
              }
              if (state.followUpState == FollowUpState.AWAITING_REPLY && lastSender != null) {
                AssistChip(
                  onClick = {
                    onReply(
                      lastSender.toList.firstOrNull().orEmpty(),
                      if (thread.subject.startsWith("Re:", true)) thread.subject else "Re: ${thread.subject}",
                      "Chào bạn, mình xin phép nhắc nhẹ email trước đó. Khi thuận tiện bạn phản hồi giúp mình nhé. Cảm ơn bạn!",
                      thread.threadId,
                      lastSender.rfcMessageId,
                    )
                  },
                  leadingIcon = { Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp)) },
                  label = { Text("Nhắc nhẹ") },
                  modifier = Modifier.testTag("thread_followup_nudge_chip"),
                )
              }
            }
          }

          state.phishingAssessment?.let { assessment ->
            if (assessment.riskLevel != "safe" || assessment.reasons.isNotEmpty()) {
              item(key = "phishing_banner") {
                PhishingWarningBanner(
                  assessment = assessment,
                  isAnalyzing = state.isCheckingPhishing,
                  onAnalyzeDeep = viewModel::analyzePhishingDeep,
                  onAskAi = {
                    val prompt = "Hãy kiểm tra kỹ xem email \"${thread.subject}\" có dấu hiệu lừa đảo (phishing) hoặc rủi ro bảo mật nào không."
                    if (onAskAiPrompt != null) onAskAiPrompt(prompt) else onAskAi(thread.threadId, thread.subject)
                  },
                )
              }
            }
          }

          state.smartCard?.let { card ->
            if (card.type != "none") {
              item(key = "smart_card") {
                ThreadSmartCard(
                  card = card,
                  onCopyText = { label, value ->
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText(label, value))
                    scope.launch { snackbarHostState.showSnackbar("Đã sao chép $label: $value") }
                  },
                  onAddToCalendar = { c ->
                    val ok = openCalendarInsertIntent(context, thread.subject, c)
                    if (!ok) scope.launch { snackbarHostState.showSnackbar("Không mở được ứng dụng Lịch.") }
                  },
                  onRemindPayment = { c ->
                    val amt = listOf(c.amount, c.currency).filter { it.isNotBlank() }.joinToString(" ")
                    val prompt = "Đặt lời nhắc thanh toán hóa đơn \"${c.title.ifBlank { thread.subject }}\"${if (amt.isNotBlank()) " số tiền $amt" else ""}${if (c.dueDateIso.isNotBlank()) " trước ngày ${c.dueDateIso}" else ""}."
                    if (onAskAiPrompt != null) onAskAiPrompt(prompt) else onAskAi(thread.threadId, thread.subject)
                  },
                )
              }
            }
          }

          if (state.needsTranslation) {
            item(key = "inline_translate_bar") {
              InlineTranslateBar(
                isTranslating = state.isTranslating,
                isTranslated = !state.translatedBody.isNullOrBlank(),
                showTranslated = state.showTranslated,
                errorMessage = state.translateError,
                onTranslate = viewModel::translateLastMessage,
                onToggleOriginal = viewModel::toggleTranslatedView,
              )
            }
          }

          if (!thread.unsubscribeUrl.isNullOrBlank() || !thread.unsubscribeMailto.isNullOrBlank()) {
            item {
              Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                  Icon(Icons.Filled.Unsubscribe, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(Modifier.width(8.dp))
                  Text(
                    text = if (state.unsubscribed) "Đã gửi yêu cầu hủy đăng ký" else "Email bản tin — có thể hủy đăng ký nhanh",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                  )
                  if (!state.unsubscribed) {
                    TextButton(
                      onClick = {
                        val url = thread.unsubscribeUrl
                        if (thread.unsubscribePostOneClick && !url.isNullOrBlank()) {
                          viewModel.unsubscribeOneClick(url) { _, msg ->
                            scope.launch { snackbarHostState.showSnackbar(msg) }
                          }
                        } else {
                          showUnsubConfirm = true
                        }
                      },
                      enabled = !state.unsubscribing,
                      modifier = Modifier.testTag("thread_unsubscribe_button"),
                    ) {
                      Text(if (state.unsubscribing) "Đang hủy…" else "Hủy đăng ký")
                    }
                  }
                }
              }
            }
          }

          item {
            AnimatedVisibility(visible = state.isSummarizing || state.summaryText != null || state.summaryError != null) {
              Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Column(modifier = Modifier.padding(14.dp)) {
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MailAiPalette.MintBadge, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Tóm tắt AI", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                  }
                  Spacer(Modifier.height(6.dp))
                  when {
                    state.isSummarizing -> CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    state.summaryError != null -> Text(state.summaryError.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    else -> Text(state.summaryText.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                  }
                }
              }
            }
          }

          items(thread.messages, key = { it.messageId }) { msg ->
            val isLast = msg.messageId == thread.messages.lastOrNull()?.messageId
            MessageCard(
              message = msg,
              translatedOverrideText = if (isLast && state.showTranslated) state.translatedBody else null,
              downloadingAttachmentId = state.downloadingAttachmentId,
              onOpenAttachment = { att ->
                viewModel.downloadAttachment(
                  accountId = accountId,
                  att = att,
                  onReady = { bytes ->
                    val file = AttachmentFileHelper.writeToCache(context, att, bytes)
                    previewAttachment = att to file
                  },
                  onError = { err -> scope.launch { snackbarHostState.showSnackbar(err) } },
                )
              },
            )
          }
          item { Spacer(Modifier.height(24.dp)) }
        }
      }
    }
  }

  previewAttachment?.let { (att, file) ->
    AttachmentPreviewDialog(
      attachment = att,
      file = file,
      onSave = {
        AttachmentFileHelper.saveToDownloads(context, file, att.fileName, att.mimeType)
          .onSuccess { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
          .onFailure { err -> scope.launch { snackbarHostState.showSnackbar(err.localizedMessage ?: "Lỗi lưu tệp") } }
      },
      onShare = { AttachmentFileHelper.shareFile(context, file, att.mimeType) },
      onDismiss = { previewAttachment = null },
    )
  }

  if (showUnsubConfirm) {
    val thread = state.thread
    AlertDialog(
      onDismissRequest = { showUnsubConfirm = false },
      title = { Text("Hủy đăng ký nhận thư?") },
      text = { Text("MailAI sẽ mở liên kết hủy đăng ký từ người gửi này để bạn xác nhận.") },
      confirmButton = {
        TextButton(onClick = {
          showUnsubConfirm = false
          val target = thread?.unsubscribeUrl ?: thread?.unsubscribeMailto
          if (!target.isNullOrBlank()) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
          }
        }) { Text("Mở liên kết") }
      },
      dismissButton = {
        TextButton(onClick = { showUnsubConfirm = false }) { Text("Đóng") }
      },
    )
  }
}
