package com.ezragubbay.quire.testing

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.QueueDispatcher
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.rules.ExternalResource
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Starts a [MockWebServer] per test and serves JSON fixtures from `androidTest/assets/fixtures/`.
 * Point the app's base URL at [baseUrl] (always ends with `/`).
 *
 * Responses come from two places. Requests whose method and path match a route ([serveFixture],
 * [serveResponse]) are answered by that route, however often and in whatever order they arrive. Every other request
 * takes the head of the response queue (the `enqueue*` helpers); if the queue is empty it is answered 500 at once and
 * the test fails at teardown naming it, so tests must enqueue before they trigger the request. Use routes for
 * requests whose arrival order the app decides (course list and bundle, the session check) and the queue for what
 * needs sequence (content 200/304/404, chat, upload).
 */
class MockWebServerRule(
    private val fixtureDir: String = "fixtures",
    /**
     * Answer the app's launch-time session check (`GET .../me`) with `me.json` outside the response queue, so it
     * cannot consume a response enqueued for a later request. Everything else still comes from the queue.
     * Installed as a route (any method), so a test can replace it with [serveResponse].
     */
    private val answerSessionCheckOutOfBand: Boolean = false,
    /**
     * Fail the test at teardown when a request had no route and no queued response (it is answered 500 either way).
     * An escape hatch for background noise a journey cannot control: set it to false only with a comment naming the
     * stray request.
     */
    private val failOnUnmatched: Boolean = true,
) : ExternalResource() {
    val server = MockWebServer()

    private val routes = ConcurrentHashMap<RouteKey, Route>()

    private val unmatched = ConcurrentLinkedQueue<String>()

    val baseUrl: String get() = server.url("/").toString()

    override fun before() {
        server.dispatcher = RoutingDispatcher()
        if (answerSessionCheckOutOfBand) serveFixture("me", "me.json", method = null)
        server.start()
    }

    override fun after() {
        val strays = unmatched.toList()
        try {
            server.shutdown()
        } finally {
            failOnStrays(strays)
        }
    }

    private fun failOnStrays(strays: List<String>) {
        if (failOnUnmatched && strays.isNotEmpty()) {
            throw AssertionError(
                "MockWebServerRule: ${strays.size} request(s) had no route and no queued response (answered 500): " +
                    strays.distinct().joinToString(", "),
            )
        }
    }

    /**
     * Serve the JSON fixture [name] (relative to the fixture dir) with status [code] for every [method] request
     * whose path ends with `/` + [path] (query string ignored; null [method] matches any). Sticky until replaced:
     * calling this again for the same method and path replaces the route. The longest matching path wins, so
     * `courses/x` does not shadow `courses/x/files`.
     */
    fun serveFixture(
        path: String,
        name: String,
        code: Int = 200,
        method: String? = "GET",
    ) {
        val body = readFixture(name)
        serveResponse(path, method) {
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/json")
                .setBody(body)
        }
    }

    /**
     * Serve [factory]'s response for every [method] request ending in `/` + [path] (see [serveFixture]). The factory
     * runs per request: build a new [MockResponse] each time, never share a body [Buffer] between requests.
     */
    fun serveResponse(
        path: String,
        method: String? = "GET",
        factory: () -> MockResponse,
    ) {
        routes[RouteKey(method, path.trim('/'))] = Route(factory)
    }

    /**
     * Blocks until the routes for [path] (any method) have answered at least [times] requests in total, so a test
     * can prove the app has fetched the old fixture before it swaps a route to the new one.
     */
    fun awaitServed(
        path: String,
        times: Int = 1,
        timeoutSeconds: Long = 5,
    ) {
        val key = path.trim('/')
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
        while (servedCount(key) < times) {
            check(System.nanoTime() < deadline) {
                "Route $path answered ${servedCount(key)} of $times expected requests within ${timeoutSeconds}s"
            }
            Thread.sleep(POLL_MILLIS)
        }
    }

    private fun servedCount(path: String): Int =
        routes.entries.filter { it.key.path == path }.sumOf { it.value.served.get() }

    /** Queue the fixture [name] (relative to the fixture dir) as the next JSON response. */
    fun enqueueFixture(
        name: String,
        code: Int = 200,
    ) {
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/json")
                .setBody(readFixture(name)),
        )
    }

    fun takeRequest(timeoutSeconds: Long = 5): RecordedRequest =
        requireNotNull(server.takeRequest(timeoutSeconds, TimeUnit.SECONDS)) { "No request received" }

    /**
     * Blocks until a request whose path ends with [pathSuffix] has reached the server and returns it, discarding
     * the recorded requests before it, so a test can assert on that request's method, headers or body. It does
     * not order anything: routed requests are answered by their route whenever they arrive.
     */
    fun awaitRequest(
        pathSuffix: String,
        timeoutSeconds: Long = 5,
    ): RecordedRequest {
        while (true) {
            val request =
                requireNotNull(server.takeRequest(timeoutSeconds, TimeUnit.SECONDS)) {
                    "No request ending in $pathSuffix received"
                }
            if (request.path?.endsWith(pathSuffix) == true) return request
        }
    }

    /**
     * Queue an NDJSON fixture [name] as the `application/x-ndjson` body of a streaming response
     * (`POST .../threads/{id}/messages`), mirroring the `mobile-v1` chat contract: one JSON event per
     * line (`user`, zero or more `delta`, then `done` or `error`). The body is delivered **chunked and
     * throttled** ([bytesPerPeriod] every [periodMs]) so the client observes the answer arriving
     * incrementally — the E6 journey asserts the assistant text settling, not a single atomic body.
     * `code` stays `200` even for a mid-stream `error` event (a provider failure after the stream
     * started); pre-stream failures use the JSON error envelope via [enqueueFixture] with a 4xx/5xx code.
     */
    fun enqueueNdjsonFixture(
        name: String,
        code: Int = 200,
        bytesPerPeriod: Long = 16,
        periodMs: Long = 20,
    ) {
        val body = readFixture(name)
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/x-ndjson")
                .setChunkedBody(body, CHUNK_BYTES)
                .throttleBody(bytesPerPeriod, periodMs, TimeUnit.MILLISECONDS),
        )
    }

    /**
     * Queue a binary asset [name] as a full `200` body for the file-content endpoint, mirroring the
     * `mobile-v1` contract: a strong [etag], `Accept-Ranges: bytes`, a length and a
     * `Content-Disposition` filename. Used by the reader journey for the 5-page PDF deck fixture.
     */
    fun enqueuePdfFixture(
        name: String,
        etag: String = "\"pdf-v1\"",
        contentType: String = "application/pdf",
        filename: String = name,
    ) {
        val bytes = readBinaryFixture(name)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", contentType)
                .setHeader("Accept-Ranges", "bytes")
                .setHeader("ETag", etag)
                .setHeader("Content-Disposition", "inline; filename=\"$filename\"")
                .setBody(Buffer().write(bytes)),
        )
    }

    /**
     * Queue a `304 Not Modified` for the file-content endpoint: the answer to a conditional `If-None-Match`
     * revalidation of a cached copy, carrying the [etag] and no body.
     */
    fun enqueueNotModified(etag: String = "\"pdf-v1\"") {
        server.enqueue(MockResponse().setResponseCode(304).setHeader("ETag", etag))
    }

    /**
     * Queue a `206 Partial Content` response carrying the byte range [start]..[endInclusive] of the
     * binary asset [name], echoing `Content-Range` and the strong [etag] so a resumed/`Range` request
     * (the download-engine resume path, QMOB-E5-S1) can be exercised.
     */
    fun enqueuePdfRange(
        name: String,
        start: Int,
        endInclusive: Int,
        etag: String = "\"pdf-v1\"",
        contentType: String = "application/pdf",
    ) {
        val bytes = readBinaryFixture(name)
        val slice = bytes.copyOfRange(start, endInclusive + 1)
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Type", contentType)
                .setHeader("Accept-Ranges", "bytes")
                .setHeader("ETag", etag)
                .setHeader("Content-Range", "bytes $start-$endInclusive/${bytes.size}")
                .setBody(Buffer().write(slice)),
        )
    }

    private class RouteKey(
        val method: String?,
        val path: String,
    ) {
        override fun equals(other: Any?) = other is RouteKey && other.method == method && other.path == path

        override fun hashCode() = 31 * (method?.hashCode() ?: 0) + path.hashCode()
    }

    private class Route(
        val factory: () -> MockResponse,
    ) {
        val served = AtomicInteger()
    }

    /**
     * A [QueueDispatcher] that answers routed requests first, then the queue head; with both empty the request is
     * answered 500 at once and recorded as a stray.
     */
    private inner class RoutingDispatcher : QueueDispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.requestUrl?.encodedPath.orEmpty()
            val route =
                routes.entries
                    .filter { (key, _) ->
                        (key.method == null || key.method == request.method) && path.endsWith("/" + key.path)
                    }
                    // Longest path wins; on a tie an exact-method route beats a method-agnostic (null) one.
                    .maxWithOrNull(compareBy({ it.key.path.length }, { it.key.method != null }))
                    ?.value
            return if (route == null) {
                responseQueue.poll() ?: unmatchedResponse(request)
            } else {
                route.served.incrementAndGet()
                route.factory()
            }
        }
    }

    /** Answers a request nothing can serve at once (a blocked read would hang the test) and records it for teardown. */
    private fun unmatchedResponse(request: RecordedRequest): MockResponse {
        val line = "${request.method} ${request.requestUrl?.encodedPath}"
        unmatched.add(line)
        Log.e(TAG, "no route or queued response for $line")
        // 500, not 404/401: a 401 signs the app out and a 404 on a course detail drops its pins and downloads, either
        // of which would hide the real failure behind a side effect. A 5xx is a transient error everywhere in the app.
        return MockResponse()
            .setResponseCode(500)
            .setHeader("Content-Type", "application/json")
            .setBody(
                """{"error":{"code":"unmatched_request","message":"MockWebServerRule: no route or queued response for $line"}}""",
            )
    }

    private fun readFixture(name: String): String =
        InstrumentationRegistry
            .getInstrumentation()
            .context.assets
            .open("$fixtureDir/$name")
            .bufferedReader()
            .use { it.readText() }

    private fun readBinaryFixture(name: String): ByteArray =
        InstrumentationRegistry
            .getInstrumentation()
            .context.assets
            .open("$fixtureDir/$name")
            .use { it.readBytes() }

    private companion object {
        /** Small HTTP chunk size so an NDJSON body is split across reads (delta events arrive separately). */
        const val CHUNK_BYTES = 16
        const val POLL_MILLIS = 25L
        const val TAG = "MockWebServerRule"
    }
}
