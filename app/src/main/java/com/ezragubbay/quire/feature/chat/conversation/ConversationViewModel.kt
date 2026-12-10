package com.ezragubbay.quire.feature.chat.conversation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ezragubbay.quire.core.data.chat.ChatRepository
import com.ezragubbay.quire.core.network.ApiResult
import com.ezragubbay.quire.core.network.ChatEvent
import com.ezragubbay.quire.core.network.ChatMessageDto
import com.ezragubbay.quire.core.network.CitationDto
import com.ezragubbay.quire.core.network.DeviceConnectivity
import com.ezragubbay.quire.core.network.ErrorCode
import com.ezragubbay.quire.core.network.QuireClient
import com.ezragubbay.quire.core.network.reachability
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

enum class Role { User, Assistant }

/**
 * One chat bubble. [stopped] marks an answer the user cut short (partial text kept). [failure] marks an answer
 * that failed (loaded from history); [retryable] is the server's verdict on it.
 */
data class Bubble(
    val role: Role,
    val text: String,
    val stopped: Boolean = false,
    val citations: List<CitationDto> = emptyList(),
    val failure: ChatFailure? = null,
    val retryable: Boolean = false,
)

/**
 * [history] bubbles come first, then [live] ones sent in this session; the bubble index (test-tag suffix) is the
 * position in [bubbles].
 */
data class ConversationUiState(
    val history: List<Bubble> = emptyList(),
    val live: List<Bubble> = emptyList(),
    val historyLoaded: Boolean = false,
    val historyFailed: Boolean = false,
    val streaming: Boolean = false,
    val error: ChatFailure? = null,
    val errorRetryable: Boolean = false,
    val offline: Boolean = false,
) {
    val bubbles: List<Bubble> get() = history + live

    val canSend: Boolean get() = !streaming && !offline

    /**
     * Whether the live failed answer can be re-asked: the server's verdict (always true for a dropped connection).
     */
    val retryable: Boolean get() = error != null && errorRetryable

    /**
     * Whether the last message, a failed answer loaded from history, can be re-asked. Never true alongside a live
     * failure or live bubbles, so the screen shows at most one Retry.
     */
    val historyRetryable: Boolean
        get() =
            live.isEmpty() &&
                error == null &&
                history.lastOrNull()?.let { it.failure != null && it.retryable } == true
}

/**
 * Why an answer failed, in terms the screen turns into plain words. Whether Retry is offered is the server's
 * `retryable`, not this.
 */
enum class ChatFailure { Budget, AiUnavailable, Network, Provider }

/** Wording only: budget kind, then ai_unavailable, then network kind, else provider. */
internal fun failureOf(
    code: ErrorCode,
    kind: String?,
): ChatFailure =
    when {
        kind == ChatEvent.KIND_BUDGET -> ChatFailure.Budget
        code == ErrorCode.AiUnavailable -> ChatFailure.AiUnavailable
        kind == ChatEvent.KIND_NETWORK -> ChatFailure.Network
        else -> ChatFailure.Provider
    }

/**
 * How the live failed question is re-asked: the same keyed request, or the server's retry of the thread's last
 * question when no key is known.
 */
private sealed interface PendingAsk {
    data class Question(
        val text: String,
        val idempotencyKey: String,
    ) : PendingAsk

    data object LastQuestion : PendingAsk
}

internal fun ChatEvent.Error.toFailure(): ChatFailure = failureOf(code, kind)

/** What the conversation needs from the chat data layer (a seam so the ViewModel is testable without HTTP). */
interface ConversationSource {
    fun observeMessages(
        slug: String,
        threadId: String,
    ): Flow<ApiResult<List<ChatMessageDto>>>

    fun sendMessage(
        slug: String,
        threadId: String,
        question: String,
        idempotencyKey: String,
    ): Flow<ChatEvent>

    fun retryLastQuestion(
        slug: String,
        threadId: String,
    ): Flow<ChatEvent>

    /**
     * Whether the server is reachable; `false` puts the screen in its offline state. Probes only on a device
     * connectivity change or when [failures] signals a failed request, with backoff while unreachable.
     */
    fun observeReachable(failures: Flow<Unit>): Flow<Boolean>
}

