package com.ezragubbay.quire.core.network

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MeLimitsCallbackTest {
    private lateinit var server: MockWebServer
    private val seen = mutableListOf<LimitsDto?>()
    private lateinit var client: QuireClient

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        client =
            QuireClientFactory.create(
                FakeServerConfig(server.url("/").toString()),
                FakeTokenProvider("t"),
                SessionEvents(),
                NetworkOptions(allowCleartextLocal = true),
                onMe = { seen += it.limits },
            )
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun successfulMeReportsTheServerLimits() {
        server.enqueue(fixtureResponse("getMe.200.json"))

        assertTrue(runBlocking { client.me() } is ApiResult.Success)

        assertEquals(listOf<LimitsDto?>(LimitsDto(104857600L, 2097152L)), seen)
    }

    @Test
    fun failedMeDoesNotCallBack() {
        server.enqueue(fixtureResponse("error.unauthorized.json", 401))

        assertTrue(runBlocking { client.me() } is ApiResult.Failure)

        assertTrue(seen.isEmpty())
    }
}
