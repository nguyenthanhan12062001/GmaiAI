package com.example

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexo.mailai.core.designsystem.MailAiBottomBar
import com.nexo.mailai.core.designsystem.MailAiNavRail
import com.nexo.mailai.core.designsystem.MailAiTopPillBar
import com.nexo.mailai.core.designsystem.MainTab
import com.nexo.mailai.core.model.MailAccount
import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.feature.assistant.impl.AssistantEffect
import com.nexo.mailai.feature.assistant.impl.AssistantUiEvent
import com.nexo.mailai.feature.assistant.impl.AssistantViewModel
import com.nexo.mailai.feature.assistant.impl.ChatHistoryDrawerContent
import com.nexo.mailai.feature.assistant.impl.ChatScreen
import com.nexo.mailai.feature.auth.impl.AccountSwitcherDialog
import com.nexo.mailai.feature.inbox.impl.InboxAiHubEffect
import com.nexo.mailai.feature.inbox.impl.InboxAiHubEvent
import com.nexo.mailai.feature.inbox.impl.InboxAiHubViewModel
import com.nexo.mailai.feature.inbox.impl.InboxAiSheetsHost
import com.nexo.mailai.feature.inbox.impl.InboxAiToolsStrip
import com.nexo.mailai.feature.inbox.impl.InboxEffect
import com.nexo.mailai.feature.inbox.impl.InboxScreen
import com.nexo.mailai.feature.inbox.impl.InboxUiEvent
import com.nexo.mailai.feature.inbox.impl.InboxViewModel
import com.nexo.mailai.feature.inbox.impl.MailDrawerContent
import com.nexo.mailai.feature.thread.impl.ThreadDetailScreen
import kotlinx.coroutines.launch

