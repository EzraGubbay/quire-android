package com.ezragubbay.quire.core.network

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChatApiTest {
    private lateinit var server: MockWebServer
    private lateinit var client: ChatApi

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        client =
            QuireClientFactory.chatApi(
                QuireClientFactory.okHttpClient(
                    FakeServerConfig(server.url("/").toString()),
                    FakeTokenProvider("t"),
                    SessionEvents(),
                    NetworkOptions(allowCleartextLocal = true),
                ),
            )
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun recentAndCourseThreadsDecode() =
        runBlocking {
            server.enqueue(fixtureResponse("listRecentThreads.200.json"))
            val recent = (client.recentThreads(10) as ApiResult.Success).value
            assertEquals(1, recent.size)
            assertNull(recent[0].documentId)
            assertEquals("New chat", recent[0].title)
            assertEquals("/api/mobile/v1/threads?limit=10", server.takeRequest().path)

            server.enqueue(fixtureResponse("listThreads.200.json"))
            val doc = (client.courseThreads("sig", "doc1") as ApiResult.Success).value
            assertEquals("6f1c2a52-8b0e-4c6a-9d63-2a3a7c1d9e10", doc.single().documentId)
            assertEquals("/api/mobile/v1/courses/sig/threads?documentId=doc1", server.takeRequest().path)
        }

    @Test
    fun createThreadPostsBodyAndDecodes201() =
        runBlocking {
            server.enqueue(fixtureResponse("createThread.201.json", code = 201))
            val t = (client.createThread("sig", "Hi") as ApiResult.Success).value
            assertEquals("New chat", t.title)
            val req = server.takeRequest()
            assertEquals("POST", req.method)
            assertEquals("""{"title":"Hi"}""", req.body.readUtf8())
        }

    @Test
    fun fileThreadPostsToTheFileAndDecodes200And201() =
        runBlocking {
            server.enqueue(fixtureResponse("getOrCreateFileThread.200.json"))
            server.enqueue(fixtureResponse("getOrCreateFileThread.201.json", code = 201))
            server.enqueue(fixtureResponse("error.not_found.json", code = 404))
            repeat(2) {
                val t = (client.fileThread("sig", "f1") as ApiResult.Success).value
                assertEquals("7b1e4c2a-5d3f-4a8b-9c6e-2f1d0a9b8c7e", t.documentId)
                val req = server.takeRequest()
                assertEquals("POST", req.method)
                assertEquals("/api/mobile/v1/courses/sig/files/f1/thread", req.path)
                assertEquals(0L, req.bodySize)
            }
            assertTrue(client.fileThread("sig", "f1") is ApiResult.Failure.NotFound)
        }

    @Test
    fun messagesDecodeCitationsWithoutHref() =
        runBlocking {
            server.enqueue(fixtureResponse("listMessages.200.json"))
            val msgs = (client.messages("sig", "t1") as ApiResult.Success).value
            assertEquals(listOf("user", "assistant", "user", "assistant"), msgs.map { it.role })
            assertEquals(7, msgs[1].citations.single().pageNo)
            assertNull(msgs[0].error)
            assertNull(msgs[0].failure)
            val f = msgs[3].failure!!
            assertEquals("rate_limited", f.code)
            assertEquals(false, f.retryable)
            assertEquals("budget", f.kind)
            assertEquals("", msgs[3].content)
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("[]"))
            assertTrue((client.messages("sig", "t1") as ApiResult.Success).value.isEmpty())
        }

    @Test
    fun deleteThread204IsSuccess() =
        runBlocking {
            server.enqueue(MockResponse().setResponseCode(204))
            assertTrue(client.deleteThread("sig", "t1") is ApiResult.Success)
        }
}
