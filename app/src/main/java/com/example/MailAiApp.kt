package com.example

import android.content.Context
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.designsystem.MailAiTheme
import com.nexo.mailai.core.model.AppPreferences
import com.nexo.mailai.core.model.MailAccount
import com.nexo.mailai.feature.assistant.impl.ReminderScheduler
import com.nexo.mailai.feature.auth.api.AuthRepository
import com.nexo.mailai.feature.auth.api.AuthRoute
import com.nexo.mailai.feature.auth.impl.SignInScreen
import com.nexo.mailai.feature.compose.api.ComposeRoute
import com.nexo.mailai.feature.compose.impl.ComposeScreen
import com.nexo.mailai.feature.inbox.api.InboxRoute
import com.nexo.mailai.feature.settings.api.AboutRoute
import com.nexo.mailai.feature.settings.api.AppBuildMeta
import com.nexo.mailai.feature.settings.api.SettingsRoute
import com.nexo.mailai.feature.settings.impl.AboutScreen
import com.nexo.mailai.feature.settings.impl.SettingsScreen
import com.nexo.mailai.feature.thread.api.ThreadDetailRoute
import com.nexo.mailai.feature.thread.impl.ThreadDetailScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

private data class SyncScheduleKey(
  val enabled: Boolean,
  val intervalMinutes: Int,
  val wifiOnly: Boolean,
)

@HiltViewModel
class AppRootViewModel @Inject constructor(
  @ApplicationContext private val appContext: Context,
  val authRepo: AuthRepository,
  prefsSource: UserPreferencesDataSource,
  reminderScheduler: ReminderScheduler,
) : ViewModel() {
  init {
    viewModelScope.launch { reminderScheduler.rescheduleAllActive() }
    viewModelScope.launch {
      prefsSource.preferences
        .map { SyncScheduleKey(it.syncEnabled || it.dailyBriefingEnabled, it.syncIntervalMinutes, it.syncWifiOnly) }
        .distinctUntilChanged()
        .collect { key ->
          MailSyncScheduler.apply(appContext, key.enabled, key.intervalMinutes, key.wifiOnly)
        }
    }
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
  pendingOpenTab: String? = null,
  onConsumePendingOpenTab: () -> Unit = {},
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
    var pendingContactBrief by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingAiPrompt by remember { mutableStateOf<String?>(null) }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    Surface(
      modifier = Modifier
        .fillMaxSize()
        .pointerInput(Unit) {
          detectTapGestures(
            onTap = {
              focusManager.clearFocus(force = true)
              keyboardController?.hide()
            },
          )
        },
      color = MaterialTheme.colorScheme.background,
    ) {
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
            onOpenCompose = { accountId, to, subject, body, replyThreadId, inReplyTo, attachmentUris ->
              navController.navigate(
                ComposeRoute(
                  accountId = accountId,
                  replyToThreadId = replyThreadId,
                  initialTo = to,
                  initialSubject = subject,
                  initialBody = body,
                  inReplyToHeader = inReplyTo,
                  initialAttachmentUris = attachmentUris,
                ),
              )
            },
            onOpenSettings = { navController.navigate(SettingsRoute) },
            onOpenAbout = { navController.navigate(AboutRoute) },
            pendingAskThread = pendingAskThread,
            onConsumePendingAskThread = { pendingAskThread = null },
            pendingContactBrief = pendingContactBrief,
            onConsumePendingContactBrief = { pendingContactBrief = null },
            pendingAiPrompt = pendingAiPrompt,
            onConsumePendingAiPrompt = { pendingAiPrompt = null },
            pendingConversationId = pendingConversationId,
            onConsumePendingConversation = onConsumePendingConversation,
            pendingOpenTab = pendingOpenTab,
            onConsumePendingOpenTab = onConsumePendingOpenTab,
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
            onContactBrief = { email, name ->
              pendingContactBrief = email to name
              navController.popBackStack()
            },
            onAskAiPrompt = { prompt ->
              pendingAiPrompt = prompt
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
            initialAttachmentUris = route.initialAttachmentUris,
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
            versionName = buildMeta.versionName,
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
