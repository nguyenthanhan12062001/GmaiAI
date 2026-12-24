package com.example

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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.designsystem.MailAiBottomBar
import com.nexo.mailai.core.designsystem.MailAiNavRail
import com.nexo.mailai.core.designsystem.MailAiTheme
import com.nexo.mailai.core.designsystem.MailAiTopPillBar
import com.nexo.mailai.core.designsystem.MainTab
import com.nexo.mailai.core.model.AppPreferences
import com.nexo.mailai.core.model.MailAccount
import com.nexo.mailai.core.model.MailFolder
import com.nexo.mailai.feature.assistant.impl.AssistantEffect
import com.nexo.mailai.feature.assistant.impl.AssistantUiEvent
import com.nexo.mailai.feature.assistant.impl.AssistantViewModel
import com.nexo.mailai.feature.assistant.impl.ChatHistoryDrawerContent
import com.nexo.mailai.feature.assistant.impl.ChatScreen
import com.nexo.mailai.feature.assistant.impl.ReminderScheduler
import com.nexo.mailai.feature.auth.api.AuthRepository
import com.nexo.mailai.feature.auth.api.AuthRoute
import com.nexo.mailai.feature.auth.impl.AccountSwitcherDialog
import com.nexo.mailai.feature.auth.impl.SignInScreen
import com.nexo.mailai.feature.compose.api.ComposeRoute
import com.nexo.mailai.feature.compose.impl.ComposeScreen
import com.nexo.mailai.feature.inbox.api.InboxRoute
import com.nexo.mailai.feature.inbox.impl.InboxEffect
import com.nexo.mailai.feature.inbox.impl.InboxScreen
import com.nexo.mailai.feature.inbox.impl.InboxUiEvent
import com.nexo.mailai.feature.inbox.impl.InboxViewModel
import com.nexo.mailai.feature.inbox.impl.MailDrawerContent
import com.nexo.mailai.feature.settings.api.AboutRoute
import com.nexo.mailai.feature.settings.api.AppBuildMeta
import com.nexo.mailai.feature.settings.api.SettingsRoute
import com.nexo.mailai.feature.settings.impl.AboutScreen
import com.nexo.mailai.feature.settings.impl.SettingsScreen
import com.nexo.mailai.feature.thread.api.ThreadDetailRoute
import com.nexo.mailai.feature.thread.impl.ThreadDetailScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AppRootViewModel @Inject constructor(
  val authRepo: AuthRepository,
  prefsSource: UserPreferencesDataSource,
  reminderScheduler: ReminderScheduler,
) : ViewModel() {
  init {
    viewModelScope.launch { reminderScheduler.rescheduleAllActive() }
  }

  val isAuthReady: StateFlow<Boolean> = authRepo.isReady
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
  val accounts: StateFlow<List<MailAccount>> = authRepo.accounts
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
  val activeAccount: StateFlow<MailAccount?> = authRepo.activeAccount
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
  val prefs: StateFlow<AppPreferences> = prefsSource.preferences
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppPreferences())

  fun switchAccount(accountId: String) {
    viewModelScope.launch { authRepo.switchAccount(accountId) }
  }

  fun signOutAccount(accountId: String) {
    viewModelScope.launch { authRepo.removeAccount(accountId) }
  }
}

