package com.nexo.mailai.core.network

import com.squareup.moshi.JsonClass
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/** Supplies fresh OAuth2 access tokens scoped to a specific Gmail accountId. */
interface AccountTokenProvider {
  suspend fun getAccessToken(accountId: String): Result<String>
  suspend fun invalidateToken(accountId: String, token: String)
}

@JsonClass(generateAdapter = true)
data class GmailThreadsListDto(
  val threads: List<GmailThreadRefDto>? = null,
  val nextPageToken: String? = null,
  val resultSizeEstimate: Int? = null,
)

@JsonClass(generateAdapter = true)
data class GmailThreadRefDto(
  val id: String,
  val snippet: String? = null,
  val historyId: String? = null,
)

@JsonClass(generateAdapter = true)
data class GmailThreadDto(
  val id: String,
  val historyId: String? = null,
  val messages: List<GmailMessageDto>? = null,
)

@JsonClass(generateAdapter = true)
data class GmailMessageDto(
  val id: String,
  val threadId: String? = null,
  val labelIds: List<String>? = null,
  val snippet: String? = null,
  val internalDate: String? = null,
  val payload: GmailPayloadDto? = null,
)

@JsonClass(generateAdapter = true)
data class GmailPayloadDto(
  val partId: String? = null,
  val mimeType: String? = null,
  val filename: String? = null,
  val headers: List<GmailHeaderDto>? = null,
  val body: GmailBodyDto? = null,
  val parts: List<GmailPayloadDto>? = null,
)

@JsonClass(generateAdapter = true)
data class GmailHeaderDto(
  val name: String,
  val value: String,
)

@JsonClass(generateAdapter = true)
data class GmailBodyDto(
  val attachmentId: String? = null,
  val size: Long? = null,
  val data: String? = null,
)

@JsonClass(generateAdapter = true)
data class GmailAttachmentDto(
  val size: Long? = null,
  val data: String? = null,
)

@JsonClass(generateAdapter = true)
data class GmailLabelsListDto(
  val labels: List<GmailLabelDto>? = null,
)

@JsonClass(generateAdapter = true)
data class GmailLabelDto(
  val id: String,
  val name: String,
  val type: String? = null,
  val messagesTotal: Int? = null,
  val messagesUnread: Int? = null,
  val threadsTotal: Int? = null,
  val threadsUnread: Int? = null,
)

@JsonClass(generateAdapter = true)
data class GmailModifyRequestDto(
  val addLabelIds: List<String> = emptyList(),
  val removeLabelIds: List<String> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class GmailSendRequestDto(
  val raw: String,
  val threadId: String? = null,
)

@JsonClass(generateAdapter = true)
data class GmailDraftRequestDto(
  val message: GmailSendRequestDto,
)

@JsonClass(generateAdapter = true)
data class GmailDraftResponseDto(
  val id: String,
  val message: GmailMessageDto? = null,
)

@JsonClass(generateAdapter = true)
data class GmailDraftSendRequestDto(
  val id: String,
)

@JsonClass(generateAdapter = true)
data class GmailCreateLabelRequestDto(
  val name: String,
  val labelListVisibility: String = "labelShow",
  val messageListVisibility: String = "show",
)

interface GmailApiService {
  @GET("gmail/v1/users/me/threads")
  suspend fun listThreads(
    @Header("Authorization") auth: String,
    @Query("q") query: String? = null,
    @Query("maxResults") maxResults: Int = 25,
    @Query("pageToken") pageToken: String? = null,
  ): GmailThreadsListDto

  @GET("gmail/v1/users/me/threads/{id}")
  suspend fun getThread(
    @Header("Authorization") auth: String,
    @Path("id") threadId: String,
    @Query("format") format: String = "full",
  ): GmailThreadDto

  @GET("gmail/v1/users/me/threads/{id}")
  suspend fun getThreadMetadata(
    @Header("Authorization") auth: String,
    @Path("id") threadId: String,
    @Query("format") format: String = "full",
    @Query("fields") fields: String = THREAD_LIST_METADATA_FIELDS,
  ): GmailThreadDto

  @POST("gmail/v1/users/me/threads/{id}/modify")
  suspend fun modifyThread(
    @Header("Authorization") auth: String,
    @Path("id") threadId: String,
    @Body request: GmailModifyRequestDto,
  ): GmailThreadDto

  @POST("gmail/v1/users/me/threads/{id}/trash")
  suspend fun trashThread(
    @Header("Authorization") auth: String,
    @Path("id") threadId: String,
  ): GmailThreadDto

  @POST("gmail/v1/users/me/threads/{id}/untrash")
  suspend fun untrashThread(
    @Header("Authorization") auth: String,
    @Path("id") threadId: String,
  ): GmailThreadDto

  @GET("gmail/v1/users/me/labels")
  suspend fun listLabels(
    @Header("Authorization") auth: String,
  ): GmailLabelsListDto

  @GET("gmail/v1/users/me/labels/{id}")
  suspend fun getLabel(
    @Header("Authorization") auth: String,
    @Path("id") labelId: String,
  ): GmailLabelDto

  @POST("gmail/v1/users/me/labels")
  suspend fun createLabel(
    @Header("Authorization") auth: String,
    @Body request: GmailCreateLabelRequestDto,
  ): GmailLabelDto

  @POST("gmail/v1/users/me/messages/send")
  suspend fun sendMessage(
    @Header("Authorization") auth: String,
    @Body request: GmailSendRequestDto,
  ): GmailMessageDto

  @POST("gmail/v1/users/me/drafts")
  suspend fun createDraft(
    @Header("Authorization") auth: String,
    @Body request: GmailDraftRequestDto,
  ): GmailDraftResponseDto

  @POST("gmail/v1/users/me/drafts/send")
  suspend fun sendDraft(
    @Header("Authorization") auth: String,
    @Body request: GmailDraftSendRequestDto,
  ): GmailMessageDto

  @GET("gmail/v1/users/me/drafts/{id}")
  suspend fun getDraft(
    @Header("Authorization") auth: String,
    @Path("id") draftId: String,
    @Query("format") format: String = "full",
  ): GmailDraftResponseDto

  @GET("gmail/v1/users/me/messages/{messageId}/attachments/{id}")
  suspend fun getAttachment(
    @Header("Authorization") auth: String,
    @Path("messageId") messageId: String,
    @Path("id") attachmentId: String,
  ): GmailAttachmentDto

  companion object {
    /** Minimal projection returning headers + nested attachment metadata without large base64 body.data payloads. */
    const val THREAD_LIST_METADATA_FIELDS =
      "id,historyId,messages(id,threadId,labelIds,snippet,internalDate," +
        "payload(mimeType,filename,headers,body/attachmentId," +
        "parts(mimeType,filename,body/attachmentId," +
        "parts(mimeType,filename,body/attachmentId))))"
  }
}
