package com.ezragubbay.quire.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import okhttp3.ResponseBody
import retrofit2.Call
import retrofit2.Response
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject

/**
 * Turns the streaming ask call into a cold, cancellable `Flow<ChatEvent>`. Each collection issues one HTTP call;
 * cancelling the collector cancels the call, including while it waits for response headers, and the reader always
 * closes the response body. Pre-stream HTTP failures and
 * mid-stream I/O failures surface as a terminal [ChatEvent.Error] (never an exception). A question carries an
 * `Idempotency-Key`: sending the same key and question again never stores or answers it twice. A pre-stream 429
 * the server marks retryable means the first attempt is still running: the identical request is re-sent after a
 * short backoff ([BUSY_BACKOFF_MS]) while the collector just waits. Errors that arrive inside a stream are never
 * auto-retried; the user decides.
 */
class ChatStreamer
    internal constructor(
        private val api: ChatStreamApi,
        private val busyBackoffMs: List<Long>,
    ) {
        @Inject
        constructor(api: ChatStreamApi) : this(api, BUSY_BACKOFF_MS)

        fun ask(
            courseSlug: String,
            threadId: String,
            question: String,
            idempotencyKey: String?,
        ): Flow<ChatEvent> = stream { api.ask(courseSlug, threadId, PostMessageRequest(question), idempotencyKey) }

        /** Re-asks the thread's last question (`{retry:true}`), without a new user message and without a key. */
        fun retryLast(
            courseSlug: String,
            threadId: String,
        ): Flow<ChatEvent> = stream { api.retryLast(courseSlug, threadId, PostMessageRetryRequest(retry = true)) }

        private fun stream(newCall: () -> Call<ResponseBody>): Flow<ChatEvent> =
            channelFlow {
                val current = AtomicReference<Call<ResponseBody>?>(null)
                // execute() runs inside the reader so a cancel that lands while it blocks still reaches the call, and
                // a body that arrives after the cancel is closed by readBody's finally on this same thread.
                launch(Dispatchers.IO) {
                    val body = executeUntilNotBusy(newCall, current)
                    if (body == null) close() else readBody(body)
                }
                // On collector cancellation, cancel the CALL (not body.close()): it closes the socket and makes
                // the blocked reader throw, WITHOUT okio draining the chunked body on this thread while the
                // reader still holds the same source's AsyncTimeout (that drain caused "Unbalanced enter/exit").
                awaitClose { current.get()?.cancel() }
            }.flowOn(Dispatchers.IO)

        /**
         * Executes [newCall], re-sending it (a fresh call, so the same key and body) while the server answers a
         * retryable 429 and the backoff schedule lasts. Each call is published to [current] before the cancellation
         * check, so either the scope is already cancelled (nothing executes) or the cancel handler sees the call.
         * Returns the stream body, or null after sending the terminal error.
         */
        @Suppress("ReturnCount") // three exits of one retry loop: network error, success, terminal error
        private suspend fun kotlinx.coroutines.channels.ProducerScope<ChatEvent>.executeUntilNotBusy(
            newCall: () -> Call<ResponseBody>,
            current: AtomicReference<Call<ResponseBody>?>,
        ): ResponseBody? {
            var attempt = 0
            while (true) {
                val call = newCall()
                current.set(call)
                ensureActive()
                val response =
                    try {
                        call.execute()
                    } catch (e: IOException) {
                        send(networkError(e))
                        return null
                    }
                val body = response.body()
                if (response.isSuccessful && body != null) return body
                val error = response.toPreStreamError()
                if (response.code() == HTTP_TOO_MANY && error.retryable && attempt < busyBackoffMs.size) {
                    delay(busyBackoffMs[attempt++])
                } else {
                    send(error)
                    return null
                }
            }
        }

        private suspend fun kotlinx.coroutines.channels.ProducerScope<ChatEvent>.readBody(body: ResponseBody) {
            try {
                val terminal = parseChatStream(body.source()) { send(it) }
                if (!terminal) {
                    send(
                        ChatEvent.Error(
                            ErrorCode.Internal,
                            ChatEvent.KIND_NETWORK,
                            "Stream ended early",
                            retryable = true,
                        ),
                    )
                }
            } catch (e: IOException) {
                // Also thrown after a cancel-induced close; send on a closed channel is a no-op via trySend.
                trySend(networkError(e))
            } finally {
                // The reader owns body.close(), so the chunked body's close-time drain runs on the SAME thread
                // as the read, never concurrently (cancellation aborts the socket via call.cancel() above, then
                // this close releases it). On normal completion the read has already finished. Either way okio's
                // AsyncTimeout for this source is only ever entered by one thread.
                body.close()
                close()
            }
        }

        private fun networkError(e: IOException) =
            ChatEvent.Error(ErrorCode.Internal, ChatEvent.KIND_NETWORK, e.message.orEmpty(), retryable = true)

        private fun Response<ResponseBody>.toPreStreamError(): ChatEvent.Error {
            val envelope =
                try {
                    errorBody()?.string()?.let { QuireJson.decodeFromString<ErrorEnvelope>(it).error }
                } catch (_: kotlinx.serialization.SerializationException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
            val code =
                when {
                    envelope != null -> ErrorCode.fromWire(envelope.code)
                    code() == HTTP_UNAUTHORIZED -> ErrorCode.Unauthorized
                    code() == HTTP_NOT_FOUND -> ErrorCode.NotFound
                    code() == HTTP_BAD_REQUEST -> ErrorCode.InvalidRequest
                    code() == HTTP_TOO_MANY -> ErrorCode.RateLimited
                    else -> ErrorCode.Internal
                }
            return ChatEvent.Error(
                code,
                null,
                envelope?.message.orEmpty(),
                envelope?.retryable ?: ChatEvent.legacyRetryable(null),
            )
        }

        companion object {
            /**
             * Waits before re-sending a request the server answered 429 because its first attempt is still running:
             * at most 5 requests, about 15 s.
             */
            val BUSY_BACKOFF_MS = listOf(1_000L, 2_000L, 4_000L, 8_000L)

            private const val HTTP_BAD_REQUEST = 400
            private const val HTTP_UNAUTHORIZED = 401
            private const val HTTP_NOT_FOUND = 404
            private const val HTTP_TOO_MANY = 429
        }
    }