class RepositoryConversationSource
    @Inject
    constructor(
        private val repository: ChatRepository,
        private val quire: QuireClient,
        private val connectivity: DeviceConnectivity,
    ) : ConversationSource {
        override fun observeMessages(
            slug: String,
            threadId: String,
        ) = repository.observeMessages(slug, threadId)

        override fun sendMessage(
            slug: String,
            threadId: String,
            question: String,
            idempotencyKey: String,
        ) = repository.sendMessage(slug, threadId, question, idempotencyKey)

        override fun retryLastQuestion(
            slug: String,
            threadId: String,
        ) = repository.retryLastQuestion(slug, threadId)

        // Reachability only: ping the lightweight `me` endpoint. A 401/5xx still means the server answered.
        override fun observeReachable(failures: Flow<Unit>): Flow<Boolean> =
            reachability(connectivity.online, failures, ping = { quire.me() !is ApiResult.Failure.Network })
    }

@Module
@InstallIn(SingletonComponent::class)
internal interface ConversationSourceModule {
    @Binds
    fun conversationSource(impl: RepositoryConversationSource): ConversationSource
}

@Suppress("TooManyFunctions") // one small method per user action; splitting would scatter the state
@HiltViewModel
class ConversationViewModel
    @Inject
    constructor(
        savedState: SavedStateHandle,
        private val source: ConversationSource,
    ) : ViewModel() {
        private val slug: String = checkNotNull(savedState["courseSlug"])
        private val threadId: String = checkNotNull(savedState["threadId"])

        private val _state = MutableStateFlow(ConversationUiState())
        val state: StateFlow<ConversationUiState> = _state.asStateFlow()

        private var streamJob: Job? = null

        /**
         * The question a live Retry re-sends: the same text with the same [PendingAsk.Question.idempotencyKey], so
         * the server never stores or answers it twice. A new question always gets a new key. The key is not
         * persisted: after process death the history reload offers Retry for a failed answer, and finished answers
         * are simply in the history.
         */
        private var pending: PendingAsk? = null

        /** Network failures seen by this screen; each one makes the reachability probe run now. */
        private val failureSignals = Channel<Unit>(Channel.CONFLATED)

        init {
            loadHistory()
        }

        /**
         * Keeps [ConversationUiState.offline] in step with reachability. Call from the screen while it is STARTED:
         * cancelling stops all probing.
         */
        suspend fun trackReachability() {
            source.observeReachable(failureSignals.receiveAsFlow()).distinctUntilChanged().collect { reachable ->
                _state.update { it.copy(offline = !reachable) }
            }
        }

        fun retryHistory() = loadHistory()

        private fun loadHistory() {
            _state.update { it.copy(historyFailed = false) }
            viewModelScope.launch {
                source.observeMessages(slug, threadId).collect { result ->
                    _state.update {
                        when (result) {
                            is ApiResult.Success ->
                                it.copy(
                                    history = result.value.map { m -> m.toBubble() },
                                    historyLoaded = true,
                                    historyFailed = false,
                                )
                            is ApiResult.Failure -> it.copy(historyLoaded = true, historyFailed = true)
                        }
                    }
                    if (result is ApiResult.Failure.Network) failureSignals.trySend(Unit)
                }
            }
        }

        /** Sends [question]: user bubble now, assistant bubble on the first delta, grown in place until done. */
        fun send(question: String) {
            val text = question.trim()
            if (text.isEmpty() || !_state.value.canSend) return
            val ask = PendingAsk.Question(text, UUID.randomUUID().toString())
            pending = ask
            _state.update {
                it.copy(live = it.live + Bubble(Role.User, text), streaming = true, error = null)
            }
            ask(ask)
        }

        /**
         * Re-asks the failed question without a second user bubble; the failed (partial) assistant bubble is dropped
         * and replaced by the fresh stream. No-op unless the server marked the last failure retryable: either the
         * live one, or the last message loaded from history. A live failure re-sends the same keyed request; a
         * failed answer from history asks the server to retry the thread's last question (no key is known after a
         * reload).
         */
        fun retry() {
            val s = _state.value
            if (!s.canSend) return
            if (s.retryable) {
                retryLive()
            } else if (s.historyRetryable) {
                retryFromHistory(s.history)
            }
        }

        private fun retryFromHistory(history: List<Bubble>) {
            if (history.dropLast(1).none { it.role == Role.User }) return
            pending = PendingAsk.LastQuestion
            _state.update { it.copy(history = it.history.dropLast(1), streaming = true) }
            ask(PendingAsk.LastQuestion)
        }

        private fun retryLive() {
            val ask = pending ?: return
            _state.update {
                val last = it.live.lastOrNull()
                val live = if (last?.role == Role.Assistant) it.live.dropLast(1) else it.live
                it.copy(live = live, streaming = true, error = null)
            }
            ask(ask)
        }

        private fun ask(ask: PendingAsk) {
            streamJob =
                viewModelScope.launch {
                    when (ask) {
                        is PendingAsk.Question ->
                            source.sendMessage(slug, threadId, ask.text, ask.idempotencyKey).collect(::onEvent)
                        PendingAsk.LastQuestion -> source.retryLastQuestion(slug, threadId).collect(::onEvent)
                    }
                }
        }

        /** Cancels the in-flight stream, keeping the accumulated partial answer (marked stopped). */
        fun stop() {
            streamJob?.cancel()
            streamJob = null
            _state.update { s ->
                val last = s.live.lastOrNull()
                val live =
                    if (s.streaming && last?.role == Role.Assistant) {
                        s.live.dropLast(1) + last.copy(stopped = true)
                    } else {
                        s.live
                    }
                s.copy(live = live, streaming = false)
            }
        }

        private fun onEvent(event: ChatEvent) {
            when (event) {
                is ChatEvent.User -> Unit
                is ChatEvent.Delta -> _state.update { it.copy(live = it.live.appendDelta(event.text)) }
                is ChatEvent.Done ->
                    _state.update {
                        val message = event.message
                        it.copy(live = it.live.settle(message.content, message.citations), streaming = false)
                    }
                is ChatEvent.Error -> {
                    if (event.kind == ChatEvent.KIND_NETWORK) failureSignals.trySend(Unit)
                    _state.update {
                        it.copy(streaming = false, error = event.toFailure(), errorRetryable = event.retryable)
                    }
                }
            }
        }

        override fun onCleared() {
            streamJob?.cancel()
        }
    }

