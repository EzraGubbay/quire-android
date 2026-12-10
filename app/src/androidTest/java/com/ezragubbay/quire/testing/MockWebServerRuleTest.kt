package com.ezragubbay.quire.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.Description
import org.junit.runners.model.MultipleFailureException
import org.junit.runners.model.Statement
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
    fun exactMethodRoute_beatsAMethodAgnosticOne_inEitherRegistrationOrder() {
        server.serveFixture("ping", "harness-ping.json", code = 201, method = "GET")
        server.serveFixture("ping", "harness-ping.json", code = 202, method = null)
        assertEquals(201, get("/ping").first)

        server.serveFixture("pong", "harness-ping.json", code = 202, method = null)
        server.serveFixture("pong", "harness-ping.json", code = 201, method = "GET")
        assertEquals(201, get("/pong").first)
    }

    @Test
    fun methodFilter_fallsThroughToTheQueue() {
        server.serveFixture("ping", "harness-ping.json", method = "POST")
        server.enqueueFixture("harness-ping.json", code = 202)

        assertEquals(202, get("/ping").first)
        server.awaitServedOrFail("ping")
    }

    @Test
    fun unmatchedRequest_isAnsweredAtOnce_andFailsTheTestNamingMethodAndPath() {
        var body = ""
        val failure =
            isolated { rule ->
                val (code, text) = get(rule, "/nope?x=1")
                assertEquals(500, code)
                body = text
            }

        assertTrue("body names the request: $body", body.contains("GET /nope"))
        assertTrue(failure is AssertionError)
        assertTrue(failure!!.message!!.contains("GET /nope"))
        assertFalse(failure.message!!.contains("x=1"))
    }

    @Test
    fun emptiedQueue_thenUnmatched() {
        var second = 0
        val failure =
            isolated { rule ->
                rule.enqueueFixture("harness-ping.json")
                assertEquals(200, get(rule, "/ping").first)
                second = get(rule, "/ping").first
            }

        assertEquals(500, second)
        assertNotNull(failure)
        assertTrue(failure!!.message!!.contains("GET /ping"))
    }

    @Test
    fun failOnUnmatchedFalse_stillAnswersFast_butDoesNotFail() {
        var code = 0
        val failure = isolated(failOnUnmatched = false) { rule -> code = get(rule, "/nope").first }

        assertNull(failure)
        assertEquals(500, code)
    }

    @Test
    fun bodyFailure_andStrays_areBothReported() {
        val failure =
            isolated { rule ->
                get(rule, "/nope")
                error("body failed")
            }

        val all = (failure as MultipleFailureException).failures
        assertTrue(all.any { it is IllegalStateException && it.message == "body failed" })
        assertTrue(all.any { it is AssertionError && it.message!!.contains("GET /nope") })
    }

    /** Runs [body] against a standalone rule and returns what its teardown threw, so that failure can be asserted. */
    private fun isolated(
        failOnUnmatched: Boolean = true,
        body: (MockWebServerRule) -> Unit,
    ): Throwable? {
        val rule = MockWebServerRule(failOnUnmatched = failOnUnmatched)
        val statement =
            object : Statement() {
                override fun evaluate() = body(rule)
            }
        return runCatching { rule.apply(statement, Description.EMPTY).evaluate() }.exceptionOrNull()
    }

    private fun MockWebServerRule.awaitServedOrFail(path: String) {
        try {
            awaitServed(path, timeoutSeconds = 1)
            fail("a POST route must not answer a GET")
        } catch (_: IllegalStateException) {
            // expected: never served
        }
    }

    private fun get(path: String): Pair<Int, String> = get(server, path)

    private fun get(
        rule: MockWebServerRule,
        path: String,
    ): Pair<Int, String> {
        val conn = java.net.URL(rule.baseUrl + path.removePrefix("/")).openConnection() as HttpURLConnection
        // A regression (an unmatched request blocking on the empty queue) times out instead of hanging.
        conn.readTimeout = READ_TIMEOUT_MS
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            code to stream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val READ_TIMEOUT_MS = 2000
    }
}