@Composable
fun MailAiApp(
  pendingConversationId: String? = null,
  onConsumePendingConversation: () -> Unit = {},
  rootVm: AppRootViewModel = hiltViewModel(),
) {
  val prefs by rootVm.prefs.collectAsStateWithLifecycle()
  val isAuthReady by rootVm.isAuthReady.collectAsStateWithLifecycle()
  val accounts by rootVm.accounts.collectAsStateWithLifecycle()
  val activeAccount by rootVm.activeAccount.collectAsStateWithLifecycle()

  val buildMeta = remember {
    AppBuildMeta(
      appName = "MailAI",
      versionName = BuildConfig.VERSION_NAME,
      versionCode = BuildConfig.VERSION_CODE,
      channel = BuildConfig.BUILD_CHANNEL,
      packageName = BuildConfig.APPLICATION_ID,
    )
  }

  MailAiTheme(themeMode = prefs.themeMode) {
    val navController = rememberNavController()
    var addingAccountMode by remember { mutableStateOf(false) }
    var reLoginEmail by remember { mutableStateOf<String?>(null) }
    var pendingAskThread by remember { mutableStateOf<Pair<String, String>?>(null) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      if (!isAuthReady) {
        Box(modifier = Modifier.fillMaxSize())
        return@Surface
      }
      NavHost(
        navController = navController,
        startDestination = InboxRoute,
      ) {
        composable<AuthRoute> {
          SignInScreen(
            targetEmail = reLoginEmail,
            isAddingAccount = addingAccountMode,
            onCancelAdd = {
              addingAccountMode = false
              reLoginEmail = null
              navController.popBackStack()
            },
            onSignedIn = {
              addingAccountMode = false
              reLoginEmail = null
              if (!navController.popBackStack()) {
                navController.navigate(InboxRoute) {
                  popUpTo(AuthRoute) { inclusive = true }
                }
              }
            },
          )
        }

        composable<InboxRoute> {
          MainWorkspaceShell(
            accounts = accounts,
            activeAccount = activeAccount,
            onSwitchAccount = rootVm::switchAccount,
            onSignOutAccount = { id ->
              rootVm.signOutAccount(id)
            },
            onAddAccount = {
              addingAccountMode = accounts.isNotEmpty()
              reLoginEmail = null
              navController.navigate(AuthRoute)
            },
            onReLogin = { email ->
              addingAccountMode = false
              reLoginEmail = email
              navController.navigate(AuthRoute)
            },
            onOpenThread = { accountId, threadId ->
              navController.navigate(ThreadDetailRoute(accountId, threadId))
            },
            onOpenCompose = { accountId, to, subject, body, replyThreadId, inReplyTo ->
              navController.navigate(
                ComposeRoute(
                  accountId = accountId,
                  replyToThreadId = replyThreadId,
                  initialTo = to,
                  initialSubject = subject,
                  initialBody = body,
                  inReplyToHeader = inReplyTo,
                ),
              )
            },
            onOpenSettings = { navController.navigate(SettingsRoute) },
            onOpenAbout = { navController.navigate(AboutRoute) },
            pendingAskThread = pendingAskThread,
            onConsumePendingAskThread = { pendingAskThread = null },
            pendingConversationId = pendingConversationId,
            onConsumePendingConversation = onConsumePendingConversation,
          )
        }

        composable<ThreadDetailRoute> { entry ->
          val route = entry.toRoute<ThreadDetailRoute>()
          ThreadDetailScreen(
            accountId = route.accountId,
            threadId = route.threadId,
            onBack = { navController.popBackStack() },
            onReply = { to, subject, body, replyThreadId, inReplyTo ->
              navController.navigate(
                ComposeRoute(
                  accountId = route.accountId,
                  replyToThreadId = replyThreadId.ifBlank { null },
                  initialTo = to,
                  initialSubject = subject,
                  initialBody = body,
                  inReplyToHeader = inReplyTo,
                ),
              )
            },
            onAskAi = { tid, subj ->
              pendingAskThread = tid to subj
              navController.popBackStack()
            },
          )
        }

        composable<ComposeRoute> { entry ->
          val route = entry.toRoute<ComposeRoute>()
          ComposeScreen(
            accountId = route.accountId,
            initialTo = route.initialTo,
            initialSubject = route.initialSubject,
            initialBody = route.initialBody,
            replyToThreadId = route.replyToThreadId,
            inReplyToHeader = route.inReplyToHeader,
            onBack = { navController.popBackStack() },
            onSent = { navController.popBackStack() },
          )
        }

        composable<SettingsRoute> {
          SettingsScreen(
            onBack = { navController.popBackStack() },
            onAddAccount = {
              addingAccountMode = true
              reLoginEmail = null
              navController.navigate(AuthRoute)
            },
            onOpenAbout = { navController.navigate(AboutRoute) },
          )
        }

        composable<AboutRoute> {
          AboutScreen(
            meta = buildMeta,
            onBack = { navController.popBackStack() },
          )
        }
      }
    }
  }
}

@Composable
private fun MainWorkspaceShell(
  accounts: List<MailAccount>,
  activeAccount: MailAccount?,
  onSwitchAccount: (String) -> Unit,
  onSignOutAccount: (String) -> Unit,
  onAddAccount: () -> Unit,
  onReLogin: (String?) -> Unit,
  onOpenThread: (String, String) -> Unit,
  onOpenCompose: (String, String, String, String, String?, String?) -> Unit,
  onOpenSettings: () -> Unit,
  onOpenAbout: () -> Unit,
  pendingAskThread: Pair<String, String>? = null,
  onConsumePendingAskThread: () -> Unit = {},
  pendingConversationId: String? = null,
  onConsumePendingConversation: () -> Unit = {},
  inboxVm: InboxViewModel = hiltViewModel(),
  assistantVm: AssistantViewModel = hiltViewModel(),
) {
  val inboxState by inboxVm.uiState.collectAsStateWithLifecycle()
  val chatState by assistantVm.uiState.collectAsStateWithLifecycle()

  var selectedTab by remember {
    mutableStateOf(
      if (activeAccount == null || !pendingConversationId.isNullOrBlank()) MainTab.CHAT else MainTab.INBOX,
    )
  }
  var selectedPaneThread by remember { mutableStateOf<Pair<String, String>?>(null) }
  var showAccountDialog by remember { mutableStateOf(false) }

  val onSelectTab: (MainTab) -> Unit = { tab ->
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

  LaunchedEffect(pendingConversationId) {
    pendingConversationId?.takeIf { it.isNotBlank() }?.let { cid ->
      assistantVm.onEvent(AssistantUiEvent.SelectConversation(cid))
      selectedTab = MainTab.CHAT
      onConsumePendingConversation()
    }
  }

  val drawerState = rememberDrawerState(DrawerValue.Closed)
  val scope = rememberCoroutineScope()
  val snackbarHostState = remember { SnackbarHostState() }

  LaunchedEffect(inboxVm) {
    inboxVm.effects.collect { eff ->
      when (eff) {
        is InboxEffect.ShowMessage -> snackbarHostState.showSnackbar(eff.text)
        is InboxEffect.RequireReLogin -> onReLogin(eff.email)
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
            onSearchChange = { assistantVm.onEvent(AssistantUiEvent.UpdateDrawerSearch(it)) },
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
              InboxScreen(
                state = inboxState,
                onEvent = inboxVm::onEvent,
                onOpenThread = { accId, tid ->
                  if (isExpanded) selectedPaneThread = accId to tid else onOpenThread(accId, tid)
                },
                onOpenCompose = {
                  activeAccount?.accountId?.let { onOpenCompose(it, "", "", "", null, null) }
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
                    onOpenCompose(accId, to, subj, body, replyTid.ifBlank { null }, inReplyTo)
                  },
                  onAskAi = { threadId, subject ->
                    assistantVm.onEvent(AssistantUiEvent.OpenForThread(threadId, subject))
                    selectedTab = MainTab.CHAT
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
                onOpenCompose(accId, to, subj, body, null, null)
              },
              onRequestReLogin = { onReLogin(activeAccount?.email) },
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
}
