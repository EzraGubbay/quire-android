package com.ezragubbay.quire.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.net.HttpURLConnection

class MockWebServerRuleTest {
    @get:Rule
    val server = MockWebServerRule()

    @Test
    fun servesFixtureBodyFromAssets() {
        server.enqueueFixture("harness-ping.json")

        val (code, body) = get("/ping")

        assertEquals(200, code)
        assertEquals("""{"status":"ok"}""", body.trim())
    }

    @Test
    fun enqueueFixtureHonoursStatusCodeAndRecordsRequest() {
        server.enqueueFixture("harness-ping.json", code = 503)

        val (code, _) = get("/ping")

        assertEquals(503, code)
        assertEquals("/ping", server.takeRequest().path)
        assertTrue(server.baseUrl.startsWith("http://"))
    }

    @Test
    fun routeAnswersRepeatedRequests_withoutTouchingTheQueue() {
        server.serveFixture("ping", "harness-ping.json")

        assertEquals(200, get("/ping").first)
        assertEquals(200, get("/ping").first)
        assertEquals(2, server.server.requestCount)
        server.awaitServed("ping", times = 2)
    }

    @Test
    fun routeWinsOnlyForItsOwnPath_unroutedRequestTakesTheQueueHead() {
        server.serveFixture("courses", "harness-ping.json")
        server.enqueueFixture("harness-ping.json", code = 202)

        assertEquals(202, get("/other").first)
        assertEquals(200, get("/courses").first)
    }

    @Test
    fun queryStringIsIgnored_andALongerPathDoesNotMatchAShorterRoute() {
        server.serveFixture("courses", "harness-ping.json")
        server.enqueueFixture("harness-ping.json", code = 202)

        assertEquals(200, get("/courses?sort=name").first)
        assertEquals(202, get("/courses/x/files").first)
    }

    @Test
    fun replacingARoute_changesTheAnswer_andTheLongestPathWins() {
        server.serveFixture("courses/x", "harness-ping.json")
        server.serveFixture("courses/x/files", "harness-ping.json", code = 201)
        assertEquals(200, get("/courses/x").first)
        assertEquals(201, get("/courses/x/files").first)

        server.serveFixture("courses/x", "harness-ping.json", code = 404)
        assertEquals(404, get("/courses/x").first)
    }

    @Test
    fun methodFilter_fallsThroughToTheQueue() {
        server.serveFixture("ping", "harness-ping.json", method = "POST")
        server.enqueueFixture("harness-ping.json", code = 202)

        assertEquals(202, get("/ping").first)
        server.awaitServedOrFail("ping")
    }

    private fun MockWebServerRule.awaitServedOrFail(path: String) {
        try {
            awaitServed(path, timeoutSeconds = 1)
            fail("a POST route must not answer a GET")
        } catch (_: IllegalStateException) {
            // expected: never served
        }
    }

    private fun get(path: String): Pair<Int, String> {
        val conn = java.net.URL(server.baseUrl + path.removePrefix("/")).openConnection() as HttpURLConnection
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            code to stream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
