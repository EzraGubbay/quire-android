package com.ezragubbay.quire.feature.chat.conversation

import androidx.lifecycle.SavedStateHandle
import com.ezragubbay.quire.core.network.ApiResult
import com.ezragubbay.quire.core.network.ChatEvent
import com.ezragubbay.quire.core.network.ChatMessageDto
import com.ezragubbay.quire.core.network.ErrorCode
import com.ezragubbay.quire.core.network.MessageFailureDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

@Suppress("LargeClass") // one flat list of behaviours sharing a fake source
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModelTest {
    private class FakeSource(
        var history: ApiResult<List<ChatMessageDto>> = ApiResult.Success(emptyList()),
    ) : ConversationSource {
        var stream = MutableSharedFlow<ChatEvent>(extraBufferCapacity = 16)
        var streamOverride: Flow<ChatEvent>? = null
        val asked = mutableListOf<String>()
        val keys = mutableListOf<String>()
        var retriedLast = 0
        val reachable = MutableStateFlow(true)
        var subscriptions = 0
        var signals = 0

        override fun observeReachable(failures: Flow<Unit>): Flow<Boolean> =
            merge(
                reachable.onStart { subscriptions++ }.onCompletion { subscriptions-- },
                failures.onEach { signals++ }.filter { false }.map { true },
            )

        override fun observeMessages(
            slug: String,
            threadId: String,
        ): Flow<ApiResult<List<ChatMessageDto>>> = flowOf(history)

        override fun sendMessage(
            slug: String,
            threadId: String,
            question: String,
            idempotencyKey: String,
        ): Flow<ChatEvent> {
            asked += question
            keys += idempotencyKey
            return streamOverride ?: stream
        }

        override fun retryLastQuestion(
            slug: String,
            threadId: String,
        ): Flow<ChatEvent> {
            retriedLast++
            return stream
        }
    }

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun msg(
        id: String,
        role: String,
        content: String,
        error: String? = null,
        failure: MessageFailureDto? = null,
    ) = ChatMessageDto(
        id = id,
        role = role,
        content = content,
        error = error,
        failure = failure,
        createdAt = "2026-01-01T00:00:00Z",
    )

    private fun vm(source: FakeSource) =
        ConversationViewModel(SavedStateHandle(mapOf("courseSlug" to "c", "threadId" to "t")), source)

    @Test
    fun loadsHistoryIntoBubbles() =
        runTest(dispatcher) {
            val vm = vm(FakeSource(ApiResult.Success(listOf(msg("1", "user", "hi"), msg("2", "assistant", "yo")))))
            advanceUntilIdle()
            val s = vm.state.value
            assertEquals(listOf("hi", "yo"), s.bubbles.map { it.text })
            assertEquals(listOf(Role.User, Role.Assistant), s.bubbles.map { it.role })
            assertFalse(s.historyFailed)
            assertNull(s.bubbles[1].failure)
        }

    @Test
    fun historyFailure_mapsServerFailureAndRetryable() =
        runTest(dispatcher) {
            val failure = MessageFailureDto("rate_limited", "m", false, "budget")
            val vm =
                vm(
                    FakeSource(
                        ApiResult.Success(
                            listOf(msg("1", "user", "Q"), msg("2", "assistant", "", error = "m", failure = failure)),
                        ),
                    ),
                )
            advanceUntilIdle()
            val b = vm.state.value.bubbles[1]
            assertEquals(ChatFailure.Budget, b.failure)
            assertFalse(b.retryable)
            assertFalse(vm.state.value.historyRetryable)
        }

    @Test
    fun historyFailure_legacyRows() =
        runTest(dispatcher) {
            val rows =
                listOf(
                    msg("1", "assistant", "", error = "boom"),
                    msg("2", "assistant", "", error = "m", failure = MessageFailureDto("internal", "m", null, null)),
                    msg(
                        "3",
                        "assistant",
                        "",
                        error = "m",
                        failure = MessageFailureDto("rate_limited", "m", null, "budget"),
                    ),
                )
            val vm = vm(FakeSource(ApiResult.Success(rows)))
            advanceUntilIdle()
            val b = vm.state.value.bubbles
            assertEquals(listOf(ChatFailure.Provider, ChatFailure.Provider, ChatFailure.Budget), b.map { it.failure })
            assertEquals(listOf(true, true, false), b.map { it.retryable })
        }

    private fun failedInternal() =
        msg("2", "assistant", "", error = "m", failure = MessageFailureDto("internal", "m", true, null))

    @Test
    fun historyRetry_asksServerToRetry_withoutKey_dropsFailedBubble() =
        runTest(dispatcher) {
            val source = FakeSource(ApiResult.Success(listOf(msg("1", "user", "Q"), failedInternal())))
            val vm = vm(source)
            advanceUntilIdle()
            assertTrue(vm.state.value.historyRetryable)
            vm.retry()
            advanceUntilIdle()
            assertEquals(1, source.retriedLast)
            assertTrue(source.asked.isEmpty())
            assertTrue(source.keys.isEmpty())
            assertEquals(
                listOf("Q"),
                vm.state.value.bubbles
                    .map { it.text },
            )
            assertTrue(vm.state.value.streaming)
            source.stream.emit(ChatEvent.Delta("ok"))
            source.stream.emit(ChatEvent.Done(msg("a", "assistant", "ok!")))
            advanceUntilIdle()
            assertEquals(
                listOf("Q", "ok!"),
                vm.state.value.bubbles
                    .map { it.text },
            )
            // A later live failure retries the server-side again: no keyed question exists for this turn.
            source.stream.emit(ChatEvent.Error(ErrorCode.Internal, null, "m", retryable = true))
            advanceUntilIdle()
            vm.retry()
            advanceUntilIdle()
            assertEquals(2, source.retriedLast)
            assertTrue(source.asked.isEmpty())
        }

    @Test
    fun historyRetry_onlyLastAndRetryableAndOnline() =
        runTest(dispatcher) {
            val notLast =
                listOf(msg("1", "user", "Q"), failedInternal(), msg("3", "user", "R"), msg("4", "assistant", "ok"))
            val s1 = FakeSource(ApiResult.Success(notLast))
            val vm1 = vm(s1)
            advanceUntilIdle()
            vm1.retry()
            advanceUntilIdle()
            assertTrue(s1.asked.isEmpty())
            assertEquals(0, s1.retriedLast)

            val terminal =
                msg(
                    "2",
                    "assistant",
                    "",
                    error = "m",
                    failure = MessageFailureDto("rate_limited", "m", false, "budget"),
                )
            val s2 = FakeSource(ApiResult.Success(listOf(msg("1", "user", "Q"), terminal)))
            val vm2 = vm(s2)
            advanceUntilIdle()
            vm2.retry()
            advanceUntilIdle()
            assertTrue(s2.asked.isEmpty())
            assertEquals(0, s2.retriedLast)

            val s3 = FakeSource(ApiResult.Success(listOf(msg("1", "user", "Q"), failedInternal())))
            val vm3 = vm(s3)
            val tracker3 = launch { vm3.trackReachability() }
            advanceUntilIdle()
            s3.reachable.value = false
            advanceUntilIdle()
            vm3.retry()
            advanceUntilIdle()
            assertTrue(s3.asked.isEmpty())
            assertEquals(0, s3.retriedLast)
            s3.reachable.value = true
            advanceUntilIdle()
            vm3.send("Live")
            advanceUntilIdle()
            assertFalse(vm3.state.value.historyRetryable)
            tracker3.cancel()
        }

    @Test
    fun historyRetry_withoutPrecedingQuestion_isNoOp() =
        runTest(dispatcher) {
            val source = FakeSource(ApiResult.Success(listOf(failedInternal())))
            val vm = vm(source)
            advanceUntilIdle()
            val before = vm.state.value.bubbles
            vm.retry()
            advanceUntilIdle()
            assertEquals(0, source.retriedLast)
            assertEquals(before, vm.state.value.bubbles)
        }

    @Test
    fun historyFailureIsFlagged() =
        runTest(dispatcher) {
            val vm = vm(FakeSource(ApiResult.Failure.Server(500)))
            advanceUntilIdle()
            assertTrue(vm.state.value.historyFailed)
        }

    @Test
    fun send_addsUserBubble_thenAssistantAppearsOnFirstDelta_andAccumulates() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()

            vm.send("What?")
            advanceUntilIdle()
            assertEquals(
                listOf("What?"),
                vm.state.value.bubbles
                    .map { it.text },
            )
            assertTrue(vm.state.value.streaming)

            source.stream.emit(ChatEvent.Delta("Hel"))
            advanceUntilIdle()
            assertEquals(2, vm.state.value.bubbles.size)
            assertEquals(
                Role.Assistant,
                vm.state.value.bubbles[1]
                    .role,
            )
            assertEquals(
                "Hel",
                vm.state.value.bubbles[1]
                    .text,
            )

            source.stream.emit(ChatEvent.Delta("lo"))
            advanceUntilIdle()
            assertEquals(
                "Hello",
                vm.state.value.bubbles[1]
                    .text,
            )
            assertTrue(vm.state.value.streaming)

            source.stream.emit(ChatEvent.Done(msg("a", "assistant", "Hello!")))
            advanceUntilIdle()
            assertEquals(
                "Hello!",
                vm.state.value.bubbles[1]
                    .text,
            )
            assertFalse(vm.state.value.streaming)
            assertFalse(
                vm.state.value.bubbles[1]
                    .stopped,
            )
        }

    @Test
    fun send_ignoredWhenBlankOrStreaming() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("   ")
            advanceUntilIdle()
            assertTrue(source.asked.isEmpty())
            vm.send("one")
            advanceUntilIdle()
            vm.send("two")
            advanceUntilIdle()
            assertEquals(listOf("one"), source.asked)
        }

    @Test
    fun stop_keepsPartial_marksStopped_andEndsStreaming() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("Q")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Delta("part"))
            advanceUntilIdle()

            vm.stop()
            advanceUntilIdle()
            assertFalse(vm.state.value.streaming)
            assertEquals(
                "part",
                vm.state.value.bubbles[1]
                    .text,
            )
            assertTrue(
                vm.state.value.bubbles[1]
                    .stopped,
            )

            // Late events after Stop are not collected.
            source.stream.emit(ChatEvent.Delta("more"))
            advanceUntilIdle()
            assertEquals(
                "part",
                vm.state.value.bubbles[1]
                    .text,
            )
        }

    @Test
    fun error_keepsPartial_andShowsError() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("Q")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Delta("par"))
            source.stream.emit(ChatEvent.Error(ErrorCode.Internal, null, "boom", retryable = true))
            advanceUntilIdle()
            assertFalse(vm.state.value.streaming)
            assertEquals(
                "par",
                vm.state.value.bubbles[1]
                    .text,
            )
            assertEquals(ChatFailure.Provider, vm.state.value.error)
            assertTrue(vm.state.value.retryable)
        }

    @Test
    fun newSend_clearsPreviousError() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("Q")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Error(ErrorCode.AiUnavailable, null, "down", retryable = false))
            advanceUntilIdle()
            vm.send("Q2")
            advanceUntilIdle()
            assertNull(vm.state.value.error)
        }

    @Test
    fun budgetError_isTerminal_noRetry_partialKept() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("Q")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Delta("par"))
            source.stream.emit(
                ChatEvent.Error(ErrorCode.RateLimited, ChatEvent.KIND_BUDGET, "budget", retryable = false),
            )
            advanceUntilIdle()
            assertEquals(ChatFailure.Budget, vm.state.value.error)
            assertFalse(vm.state.value.retryable)
            assertEquals(
                "par",
                vm.state.value.bubbles[1]
                    .text,
            )
            vm.retry()
            advanceUntilIdle()
            assertEquals(listOf("Q"), source.asked)
        }

    @Test
    fun rateLimitedWithoutBudgetKind_isRetryable() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("Q")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Error(ErrorCode.RateLimited, null, "slow down", retryable = true))
            advanceUntilIdle()
            assertEquals(ChatFailure.Provider, vm.state.value.error)
            assertTrue(vm.state.value.retryable)
        }

    @Test
    fun preStreamAiUnavailable_notRetryable_ownFailure() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("Q")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Error(ErrorCode.AiUnavailable, null, "", retryable = false))
            advanceUntilIdle()
            assertEquals(ChatFailure.AiUnavailable, vm.state.value.error)
            assertFalse(vm.state.value.retryable)
            vm.retry()
            advanceUntilIdle()
            assertEquals(listOf("Q"), source.asked)
            assertEquals(1, vm.state.value.bubbles.size)
        }

    @Test
    fun retryFollowsRetryableNotKind() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("Q")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Error(ErrorCode.RateLimited, ChatEvent.KIND_BUDGET, "m", retryable = true))
            advanceUntilIdle()
            assertEquals(ChatFailure.Budget, vm.state.value.error)
            assertTrue(vm.state.value.retryable)
            vm.retry()
            advanceUntilIdle()
            assertEquals(listOf("Q", "Q"), source.asked)
            source.stream.emit(ChatEvent.Error(ErrorCode.Internal, null, "m", retryable = false))
            advanceUntilIdle()
            assertEquals(ChatFailure.Provider, vm.state.value.error)
            assertFalse(vm.state.value.retryable)
            vm.retry()
            advanceUntilIdle()
            assertEquals(listOf("Q", "Q"), source.asked)
        }

    @Test
    fun networkDropMidStream_keepsPartial_isRetryable() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("Q")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Delta("par"))
            source.stream.emit(ChatEvent.Error(ErrorCode.Internal, ChatEvent.KIND_NETWORK, "reset", retryable = true))
            advanceUntilIdle()
            assertEquals(ChatFailure.Network, vm.state.value.error)
            assertTrue(vm.state.value.retryable)
            assertEquals(
                "par",
                vm.state.value.bubbles[1]
                    .text,
            )
        }

    @Test
    fun retry_resendsSameQuestion_noDuplicateUserBubble_replacesFailedBubble() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("Q")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Delta("par"))
            source.stream.emit(ChatEvent.Error(ErrorCode.Internal, null, "boom", retryable = true))
            advanceUntilIdle()

            source.stream = MutableSharedFlow(extraBufferCapacity = 16)
            vm.retry()
            advanceUntilIdle()
            assertEquals(listOf("Q", "Q"), source.asked)
            assertEquals(source.keys[0], source.keys[1])
            assertNull(vm.state.value.error)
            assertTrue(vm.state.value.streaming)
            assertEquals(
                listOf("Q"),
                vm.state.value.bubbles
                    .map { it.text },
            )

            source.stream.emit(ChatEvent.Delta("ok"))
            source.stream.emit(ChatEvent.Done(msg("a", "assistant", "ok!")))
            advanceUntilIdle()
            assertEquals(
                listOf("Q", "ok!"),
                vm.state.value.bubbles
                    .map { it.text },
            )
            assertEquals(
                listOf(Role.User, Role.Assistant),
                vm.state.value.bubbles
                    .map { it.role },
            )
            assertFalse(vm.state.value.streaming)
        }

    @Test
    fun send_givesEachQuestionItsOwnUuidKey() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("Q1")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Done(msg("a1", "assistant", "one")))
            advanceUntilIdle()
            vm.send("Q2")
            advanceUntilIdle()
            assertEquals(2, source.keys.size)
            assertTrue(source.keys[0] != source.keys[1])
            source.keys.forEach { UUID.fromString(it) }
        }

    @Test
    fun liveRetry_replayedAnswer_settlesFromDone_noDuplicateUserBubble() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("Q")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Delta("par"))
            source.stream.emit(ChatEvent.Error(ErrorCode.Internal, ChatEvent.KIND_NETWORK, "reset", retryable = true))
            advanceUntilIdle()

            source.stream = MutableSharedFlow(extraBufferCapacity = 16)
            vm.retry()
            advanceUntilIdle()
            // A replay of the finished turn: the stored user row, then done, with no delta in between.
            source.stream.emit(ChatEvent.User(msg("u", "user", "Q")))
            source.stream.emit(ChatEvent.Done(msg("a", "assistant", "full")))
            advanceUntilIdle()
            assertEquals(
                listOf("Q", "full"),
                vm.state.value.bubbles
                    .map { it.text },
            )
            assertEquals(
                listOf(Role.User, Role.Assistant),
                vm.state.value.bubbles
                    .map { it.role },
            )
            assertFalse(vm.state.value.streaming)
            assertNull(vm.state.value.error)
            assertEquals(source.keys[0], source.keys[1])
        }

    @Test
    fun newSendAfterFailure_usesNewKey_andRetryUsesIt() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("Q1")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Error(ErrorCode.Internal, null, "boom", retryable = true))
            advanceUntilIdle()
            source.stream = MutableSharedFlow(extraBufferCapacity = 16)
            vm.send("Q2")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Error(ErrorCode.Internal, null, "boom", retryable = true))
            advanceUntilIdle()
            source.stream = MutableSharedFlow(extraBufferCapacity = 16)
            vm.retry()
            advanceUntilIdle()
            assertEquals(listOf("Q1", "Q2", "Q2"), source.asked)
            assertEquals(source.keys[1], source.keys[2])
            assertTrue(source.keys[1] != source.keys[0])
        }

    @Test
    fun slowAnswer_keepsSpinner_untilFirstEvent() =
        runTest(dispatcher) {
            val source = FakeSource()
            source.streamOverride =
                flow {
                    delay(5_000)
                    emit(ChatEvent.Done(msg("a", "assistant", "late")))
                }
            val vm = vm(source)
            advanceUntilIdle()
            vm.send("Q")
            advanceTimeBy(4_000)
            assertTrue(vm.state.value.streaming)
            assertNull(vm.state.value.error)
            assertFalse(vm.state.value.canSend)
            advanceUntilIdle()
            assertFalse(vm.state.value.streaming)
            assertEquals(
                listOf("Q", "late"),
                vm.state.value.bubbles
                    .map { it.text },
            )
        }

    @Test
    fun retry_withoutFailure_isNoOp() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            vm.retry()
            advanceUntilIdle()
            assertTrue(source.asked.isEmpty())
        }

    @Test
    fun offline_flagFollowsReachability_andBlocksSend() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            val tracker = launch { vm.trackReachability() }
            advanceUntilIdle()
            assertFalse(vm.state.value.offline)

            source.reachable.value = false
            advanceUntilIdle()
            assertTrue(vm.state.value.offline)
            vm.send("Q")
            advanceUntilIdle()
            assertTrue(source.asked.isEmpty())

            source.reachable.value = true
            advanceUntilIdle()
            assertFalse(vm.state.value.offline)
            vm.send("Q")
            advanceUntilIdle()
            assertEquals(listOf("Q"), source.asked)
            tracker.cancel()
        }

    @Test
    fun reachability_notObservedUntilTracked() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            advanceUntilIdle()
            assertEquals(0, source.subscriptions)

            val job = launch { vm.trackReachability() }
            advanceUntilIdle()
            assertEquals(1, source.subscriptions)

            job.cancel()
            advanceUntilIdle()
            assertEquals(0, source.subscriptions)
        }

    @Test
    fun networkStreamError_signalsAProbe() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            val tracker = launch { vm.trackReachability() }
            advanceUntilIdle()
            vm.send("Q")
            advanceUntilIdle()
            source.stream.emit(ChatEvent.Error(ErrorCode.Internal, ChatEvent.KIND_NETWORK, "gone", retryable = true))
            advanceUntilIdle()
            assertEquals(1, source.signals)
            tracker.cancel()
        }

    @Test
    fun historyNetworkFailure_signalsAProbe() =
        runTest(dispatcher) {
            val source = FakeSource(ApiResult.Failure.Network(java.io.IOException("down")))
            val vm = vm(source)
            val tracker = launch { vm.trackReachability() }
            advanceUntilIdle()
            assertEquals(1, source.signals)
            tracker.cancel()
        }

    @Test
    fun budgetError_doesNotSignalAProbe() =
        runTest(dispatcher) {
            val source = FakeSource()
            val vm = vm(source)
            val tracker = launch { vm.trackReachability() }
            advanceUntilIdle()
            vm.send("Q")
            advanceUntilIdle()
            source.stream.emit(
                ChatEvent.Error(ErrorCode.RateLimited, ChatEvent.KIND_BUDGET, "budget", retryable = false),
            )
            advanceUntilIdle()
            assertEquals(0, source.signals)
            tracker.cancel()
        }
}
