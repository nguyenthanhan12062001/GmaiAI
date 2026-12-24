package com.nexo.mailai.feature.auth.impl

import android.app.Activity
import android.content.IntentSender
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nexo.mailai.core.designsystem.AccountAvatar
import com.nexo.mailai.core.designsystem.MailAiPalette
import com.nexo.mailai.core.model.MailAccount
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AuthUiState(
  val isLoading: Boolean = false,
  val errorMessage: String? = null,
)

sealed interface AuthUiEvent {
  data class SignInClicked(val targetEmail: String? = null) : AuthUiEvent
  data class ConsentResult(val ok: Boolean, val intent: android.content.Intent?) : AuthUiEvent
  data object DismissError : AuthUiEvent
}

sealed interface AuthEffect {
  data class LaunchConsent(val intentSender: IntentSender) : AuthEffect
  data class SignedIn(val account: MailAccount) : AuthEffect
}

@HiltViewModel
class AuthViewModel @Inject constructor(
  private val authRepo: GoogleAuthRepositoryImpl,
) : ViewModel() {

  private val _uiState = MutableStateFlow(AuthUiState())
  val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

  private val _effects = Channel<AuthEffect>(Channel.BUFFERED)
  val effects = _effects.receiveAsFlow()

  private var pendingEmail: String? = null

  fun onEvent(event: AuthUiEvent) {
    when (event) {
      is AuthUiEvent.SignInClicked -> {
        pendingEmail = event.targetEmail
        viewModelScope.launch {
          _uiState.update { it.copy(isLoading = true, errorMessage = null) }
          authRepo.authorizeAccount(event.targetEmail)
            .onSuccess { outcome ->
              when (outcome) {
                is AuthRequestOutcome.Authorized -> {
                  _uiState.update { it.copy(isLoading = false) }
                  _effects.send(AuthEffect.SignedIn(outcome.account))
                }
                is AuthRequestOutcome.ResolutionRequired -> {
                  _uiState.update { it.copy(isLoading = false) }
                  _effects.send(AuthEffect.LaunchConsent(outcome.intentSender))
                }
              }
            }
            .onFailure { e ->
              _uiState.update {
                it.copy(
                  isLoading = false,
                  errorMessage = e.localizedMessage ?: "Không thể kết nối Google OAuth. Vui lòng thử lại.",
                )
              }
            }
        }
      }
      is AuthUiEvent.ConsentResult -> {
        if (!event.ok) {
          _uiState.update { it.copy(isLoading = false, errorMessage = "Bạn đã hủy cấp quyền truy cập Gmail.") }
          return
        }
        viewModelScope.launch {
          _uiState.update { it.copy(isLoading = true, errorMessage = null) }
          val tokenRes = authRepo.extractTokenFromIntent(event.intent)
          tokenRes.fold(
            onSuccess = { token ->
              runCatching { authRepo.fetchProfileAndSave(token, pendingEmail) }
                .onSuccess { account ->
                  _uiState.update { it.copy(isLoading = false) }
                  _effects.send(AuthEffect.SignedIn(account))
                }
                .onFailure { e ->
                  _uiState.update { it.copy(isLoading = false, errorMessage = e.localizedMessage ?: "Không thể tải hồ sơ Google.") }
                }
            },
            onFailure = { e ->
              _uiState.update { it.copy(isLoading = false, errorMessage = e.localizedMessage ?: "Không nhận được quyền truy cập Gmail.") }
            },
          )
        }
      }
      AuthUiEvent.DismissError -> _uiState.update { it.copy(errorMessage = null) }
    }
  }
}

