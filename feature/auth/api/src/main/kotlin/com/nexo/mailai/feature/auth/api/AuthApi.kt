package com.nexo.mailai.feature.auth.api

import com.nexo.mailai.core.model.MailAccount
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
data object AuthRoute

interface AuthRepository {
  val isReady: StateFlow<Boolean>
  val accounts: StateFlow<List<MailAccount>>
  val activeAccount: StateFlow<MailAccount?>
  suspend fun switchAccount(accountId: String): Result<Unit>
  suspend fun upsertAccount(account: MailAccount, makeActive: Boolean = true): Result<Unit>
  suspend fun removeAccount(accountId: String): Result<Unit>
  suspend fun getAccessToken(accountId: String): Result<String>
  suspend fun invalidateAccessToken(accountId: String, token: String)
}
