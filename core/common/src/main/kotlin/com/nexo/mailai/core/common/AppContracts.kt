package com.nexo.mailai.core.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher

/** Local scope ID used for AI conversations, memories, and reminders before Gmail sign-in. */
const val GUEST_ACCOUNT_ID = "local_guest"

fun isGuestAccountId(accountId: String?): Boolean =
  accountId.isNullOrBlank() || accountId == GUEST_ACCOUNT_ID

/** Pure Kotlin dispatcher contract injected into repositories and engines. */
interface AppDispatchers {
  val io: CoroutineDispatcher
  val default: CoroutineDispatcher
  val main: CoroutineDispatcher
}

/** Typed domain error hierarchy — never leaks raw JSON or native exceptions into UI. */
sealed class AppError(override val message: String, override val cause: Throwable? = null) :
  Exception(message, cause) {

  data class AuthExpired(
    val accountEmail: String? = null,
    override val message: String = "Phiên đăng nhập Google đã hết hạn. Vui lòng đăng nhập lại.",
  ) : AppError(message)

  data class Network(
    val code: Int? = null,
    override val message: String = "Lỗi kết nối mạng. Vui lòng kiểm tra đường truyền.",
    override val cause: Throwable? = null,
  ) : AppError(message, cause)

  data class RateLimited(
    val retryAfterSeconds: Long? = null,
    override val message: String = "Dịch vụ đang giới hạn tốc độ tạm thời. Vui lòng thử lại sau.",
  ) : AppError(message)

  data class QuotaExhausted(
    val providerName: String,
    val retryAfterSeconds: Long? = null,
    override val message: String = "Đã hết hạn mức miễn phí của $providerName.",
  ) : AppError(message)

  data class Validation(
    override val message: String,
  ) : AppError(message)

  data class NotFound(
    override val message: String = "Không tìm thấy dữ liệu yêu cầu.",
  ) : AppError(message)

  data class Unknown(
    override val message: String = "Đã xảy ra lỗi không xác định.",
    override val cause: Throwable? = null,
  ) : AppError(message, cause)
}

/** Executes [block] returning Kotlin [Result], always rethrowing [CancellationException]. */
suspend inline fun <T> runCatchingCancellable(crossinline block: suspend () -> T): Result<T> =
  try {
    Result.success(block())
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    Result.failure(e)
  }

/** True when the failure represents an expired or rejected auth session. */
fun Throwable.isAuthError(): Boolean {
  if (this is AppError.AuthExpired) return true
  if (this is AppError.Network && (code == 401 || code == 403)) return true
  val text = message.orEmpty().lowercase()
  return listOf(
    "401",
    "unauthorized",
    "invalid_grant",
    "invalid_token",
    "token expired",
    "invalid credentials",
    "authentication",
    "not signed in",
  ).any { it in text }
}
