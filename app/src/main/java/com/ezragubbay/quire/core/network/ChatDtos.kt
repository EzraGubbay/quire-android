package com.ezragubbay.quire.core.network

import kotlinx.serialization.Serializable

/** `Thread` of the mobile API. [documentId] is set for a document-scoped chat. */
@Serializable
data class ThreadDto(
    val id: String,
    val courseSlug: String,
    val title: String,
    val documentId: String? = null,
    val createdAt: String,
    val updatedAt: String,
)

/** A cited source. Carries no web-only `href`; the app resolves [id]/[pageNo] through its own viewer. */
@Serializable
data class CitationDto(
    val n: Int,
    val kind: String,
    val id: String,
    val title: String,
    val pageNo: Int? = null,
)

/**
 * `ChatMessage`: [role] is `user` or `assistant`. [error] is a persisted failure note, if any; [failure] is its
 * structured form (contract 1.3.0+), null exactly when [error] is, and absent from older servers.
 */
@Serializable
data class ChatMessageDto(
    val id: String,
    val role: String,
    val content: String,
    val citations: List<CitationDto> = emptyList(),
    val error: String? = null,
    val failure: MessageFailureDto? = null,
    val createdAt: String,
)

/**
 * Why a persisted assistant answer failed: the `error` event that ended the turn. [kind] is an open hint.
 */
@Serializable
data class MessageFailureDto(
    val code: String,
    val message: String,
    val retryable: Boolean? = null,
    val kind: String? = null,
)

@Serializable
data class CreateThreadRequest(
    val title: String? = null,
    val documentId: String? = null,
)

@Serializable
data class PostMessageRequest(
    val question: String,
)

/**
 * Asks the thread's last question again without storing a new user message (contract 1.5.0 documents it; every 1.x
 * server accepts it). Never sent with an Idempotency-Key. [retry] has no default because [QuireJson] does not
 * encode defaults.
 */
@Serializable
data class PostMessageRetryRequest(
    val retry: Boolean,
)

/** Canonical `mobile-v1` `ErrorCode` enum. [Unknown] only covers a future server value outside the enum. */
enum class ErrorCode(
    val wire: String,
) {
    Unauthorized("unauthorized"),
    NotFound("not_found"),
    InvalidRequest("invalid_request"),
    RateLimited("rate_limited"),
    AiUnavailable("ai_unavailable"),
    Internal("internal"),
    PushUnavailable("push_unavailable"),
    Unknown("unknown"),
    ;

    companion object {
        fun fromWire(value: String?): ErrorCode = entries.firstOrNull { it.wire == value } ?: Unknown
    }
}
