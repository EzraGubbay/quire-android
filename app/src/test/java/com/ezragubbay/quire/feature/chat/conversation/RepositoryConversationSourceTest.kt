package com.ezragubbay.quire.feature.chat.conversation

import com.ezragubbay.quire.core.data.chat.ChatRepository
import com.ezragubbay.quire.core.network.ChatStreamApi
import com.ezragubbay.quire.core.network.ChatStreamer
import com.ezragubbay.quire.core.network.DeviceConnectivity
import com.ezragubbay.quire.core.network.FakeServerConfig
import com.ezragubbay.quire.core.network.FakeTokenProvider
import com.ezragubbay.quire.core.network.NetworkOptions
import com.ezragubbay.quire.core.network.PostMessageRequest
import com.ezragubbay.quire.core.network.PostMessageRetryRequest
import com.ezragubbay.quire.core.network.QuireClientFactory
import com.ezragubbay.quire.core.network.SessionEvents
import com.ezragubbay.quire.core.network.fixtureResponse
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Call

/** Covers the real reachability probe (`GET /me`) behind [RepositoryConversationSource]. */
class RepositoryConversationSourceTest {
    private val noFailures = MutableSharedFlow<Unit>()

    private lateinit var server: MockWebServer
    private lateinit var source: RepositoryConversationSource

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        val config = FakeServerConfig(server.url("/").toString())
        val tokens = FakeTokenProvider("t")
        val options = NetworkOptions(allowCleartextLocal = true)
        val client = QuireClientFactory.create(config, tokens, SessionEvents(), options)
        val chatApi =
            QuireClientFactory.chatApi(
                QuireClientFactory.okHttpClient(config, tokens, SessionEvents(), options),
            )
        val connectivity =
            object : DeviceConnectivity {
                override val online = MutableStateFlow(true)
            }
        source = RepositoryConversationSource(ChatRepository(chatApi, ChatStreamer(NoStream)), client, connectivity)
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    @Test
    fun meOk_isReachable() =
        runBlocking {
            server.enqueue(fixtureResponse("getMe.200.json"))
            assertTrue(source.observeReachable(noFailures).first())
            assertEquals("/api/mobile/v1/me", server.takeRequest().path)
        }

    @Test
    fun unauthorized_isStillReachable() =
        runBlocking {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            assertTrue(source.observeReachable(noFailures).first())
        }

    @Test
    fun serverDown_isUnreachable() =
        runBlocking {
            server.shutdown()
            assertFalse(source.observeReachable(noFailures).first())
        }

    private object NoStream : ChatStreamApi {
        override fun ask(
            courseSlug: String,
            threadId: String,
            body: PostMessageRequest,
            idempotencyKey: String?,
        ): Call<ResponseBody> = error("not used")

        override fun retryLast(
            courseSlug: String,
            threadId: String,
            body: PostMessageRetryRequest,
        ): Call<ResponseBody> = error("not used")
    }
}