private fun ChatMessageDto.toBubble(): Bubble {
    if (role == "user") return Bubble(Role.User, content, citations = citations)
    val failed = failureAndRetryable()
    return Bubble(
        Role.Assistant,
        content,
        citations = citations,
        failure = failed?.first,
        retryable =
            failed?.second == true,
    )
}

/**
 * The failure of an assistant row: the structured one when present, else a pre-1.3.0 server's bare `error` note
 * (a provider failure, retryable, as that server itself treated it).
 */
private fun ChatMessageDto.failureAndRetryable(): Pair<ChatFailure, Boolean>? {
    val f = failure
    return when {
        f != null ->
            failureOf(ErrorCode.fromWire(f.code), f.kind) to (f.retryable ?: ChatEvent.legacyRetryable(f.kind))
        error != null -> ChatFailure.Provider to true
        else -> null
    }
}

private fun List<Bubble>.appendDelta(text: String): List<Bubble> {
    val last = lastOrNull()
    return if (last?.role ==
        Role.Assistant
    ) {
        dropLast(1) + last.copy(text = last.text + text)
    } else {
        this + Bubble(Role.Assistant, text)
    }
}

private fun List<Bubble>.settle(
    text: String,
    citations: List<CitationDto>,
): List<Bubble> {
    val last = lastOrNull()
    return if (last?.role ==
        Role.Assistant
    ) {
        dropLast(1) + last.copy(text = text, citations = citations)
    } else {
        this + Bubble(Role.Assistant, text, citations = citations)
    }
}
