package com.ezragubbay.quire.core.network

/** One event of an in-flight answer. A stream is `User`, zero or more `Delta`, then `Done` or `Error`. */
sealed interface ChatEvent {
    /** The server persisted the user's question. */
    data class User(
        val message: ChatMessageDto,
    ) : ChatEvent

    /** Next chunk of the assistant answer; append to the bubble. */
    data class Delta(
        val text: String,
    ) : ChatEvent

    /** The settled assistant message (with citations). Terminal. */
    data class Done(
        val message: ChatMessageDto,
    ) : ChatEvent

    /**
     * Terminal failure. [code] is the canonical [ErrorCode]; [kind] is an open hint for wording only. [retryable]
     * is the server's verdict (the client's, for a dropped connection) and alone decides whether Retry is offered.
     */
    data class Error(
        val code: ErrorCode,
        val kind: String?,
        val message: String,
        val retryable: Boolean,
    ) : ChatEvent

    companion object {
        const val KIND_BUDGET = "budget"
        const val KIND_NETWORK = "network"

        /**
         * Only for a server before contract 1.3.0, which omits `retryable`. Never used when the field is present.
         */
        fun legacyRetryable(kind: String?): Boolean = kind != KIND_BUDGET
    }
}
