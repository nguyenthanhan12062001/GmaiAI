package com.nexo.mailai.feature.auth.impl

import android.accounts.Account
import android.content.Context
import android.content.IntentSender
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.nexo.mailai.core.common.AppDispatchers
import com.nexo.mailai.core.common.AppError
import com.nexo.mailai.core.common.GUEST_ACCOUNT_ID
import com.nexo.mailai.core.common.runCatchingCancellable
import com.nexo.mailai.core.database.AccountDao
import com.nexo.mailai.core.database.AccountEntity
import com.nexo.mailai.core.database.UserPreferencesDataSource
import com.nexo.mailai.core.model.MailAccount
import com.nexo.mailai.core.network.AccountTokenProvider
import com.nexo.mailai.feature.auth.api.AuthRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

const val GMAIL_MODIFY_SCOPE = "https://www.googleapis.com/auth/gmail.modify"

private val REQUIRED_SCOPES = listOf(
  Scope("openid"),
  Scope("email"),
  Scope("profile"),
  Scope(GMAIL_MODIFY_SCOPE),
)

sealed interface AuthRequestOutcome {
  data class Authorized(val accessToken: String, val account: MailAccount) : AuthRequestOutcome
  data class ResolutionRequired(val intentSender: IntentSender) : AuthRequestOutcome
}