@Composable
fun SignInScreen(
  onSignedIn: () -> Unit,
  targetEmail: String? = null,
  isAddingAccount: Boolean = false,
  onCancelAdd: (() -> Unit)? = null,
  viewModel: AuthViewModel = hiltViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val launcher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.StartIntentSenderForResult(),
  ) { result ->
    viewModel.onEvent(
      AuthUiEvent.ConsentResult(
        ok = result.resultCode == Activity.RESULT_OK,
        intent = result.data,
      ),
    )
  }

  LaunchedEffect(Unit) {
    viewModel.effects.collect { effect ->
      when (effect) {
        is AuthEffect.LaunchConsent -> launcher.launch(IntentSenderRequest.Builder(effect.intentSender).build())
        is AuthEffect.SignedIn -> onSignedIn()
      }
    }
  }

  Box(
    contentAlignment = Alignment.Center,
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .statusBarsPadding()
      .navigationBarsPadding()
      .padding(24.dp),
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
      modifier = Modifier.widthIn(max = 420.dp),
    ) {
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
          .size(88.dp)
          .clip(RoundedCornerShape(26.dp))
          .background(MailAiPalette.SlateIndigo),
      ) {
        Icon(
          imageVector = Icons.Filled.Mail,
          contentDescription = "MailAI",
          tint = MailAiPalette.SlateIndigoOn,
          modifier = Modifier.size(44.dp),
        )
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(10.dp)
            .size(24.dp)
            .clip(CircleShape)
            .background(MailAiPalette.MintBadge),
        ) {
          Icon(
            imageVector = Icons.Filled.AutoAwesome,
            contentDescription = null,
            tint = MailAiPalette.MintBadgeText,
            modifier = Modifier.size(14.dp),
          )
        }
      }

      Spacer(Modifier.height(24.dp))
      Text(
        text = if (isAddingAccount) "Thêm tài khoản Gmail" else "MailAI",
        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onBackground,
      )
      Spacer(Modifier.height(8.dp))
      Text(
        text = "Gmail Client đa tài khoản tích hợp Trợ lý AI.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )

      Spacer(Modifier.height(24.dp))
      Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          verticalAlignment = Alignment.Top,
          modifier = Modifier.padding(16.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.Lock,
            contentDescription = null,
            tint = MailAiPalette.MintBadge,
            modifier = Modifier.size(20.dp),
          )
          Spacer(Modifier.width(12.dp))
          Text(
            text = "Chỉ xin quyền đọc, soạn và chuyển vào Thùng rác (gmail.modify). Không bao giờ xin quyền xóa vĩnh viễn. Dữ liệu thư lưu cục bộ theo từng tài khoản.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      if (state.errorMessage != null) {
        Spacer(Modifier.height(16.dp))
        Surface(
          color = MaterialTheme.colorScheme.errorContainer,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = state.errorMessage.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(14.dp),
          )
        }
      }

      Spacer(Modifier.height(28.dp))
      Button(
        onClick = { viewModel.onEvent(AuthUiEvent.SignInClicked(targetEmail)) },
        enabled = !state.isLoading,
        colors = ButtonDefaults.buttonColors(
          containerColor = MaterialTheme.colorScheme.primaryContainer,
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier
          .fillMaxWidth()
          .height(52.dp)
          .testTag("google_sign_in_button"),
      ) {
        if (state.isLoading) {
          CircularProgressIndicator(
            strokeWidth = 2.dp,
            modifier = Modifier.size(20.dp),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
          )
        } else {
          Text(
            text = if (targetEmail != null) "Đăng nhập lại $targetEmail" else "Đăng nhập với Google",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          )
        }
      }

      if (onCancelAdd != null) {
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onCancelAdd) {
          Text("Quay lại")
        }
      }
    }
  }
}

/** Multi-account switcher dialog triggered by tapping the avatar inside the Top Pill Bar. */
@Composable
fun AccountSwitcherDialog(
  accounts: List<MailAccount>,
  activeAccount: MailAccount?,
  onSelectAccount: (String) -> Unit,
  onAddAccount: () -> Unit,
  onSignOutAccount: (String) -> Unit,
  onOpenSettings: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    title = {
      Text("Tài khoản Gmail", style = MaterialTheme.typography.titleMedium)
    },
    text = {
      Column(modifier = Modifier.fillMaxWidth()) {
        if (accounts.isEmpty()) {
          Text(
            text = "Đang dùng chế độ không cần đăng nhập. Hội thoại AI và ghi nhớ sẽ tự động chuyển sang tài khoản Google khi bạn đăng nhập.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          accounts.forEach { acc ->
            val isCurrent = acc.accountId == activeAccount?.accountId
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(
                  if (isCurrent) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                  else androidx.compose.ui.graphics.Color.Transparent,
                )
                .clickable {
                  onSelectAccount(acc.accountId)
                  onDismiss()
                }
                .padding(horizontal = 10.dp, vertical = 10.dp)
                .testTag("account_item_${acc.accountId}"),
            ) {
              AccountAvatar(account = acc, size = 38.dp)
              Spacer(Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = acc.displayName,
                  style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = acc.email,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              if (isCurrent) {
                Icon(
                  imageVector = Icons.Filled.CheckCircle,
                  contentDescription = "Đang dùng",
                  tint = MailAiPalette.MintBadge,
                  modifier = Modifier.size(20.dp),
                )
              }
            }
          }
        }
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(8.dp))
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable {
              onDismiss()
              onAddAccount()
            }
            .padding(horizontal = 10.dp, vertical = 12.dp)
            .testTag("account_add_button"),
        ) {
          Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(20.dp))
          Spacer(Modifier.width(12.dp))
          Text(
            text = if (accounts.isEmpty()) "Đăng nhập tài khoản Google" else "Thêm tài khoản Google khác",
            style = MaterialTheme.typography.bodyMedium,
          )
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable {
              onDismiss()
              onOpenSettings()
            }
            .padding(horizontal = 10.dp, vertical = 12.dp),
        ) {
          Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(20.dp))
          Spacer(Modifier.width(12.dp))
          Text("Cài đặt tài khoản & AI", style = MaterialTheme.typography.bodyMedium)
        }
        if (activeAccount != null) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .clickable {
                onSignOutAccount(activeAccount.accountId)
                onDismiss()
              }
              .padding(horizontal = 10.dp, vertical = 12.dp),
          ) {
            Icon(
              Icons.Filled.Logout,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
              "Đăng xuất ${activeAccount.email}",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.error,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) { Text("Đóng") }
    },
  )
}
