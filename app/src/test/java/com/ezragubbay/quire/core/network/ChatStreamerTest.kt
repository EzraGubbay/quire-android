package com.ezragubbay.quire.core.network

import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import okio.ForwardingSource
import okio.Timeout
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ChatStreamerTest {
    private lateinit var server: MockWebServer
    private lateinit var streamer: ChatStreamer

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        streamer = streamer(60_000L)
    }

    private fun streamer(
        idle: Long = 60_000L,
        backoff: List<Long> = FAST,
    ) = ChatStreamer(
        QuireClientFactory.chatStreamApi(
            FakeServerConfig(server.url("/").toString()),
            FakeTokenProvider("tok"),
            SessionEvents(),
            NetworkOptions(allowCleartextLocal = true),
            idle,
        ),
        backoff,
    )

    @After
    fun tearDown() = server.shutdown()

    private fun ndjson(
        name: String,
        throttle: Boolean = false,
    ) = MockResponse()
        .setHeader("Content-Type", "application/x-ndjson")
        .setChunkedBody(fixture(name), 16)
        .also { if (throttle) it.throttleBody(16, 20, TimeUnit.MILLISECONDS) }

    @Test
    fun normalStreamSendsQuestionAndIdempotencyKey() =
        runBlocking {
            server.enqueue(ndjson("postMessage.200.normal.ndjson"))
            val events = streamer.ask("sig", "t1", "What is convolution?", KEY).toList()
            assertEquals(listOf("User", "Delta", "Delta", "Done"), events.map { it::class.simpleName })
            val req = server.takeRequest()
            assertEquals("/api/mobile/v1/courses/sig/threads/t1/messages", req.path)
            assertEquals("Bearer tok", req.getHeader("Authorization"))
            assertEquals(KEY, req.getHeader("Idempotency-Key"))
            assertEquals("""{"question":"What is convolution?"}""", req.body.readUtf8())
        }

    @Test
    fun nullKeySendsNoHeader() =
        runBlocking {
            server.enqueue(ndjson("postMessage.200.normal.ndjson"))
            streamer.ask("sig", "t1", "q", null).toList()
            assertEquals(null, server.takeRequest().getHeader("Idempotency-Key"))
        }

    @Test
    fun replayStreamYieldsUserThenDone() =
        runBlocking {
            server.enqueue(ndjson("postMessage.200.replay.ndjson").setHeader("Idempotent-Replayed", "true"))
            val events = streamer.ask("sig", "t1", "What is convolution?", KEY).toList()
            assertEquals(listOf("User", "Done"), events.map { it::class.simpleName })
            assertEquals(
                "Convolution slides one signal over another [1].",
                (events.last() as ChatEvent.Done).message.content,
            )
        }

    @Test
    fun retryLastSendsRetryBodyWithoutKey() =
        runBlocking {
            server.enqueue(ndjson("postMessage.200.normal.ndjson"))
            val events = streamer.retryLast("sig", "t1").toList()
            assertEquals(listOf("User", "Delta", "Delta", "Done"), events.map { it::class.simpleName })
            val req = server.takeRequest()
            assertEquals("/api/mobile/v1/courses/sig/threads/t1/messages", req.path)
            assertEquals("""{"retry":true}""", req.body.readUtf8())
            assertEquals(null, req.getHeader("Idempotency-Key"))
        }

    @Test
    fun deltasArriveIncrementallyBeforeStreamEnds() =
        runBlocking {
            server.enqueue(ndjson("postMessage.200.normal.ndjson", throttle = true))
            streamer.ask("sig", "t1", "q", KEY).test(timeout = kotlin.time.Duration.parse("10s")) {
                assertTrue(awaitItem() is ChatEvent.User)
                assertEquals("Convolution slides ", (awaitItem() as ChatEvent.Delta).text)
                assertEquals("one signal over another [1].", (awaitItem() as ChatEvent.Delta).text)
                assertTrue(awaitItem() is ChatEvent.Done)
                awaitComplete()
            }
        }

    @Test
    fun budgetErrorEmittedAsTerminalError() =
        runBlocking {
            server.enqueue(ndjson("postMessage.200.error-budget.ndjson"))
            val last = streamer.ask("sig", "t1", "q", KEY).toList().last() as ChatEvent.Error
            assertEquals(ErrorCode.RateLimited, last.code)
            assertFalse(last.retryable)
        }

    @Test
    fun preStream503EnvelopeBecomesAiUnavailableError() =
        runBlocking {
            server.enqueue(MockResponse().setResponseCode(503).setBody(fixture("error.ai_unavailable.json")))
            val events = streamer.ask("sig", "t1", "q", KEY).toList()
            val e = events.single() as ChatEvent.Error
            assertEquals(ErrorCode.AiUnavailable, e.code)
            assertFalse(e.retryable)
        }

    @Test
    fun preStreamEnvelopeWithoutRetryableUsesLegacyRule() =
        runBlocking {
            server.enqueue(
                MockResponse().setResponseCode(503).setBody("""{"error":{"code":"ai_unavailable","message":"m"}}"""),
            )
            val e = streamer.ask("sig", "t1", "q", KEY).toList().single() as ChatEvent.Error
            assertEquals(ErrorCode.AiUnavailable, e.code)
            assertTrue(e.retryable)
        }

    @Test
    fun preStreamNonJsonBodyIsRetryable() =
        runBlocking {
            server.enqueue(MockResponse().setResponseCode(502).setBody("<html>bad gateway</html>"))
            val e = streamer.ask("sig", "t1", "q", KEY).toList().single() as ChatEvent.Error
            assertEquals(ErrorCode.Internal, e.code)
            assertTrue(e.retryable)
        }

    @Test
    fun preStream429MapsRateLimitedRetryable() =
        runBlocking {
            server.enqueue(MockResponse().setResponseCode(429).setBody(fixture("error.rate_limited.json")))
            val e = streamer(backoff = emptyList()).ask("sig", "t1", "q", KEY).toList().single() as ChatEvent.Error
            assertEquals(ErrorCode.RateLimited, e.code)
            assertTrue(e.retryable)
        }

    private fun busy() = MockResponse().setResponseCode(429).setBody(fixture("error.rate_limited.json"))

    @Test
    fun preStream429BacksOffAndResendsSameRequest() =
        runBlocking {
            server.enqueue(busy())
            server.enqueue(busy())
            server.enqueue(ndjson("postMessage.200.normal.ndjson"))
            val events = streamer.ask("sig", "t1", "q", KEY).toList()
            assertEquals(listOf("User", "Delta", "Delta", "Done"), events.map { it::class.simpleName })
            assertEquals(3, server.requestCount)
            repeat(3) {
                val req = server.takeRequest()
                assertEquals(KEY, req.getHeader("Idempotency-Key"))
                assertEquals("""{"question":"q"}""", req.body.readUtf8())
            }
        }

    @Test
    fun preStream429GivesUpAfterTheSchedule() =
        runBlocking {
            repeat(5) { server.enqueue(busy()) }
            val e = streamer.ask("sig", "t1", "q", KEY).toList().single() as ChatEvent.Error
            assertEquals(ErrorCode.RateLimited, e.code)
            assertTrue(e.retryable)
            assertEquals(5, server.requestCount)
        }

    @Test
    fun preStream429NotRetryableIsNotResent() =
        runBlocking {
            server.enqueue(
                MockResponse()
                    .setResponseCode(429)
                    .setBody("""{"error":{"code":"rate_limited","message":"m","retryable":false}}"""),
            )
            val e = streamer.ask("sig", "t1", "q", KEY).toList().single() as ChatEvent.Error
            assertFalse(e.retryable)
            assertEquals(1, server.requestCount)
        }

    @Test
    fun retryLastBacksOffToo() =
        runBlocking {
            server.enqueue(busy())
            server.enqueue(ndjson("postMessage.200.normal.ndjson"))
            val events = streamer.retryLast("sig", "t1").toList()
            assertEquals(listOf("User", "Delta", "Delta", "Done"), events.map { it::class.simpleName })
            repeat(2) {
                val req = server.takeRequest()
                assertEquals("""{"retry":true}""", req.body.readUtf8())
                assertEquals(null, req.getHeader("Idempotency-Key"))
            }
        }

    @Test
    fun midStreamRateLimitedErrorIsNotResent() =
        runBlocking {
            server.enqueue(ndjson("postMessage.200.error-budget.ndjson"))
            val last = streamer.ask("sig", "t1", "q", KEY).toList().last() as ChatEvent.Error
            assertEquals(ErrorCode.RateLimited, last.code)
            assertEquals(1, server.requestCount)
        }

    @Test
    fun cancellingDuringBackoffSendsNoMoreRequests() =
        runBlocking {
            server.enqueue(busy())
            val result =
                withTimeoutOrNull(500) { streamer(backoff = listOf(60_000L)).ask("sig", "t1", "q", KEY).toList() }
            assertNull(result)
            assertEquals(1, server.requestCount)
        }

    @Test
    fun connectionDropBeforeDoneYieldsRetryableNetworkError() =
        runBlocking {
            val body =
                Buffer().writeUtf8(
                    fixture("postMessage.200.normal.ndjson").lines().take(2).joinToString("\n") + "\n",
                )
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/x-ndjson")
                    .setBody(body)
                    .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END),
            )
            val last = streamer.ask("sig", "t1", "q", KEY).toList().last() as ChatEvent.Error
            assertEquals("network", last.kind)
            assertTrue(last.retryable)
        }

    @Test
    fun idleStreamTripsWatchdogAsNetworkError() =
        runBlocking {
            server.enqueue(
                ndjson("postMessage.200.normal.ndjson").throttleBody(1, 5, TimeUnit.SECONDS),
            )
            val events = withTimeout(10_000) { streamer(300L).ask("sig", "t1", "q", KEY).toList() }
            assertEquals("network", (events.last() as ChatEvent.Error).kind)
        }

    @Test
    fun cancellingCollectorStopsAfterPartial() =
        runBlocking {
            server.enqueue(ndjson("postMessage.200.normal.ndjson", throttle = true))
            streamer.ask("sig", "t1", "q", KEY).test(timeout = kotlin.time.Duration.parse("10s")) {
                assertTrue(awaitItem() is ChatEvent.User)
                assertTrue(awaitItem() is ChatEvent.Delta)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun cancelDuringExecute_cancelsTheCall_andClosesTheBodyThatStillArrives() =
        runBlocking {
            withTimeout(10_000) {
                val fake = BlockingApi()
                val job =
                    launch(Dispatchers.Default) {
                        ChatStreamer(fake, FAST).ask("sig", "t1", "q", KEY).collect {}
                    }
                assertTrue(withContext(Dispatchers.IO) { fake.entered.await(5, TimeUnit.SECONDS) })

                job.cancel()
                // The call is cancelled while execute() is still blocked, not only after it returns.
                while (!fake.cancelled.get()) delay(10)
                fake.release.countDown()
                job.join()

                assertTrue("body must be closed", fake.bodyClosed.get())
            }
        }

    /** A call whose execute() blocks until released and ignores cancel(), recording both. */
    private class BlockingApi : ChatStreamApi {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)
        val bodyClosed = AtomicBoolean(false)

        private val call =
            object : Call<ResponseBody> {
                override fun execute(): Response<ResponseBody> {
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    val source =
                        object : ForwardingSource(Buffer().writeUtf8(fixture("postMessage.200.normal.ndjson"))) {
                            override fun close() {
                                bodyClosed.set(true)
                                super.close()
                            }
                        }
                    val body = source.buffer().asResponseBody("application/x-ndjson".toMediaType(), -1)
                    return Response.success(body)
                }

                override fun enqueue(callback: Callback<ResponseBody>) = error("unused")

                override fun isExecuted() = entered.count == 0L

                override fun cancel() = cancelled.set(true)

                override fun isCanceled() = cancelled.get()

                override fun clone(): Call<ResponseBody> = this

                override fun request(): Request = Request.Builder().url("http://localhost/").build()

                override fun timeout(): Timeout = Timeout.NONE
            }

        override fun ask(
            courseSlug: String,
            threadId: String,
            body: PostMessageRequest,
            idempotencyKey: String?,
        ) = call

        override fun retryLast(
            courseSlug: String,
            threadId: String,
            body: PostMessageRetryRequest,
        ) = call
    }

    private companion object {
        val FAST = listOf(10L, 10L, 10L, 10L)
        const val KEY = "5b0c1d2e-3f40-4a51-8b62-73849a5b6c7d"
    }
}