@Singleton
class GoogleAuthRepositoryImpl @Inject constructor(
  @ApplicationContext private val context: Context,
  private val accountDao: AccountDao,
  private val prefs: UserPreferencesDataSource,
  private val okHttpClient: OkHttpClient,
  private val json: Json,
  private val dispatchers: AppDispatchers,
) : AuthRepository, AccountTokenProvider {

  private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
  private val tokenCache = ConcurrentHashMap<String, String>()

  private val _isReady = MutableStateFlow(false)
  override val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

  private val _accounts = MutableStateFlow<List<MailAccount>>(emptyList())
  override val accounts: StateFlow<List<MailAccount>> = _accounts.asStateFlow()

  private val _activeAccount = MutableStateFlow<MailAccount?>(null)
  override val activeAccount: StateFlow<MailAccount?> = _activeAccount.asStateFlow()

  init {
    scope.launch {
      accountDao.observeAccounts().collect { list ->
        val domain = list.map { it.toDomain() }
        _accounts.value = domain
        val active = domain.firstOrNull { it.isActive } ?: domain.firstOrNull()
        _activeAccount.value = active
        _isReady.value = true
      }
    }
  }

  /** Starts Google OAuth2 authorization with gmail.modify scope (optionally targeting a specific email). */
  suspend fun authorizeAccount(targetEmail: String? = null): Result<AuthRequestOutcome> =
    runCatchingCancellable {
      val requestBuilder = AuthorizationRequest.builder()
        .setRequestedScopes(REQUIRED_SCOPES)
      if (!targetEmail.isNullOrBlank()) {
        requestBuilder.setAccount(Account(targetEmail, "com.google"))
      }
      val authResult = authorizeWithClient(requestBuilder.build())
      if (authResult.hasResolution()) {
        val sender = authResult.pendingIntent?.intentSender
          ?: throw AppError.Unknown("Không thể mở hộp thoại cấp quyền Google.")
        AuthRequestOutcome.ResolutionRequired(sender)
      } else {
        val token = authResult.accessToken
          ?: throw AppError.AuthExpired(targetEmail, "Không nhận được mã truy cập Gmail.")
        val account = fetchProfileAndSave(token, targetEmail)
        AuthRequestOutcome.Authorized(token, account)
      }
    }

  /** Finishes authorization from ActivityResult returned by the consent IntentSender. */
  fun extractTokenFromIntent(intent: android.content.Intent?): Result<String> = runCatching {
    val authResult = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(intent)
    authResult.accessToken ?: throw AppError.AuthExpired(message = "Không nhận được access token sau khi xác nhận.")
  }

  suspend fun fetchProfileAndSave(accessToken: String, fallbackEmail: String? = null): MailAccount {
    val profile = withContext(dispatchers.io) {
      val req = Request.Builder()
        .url("https://openidconnect.googleapis.com/v1/userinfo")
        .header("Authorization", "Bearer $accessToken")
        .build()
      okHttpClient.newCall(req).execute().use { res ->
        if (!res.isSuccessful) {
          throw AppError.AuthExpired(fallbackEmail, "Không thể lấy thông tin tài khoản Google (HTTP ${res.code}).")
        }
        val body = res.body?.string().orEmpty()
        json.parseToJsonElement(body).jsonObject
      }
    }
    val sub = profile["sub"]?.jsonPrimitive?.content.orEmpty()
    val email = profile["email"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
      ?: fallbackEmail?.takeIf { it.isNotBlank() }
      ?: throw AppError.AuthExpired(message = "Google không trả về địa chỉ email.")
    val name = profile["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: email.substringBefore('@')
    val picture = profile["picture"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    val accountId = sub.ifBlank { email.lowercase() }
    val account = MailAccount(
      accountId = accountId,
      email = email,
      displayName = name,
      avatarUrl = picture,
      isActive = true,
      addedAt = System.currentTimeMillis(),
    )
    tokenCache[accountId] = accessToken
    upsertAccount(account, makeActive = true).getOrThrow()
    return account
  }

  override suspend fun switchAccount(accountId: String): Result<Unit> = runCatchingCancellable {
    val exists = accountDao.getAccounts().any { it.accountId == accountId }
    if (!exists) throw AppError.NotFound("Tài khoản không còn tồn tại.")
    accountDao.setActive(accountId)
    prefs.setActiveAccount(accountId)
  }

  override suspend fun upsertAccount(account: MailAccount, makeActive: Boolean): Result<Unit> =
    runCatchingCancellable {
      val existing = accountDao.getAccounts().firstOrNull { it.accountId == account.accountId }
      accountDao.upsertAndMigrateGuestData(
        account = AccountEntity(
          accountId = account.accountId,
          email = account.email,
          displayName = account.displayName,
          avatarUrl = account.avatarUrl,
          isActive = makeActive || (existing?.isActive == true),
          addedAt = existing?.addedAt ?: account.addedAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
        ),
        makeActive = makeActive,
        guestAccountId = GUEST_ACCOUNT_ID,
      )
      if (account.accountId != GUEST_ACCOUNT_ID) {
        withContext(dispatchers.io) {
          runCatching {
            val workspaceRoot = java.io.File(context.filesDir, "workspace")
            val fromDir = java.io.File(workspaceRoot, GUEST_ACCOUNT_ID.replace(Regex("[^a-zA-Z0-9._-]"), "_"))
            val toDir = java.io.File(workspaceRoot, account.accountId.replace(Regex("[^a-zA-Z0-9._-]"), "_"))
            if (fromDir.exists() && fromDir.isDirectory) {
              toDir.mkdirs()
              fromDir.listFiles()?.forEach { child ->
                val dest = java.io.File(toDir, child.name)
                if (!dest.exists()) {
                  child.copyRecursively(dest, overwrite = false)
                }
              }
              fromDir.deleteRecursively()
            }
          }
        }
      }
      if (makeActive) {
        prefs.setActiveAccount(account.accountId)
      }
    }

  override suspend fun removeAccount(accountId: String): Result<Unit> = runCatchingCancellable {
    tokenCache.remove(accountId)
    accountDao.deleteById(accountId)
    val remaining = accountDao.getAccounts()
    val nextActive = remaining.firstOrNull()?.accountId
    if (nextActive != null) {
      accountDao.setActive(nextActive)
    }
    prefs.setActiveAccount(nextActive)
  }

  override suspend fun getAccessToken(accountId: String): Result<String> = runCatchingCancellable {
    tokenCache[accountId]?.let { return@runCatchingCancellable it }
    val entity = accountDao.getAccounts().firstOrNull { it.accountId == accountId }
      ?: throw AppError.AuthExpired(message = "Chưa đăng nhập tài khoản Gmail.")
    val request = AuthorizationRequest.builder()
      .setRequestedScopes(REQUIRED_SCOPES)
      .setAccount(Account(entity.email, "com.google"))
      .build()
    val result = authorizeWithClient(request)
    if (result.hasResolution()) {
      throw AppError.AuthExpired(
        accountEmail = entity.email,
        message = "Phiên truy cập Gmail của ${entity.email} cần được cấp quyền lại.",
      )
    }
    val token = result.accessToken
      ?: throw AppError.AuthExpired(entity.email, "Không lấy được access token mới cho ${entity.email}.")
    tokenCache[accountId] = token
    token
  }

  override suspend fun invalidateAccessToken(accountId: String, token: String) {
    if (tokenCache[accountId] == token) {
      tokenCache.remove(accountId)
    }
  }

  override suspend fun invalidateToken(accountId: String, token: String) {
    invalidateAccessToken(accountId, token)
  }

  private suspend fun authorizeWithClient(request: AuthorizationRequest): AuthorizationResult =
    suspendCancellableCoroutine { cont ->
      Identity.getAuthorizationClient(context)
        .authorize(request)
        .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        .addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
    }

  private fun AccountEntity.toDomain() = MailAccount(
    accountId = accountId,
    email = email,
    displayName = displayName,
    avatarUrl = avatarUrl,
    isActive = isActive,
    addedAt = addedAt,
  )
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AuthBindingsModule {
  @Binds
  @Singleton
  abstract fun bindAuthRepository(impl: GoogleAuthRepositoryImpl): AuthRepository

  @Binds
  @Singleton
  abstract fun bindAccountTokenProvider(impl: GoogleAuthRepositoryImpl): AccountTokenProvider
}