@Composable
internal fun MainWorkspaceShell(
  accounts: List<MailAccount>,
  activeAccount: MailAccount?,
  onSwitchAccount: (String) -> Unit,
  onSignOutAccount: (String) -> Unit,
  onAddAccount: () -> Unit,
  onReLogin: (String?) -> Unit,
  onOpenThread: (String, String) -> Unit,
  onOpenCompose: (String, String, String, String, String?, String?, List<String>) -> Unit,
  onOpenSettings: () -> Unit,
  onOpenAbout: () -> Unit,
  pendingAskThread: Pair<String, String>? = null,
  onConsumePendingAskThread: () -> Unit = {},
  pendingContactBrief: Pair<String, String>? = null,
  onConsumePendingContactBrief: () -> Unit = {},
  pendingAiPrompt: String? = null,
  onConsumePendingAiPrompt: () -> Unit = {},
  pendingConversationId: String? = null,
  onConsumePendingConversation: () -> Unit = {},
  pendingOpenTab: String? = null,
  onConsumePendingOpenTab: () -> Unit = {},
  inboxVm: InboxViewModel = hiltViewModel(),
  inboxAiHubVm: InboxAiHubViewModel = hiltViewModel(),
  assistantVm: AssistantViewModel = hiltViewModel(),
) {
  val inboxState by inboxVm.uiState.collectAsStateWithLifecycle()
  val inboxAiState by inboxAiHubVm.uiState.collectAsStateWithLifecycle()
  val chatState by assistantVm.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current

  var selectedTab by remember {
    mutableStateOf(
      if (activeAccount == null || !pendingConversationId.isNullOrBlank() || pendingOpenTab == MailAiWidgetProvider.TAB_CHAT) {
        MainTab.CHAT
      } else {
        MainTab.INBOX
      },
    )
  }
  var selectedPaneThread by remember { mutableStateOf<Pair<String, String>?>(null) }
  var showAccountDialog by remember { mutableStateOf(false) }

  val rootFocusManager = LocalFocusManager.current
  val rootKeyboardController = LocalSoftwareKeyboardController.current

  val onSelectTab: (MainTab) -> Unit = { tab ->
    rootFocusManager.clearFocus(force = true)
    rootKeyboardController?.hide()
    selectedTab = tab
    if (tab == MainTab.INBOX) {
      if (inboxState.selectedFolder != MailFolder.ALL_INBOXES || inboxState.searchQuery.isNotBlank()) {
        inboxVm.onEvent(InboxUiEvent.SelectFolder(MailFolder.ALL_INBOXES))
      }
      selectedPaneThread = null
    }
  }

  LaunchedEffect(pendingAskThread) {
    pendingAskThread?.let { (tid, subj) ->
      assistantVm.onEvent(AssistantUiEvent.OpenForThread(tid, subj))
      selectedTab = MainTab.CHAT
      onConsumePendingAskThread()
    }
  }

  LaunchedEffect(pendingContactBrief) {
    pendingContactBrief?.let { (email, name) ->
      selectedTab = MainTab.CHAT
      assistantVm.onEvent(
        AssistantUiEvent.SendPromptDirectly("Hãy tóm tắt hồ sơ liên hệ và các trao đổi gần đây với $name <$email>."),
      )
      onConsumePendingContactBrief()
    }
  }

  LaunchedEffect(pendingAiPrompt) {
    pendingAiPrompt?.takeIf { it.isNotBlank() }?.let { prompt ->
      selectedTab = MainTab.CHAT
      assistantVm.onEvent(AssistantUiEvent.SendPromptDirectly(prompt))
      onConsumePendingAiPrompt()
    }
  }

  LaunchedEffect(pendingConversationId) {
    pendingConversationId?.takeIf { it.isNotBlank() }?.let { cid ->
      assistantVm.onEvent(AssistantUiEvent.SelectConversation(cid))
      selectedTab = MainTab.CHAT
      onConsumePendingConversation()
    }
  }

  LaunchedEffect(pendingOpenTab) {
    if (pendingOpenTab == MailAiWidgetProvider.TAB_CHAT) {
      selectedTab = MainTab.CHAT
      onConsumePendingOpenTab()
    }
  }

  val drawerState = rememberDrawerState(DrawerValue.Closed)
  val scope = rememberCoroutineScope()
  val snackbarHostState = remember { SnackbarHostState() }

  LaunchedEffect(inboxVm) {
    inboxVm.effects.collect { eff ->
      when (eff) {
        is InboxEffect.ShowMessage -> snackbarHostState.showSnackbar(eff.text)
        is InboxEffect.ShowUndo -> {
          val res = snackbarHostState.showSnackbar(
            message = eff.text,
            actionLabel = "Hoàn tác",
            duration = SnackbarDuration.Long,
          )
          if (res == SnackbarResult.ActionPerformed) {
            inboxVm.onEvent(InboxUiEvent.UndoAction(eff.undoToken))
          }
        }
        is InboxEffect.RequireReLogin -> onReLogin(eff.email)
      }
    }
  }
  LaunchedEffect(inboxAiHubVm) {
    inboxAiHubVm.effects.collect { eff ->
      when (eff) {
        is InboxAiHubEffect.ShowMessage -> snackbarHostState.showSnackbar(eff.text)
        is InboxAiHubEffect.OpenCompose -> onOpenCompose(eff.accountId, eff.to, eff.subject, eff.body, eff.replyThreadId, null, emptyList())
        is InboxAiHubEffect.AskAiPrompt -> {
          selectedTab = MainTab.CHAT
          assistantVm.onEvent(AssistantUiEvent.SendPromptDirectly(eff.prompt))
        }
        is InboxAiHubEffect.OpenExternalUrl -> {
          val ok = runCatching {
            val uri = Uri.parse(eff.url)
            val scheme = uri.scheme?.lowercase()
            require(scheme == "https" || scheme == "http" || scheme == "mailto")
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
          }.isSuccess
          if (!ok) snackbarHostState.showSnackbar("Không thể mở liên kết hủy đăng ký này.")
        }
      }
    }
  }
  LaunchedEffect(assistantVm) {
    assistantVm.effects.collect { eff ->
      when (eff) {
        is AssistantEffect.Snackbar -> snackbarHostState.showSnackbar(eff.message)
        AssistantEffect.RequestReLogin -> onReLogin(activeAccount?.email)
      }
    }
  }

  ModalNavigationDrawer(
    drawerState = drawerState,
    drawerContent = {
      if (selectedTab == MainTab.INBOX) {
        MailDrawerContent(
          state = inboxState,
          onSelectFolder = { folder, labelId, labelName ->
            inboxVm.onEvent(InboxUiEvent.SelectFolder(folder, labelId, labelName))
          },
          onCreateLabel = { name -> inboxVm.onEvent(InboxUiEvent.CreateLabel(name)) },
          onOpenSettings = onOpenSettings,
          onOpenAbout = onOpenAbout,
          onClose = { scope.launch { drawerState.close() } },
        )
      } else {
        ModalDrawerSheet(
          drawerContainerColor = MaterialTheme.colorScheme.surfaceContainer,
          modifier = Modifier.width(304.dp),
        ) {
          ChatHistoryDrawerContent(
            conversations = chatState.conversations,
            activeConversationId = chatState.activeConversation?.id,
            searchQuery = chatState.drawerSearchQuery,
            contentMatchIds = chatState.drawerContentMatchIds,
            filterChip = chatState.drawerFilterChip,
            selectedFolder = chatState.drawerSelectedFolder,
            folders = chatState.folders,
            reminderConversationIds = chatState.reminderConversationIds,
            onSearchChange = { assistantVm.onEvent(AssistantUiEvent.UpdateDrawerSearch(it)) },
            onFilterChipChange = { assistantVm.onEvent(AssistantUiEvent.SetDrawerFilterChip(it)) },
            onSelectFolder = { assistantVm.onEvent(AssistantUiEvent.SetDrawerFolder(it)) },
            onMoveToFolder = { id, folder -> assistantVm.onEvent(AssistantUiEvent.MoveConversationToFolder(id, folder)) },
            onCreateFolder = { assistantVm.onEvent(AssistantUiEvent.CreateFolder(it)) },
            onNewChat = {
              assistantVm.onEvent(AssistantUiEvent.NewConversation)
              scope.launch { drawerState.close() }
            },
            onSelectChat = { id ->
              assistantVm.onEvent(AssistantUiEvent.SelectConversation(id))
              scope.launch { drawerState.close() }
            },
            onRenameChat = { id, t -> assistantVm.onEvent(AssistantUiEvent.RenameConversation(id, t)) },
            onTogglePin = { id, p -> assistantVm.onEvent(AssistantUiEvent.TogglePinConversation(id, p)) },
            onDeleteChat = { id -> assistantVm.onEvent(AssistantUiEvent.DeleteConversation(id)) },
            onOpenSettings = {
              scope.launch { drawerState.close() }
              onOpenSettings()
            },
          )
        }
      }
    },
  ) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      val isExpanded = maxWidth >= 840.dp

      Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
          if (!isExpanded) {
            MailAiBottomBar(selectedTab = selectedTab, onSelectTab = onSelectTab)
          }
        },
      ) { innerPadding ->
        Row(
          modifier = Modifier
            .fillMaxSize()
            .padding(bottom = innerPadding.calculateBottomPadding()),
        ) {
          if (isExpanded) {
            MailAiNavRail(
              selectedTab = selectedTab,
              onSelectTab = onSelectTab,
              onMenuClick = { scope.launch { drawerState.open() } },
            )
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          }

          if (selectedTab == MainTab.INBOX) {
            Column(modifier = Modifier.weight(if (isExpanded && selectedPaneThread != null) 0.45f else 1f)) {
              MailAiTopPillBar(
                query = inboxState.searchQuery,
                placeholder = "Tìm kiếm trong thư",
                activeAccount = activeAccount,
                onQueryChange = { inboxVm.onEvent(InboxUiEvent.SearchChanged(it)) },
                onMenuClick = { scope.launch { drawerState.open() } },
                onAvatarClick = { showAccountDialog = true },
              )
              if (activeAccount != null && inboxState.searchQuery.isBlank() && !inboxState.isSelectionMode) {
                InboxAiToolsStrip(
                  onOpenSheet = { sheet -> inboxAiHubVm.onEvent(InboxAiHubEvent.OpenSheet(sheet)) },
                )
              }
              InboxScreen(
                state = inboxState,
                onEvent = inboxVm::onEvent,
                onOpenThread = { accId, tid ->
                  if (isExpanded) selectedPaneThread = accId to tid else onOpenThread(accId, tid)
                },
                onOpenCompose = {
                  activeAccount?.accountId?.let { onOpenCompose(it, "", "", "", null, null, emptyList()) }
                },
                onReLogin = onReLogin,
              )
            }
            if (isExpanded && selectedPaneThread != null) {
              VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
              Box(modifier = Modifier.weight(0.55f)) {
                val (accId, tid) = selectedPaneThread!!
                ThreadDetailScreen(
                  accountId = accId,
                  threadId = tid,
                  showBackButton = false,
                  onBack = { selectedPaneThread = null },
                  onReply = { to, subj, body, replyTid, inReplyTo ->
                    onOpenCompose(accId, to, subj, body, replyTid.ifBlank { null }, inReplyTo, emptyList())
                  },
                  onAskAi = { threadId, subject ->
                    assistantVm.onEvent(AssistantUiEvent.OpenForThread(threadId, subject))
                    selectedTab = MainTab.CHAT
                  },
                  onContactBrief = { email, name ->
                    selectedTab = MainTab.CHAT
                    assistantVm.onEvent(
                      AssistantUiEvent.SendPromptDirectly("Hãy tóm tắt hồ sơ liên hệ và các trao đổi gần đây với $name <$email>."),
                    )
                  },
                  onAskAiPrompt = { prompt ->
                    selectedTab = MainTab.CHAT
                    assistantVm.onEvent(AssistantUiEvent.SendPromptDirectly(prompt))
                  },
                )
              }
            }
          } else {
            ChatScreen(
              state = chatState,
              onEvent = assistantVm::onEvent,
              onMenuClick = { scope.launch { drawerState.open() } },
              onAvatarClick = { showAccountDialog = true },
              onOpenThread = { accId, tid ->
                selectedTab = MainTab.INBOX
                if (isExpanded) selectedPaneThread = accId to tid else onOpenThread(accId, tid)
              },
              onOpenCompose = { accId, to, subj, body ->
                onOpenCompose(accId, to, subj, body, null, null, emptyList())
              },
              onAttachFileToCompose = { accId, uri, fileName ->
                onOpenCompose(accId, "", "Gửi tệp: $fileName", "", null, null, listOf(uri))
              },
              onRequestReLogin = { onReLogin(activeAccount?.email) },
              onAiRewriteInline = assistantVm::rewriteInlineDraft,
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }
  }

  if (showAccountDialog) {
    AccountSwitcherDialog(
      accounts = accounts,
      activeAccount = activeAccount,
      onSelectAccount = onSwitchAccount,
      onAddAccount = onAddAccount,
      onSignOutAccount = onSignOutAccount,
      onOpenSettings = onOpenSettings,
      onDismiss = { showAccountDialog = false },
    )
  }

  if (activeAccount != null) {
    InboxAiSheetsHost(
      state = inboxAiState,
      onEvent = inboxAiHubVm::onEvent,
      onOpenThread = { tid ->
        if (isExpandedOrDefault(selectedPaneThread, activeAccount.accountId, tid) { selectedPaneThread = it }) {
          Unit
        } else {
          onOpenThread(activeAccount.accountId, tid)
        }
      },
    )
  }
}

private fun isExpandedOrDefault(
  current: Pair<String, String>?,
  accountId: String,
  threadId: String,
  onSelect: (Pair<String, String>) -> Unit,
): Boolean {
  if (current != null) {
    onSelect(accountId to threadId)
    return true
  }
  return false
}
