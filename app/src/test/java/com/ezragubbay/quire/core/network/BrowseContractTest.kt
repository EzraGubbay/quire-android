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

class BrowseContractTest {
    private val json = QuireJson
    private lateinit var server: MockWebServer
    private lateinit var client: QuireClient

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        val config = FakeServerConfig(server.url("/").toString())
        client =
            QuireClientFactory.create(
                config,
                FakeTokenProvider("t"),
                SessionEvents(),
                NetworkOptions(allowCleartextLocal = true),
            )
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun courseSummaryDecodes() {
        val all = json.decodeFromString<List<CourseSummaryDto>>(fixture("listCourses.200.json"))
        val dto = all[0]
        assertEquals("signals-and-systems", dto.slug)
        assertEquals("044130", dto.code)
        assertEquals("Winter 2026", dto.semester)
        assertEquals(12, dto.fileCount)
        assertEquals(SemesterKeyDto(2026, "winter", 20261), dto.semesterKey)
        assertEquals(20271, all[1].semesterKey?.sortKey)
        assertNull(all[2].semesterKey)
    }

    @Test
    fun courseDetailDecodesCounts() {
        val dto = json.decodeFromString<CourseDetailDto>(fixture("getCourse.200.json"))
        assertEquals(13, dto.counts.sessions["lecture"])
        assertEquals(5, dto.counts.files["homework"])
        assertEquals(4, dto.counts.notes)
        assertEquals(20261, dto.semesterKey?.sortKey)
    }

    @Test
    fun sessionDecodes() {
        val dto = json.decodeFromString<List<CourseSessionDto>>(fixture("listSessions.200.json")).single()
        assertEquals("lecture", dto.kind)
        assertEquals(3, dto.number)
        assertEquals("2026-11-02", dto.date)
        assertEquals(1, dto.fileIds.size)
        assertEquals("0d6f6c3e-4f5a-4b0b-8f0e-9a6b1d2c3e4f", dto.noteId)
    }

    @Test
    fun fileDecodesSessionAndFlags() {
        val all = json.decodeFromString<List<CourseFileDto>>(fixture("listFiles.200.json"))
        assertEquals(listOf(0, 1), all.map { it.order })
        val dto = all[0]
        assertEquals("lecture", dto.type)
        assertEquals(3, dto.session?.number)
        assertNull(dto.folder)
        assertEquals(1_048_576L, dto.sizeBytes)
        assertTrue(dto.hasPdf && dto.hasOriginal && !dto.hasMarkdown)
        assertEquals("2026-11-02T09:30:00Z", dto.updatedAt)
    }

    @Test
    fun noteDecodes() {
        val dto = json.decodeFromString<List<NoteDto>>(fixture("listNotes.200.json")).single()
        assertEquals("lecture-3-notes", dto.slug)
        assertEquals("lecture", dto.session?.kind)
        assertEquals(3, dto.session?.number)
    }

    @Test
    fun noteDetailDecodesLinksAndBody() {
        val dto = json.decodeFromString<NoteDetailDto>(fixture("getNote.200.json"))
        assertEquals(3, dto.links.size)
        assertEquals("note", dto.links[0].kind)
        assertEquals("document", dto.links[1].kind)
        assertNull(dto.links[2].resolvedId)
        assertNull(dto.links[2].kind)
        assertTrue(dto.bodyNormalized!!.contains("$$\n"))
    }

    @Test
    fun clientHitsBrowseEndpoints() {
        listOf(
            "listCourses.200.json" to "/api/mobile/v1/courses",
            "getCourse.200.json" to "/api/mobile/v1/courses/signals-and-systems",
            "listSessions.200.json" to "/api/mobile/v1/courses/signals-and-systems/sessions",
            "listFiles.200.json" to "/api/mobile/v1/courses/signals-and-systems/files",
            "listNotes.200.json" to "/api/mobile/v1/courses/signals-and-systems/notes",
        ).forEach { (fixture, _) -> server.enqueue(fixtureResponse(fixture)) }
        runBlocking {
            assertTrue(client.courses() is ApiResult.Success)
            assertTrue(client.course("signals-and-systems") is ApiResult.Success)
            assertTrue(client.sessions("signals-and-systems") is ApiResult.Success)
            assertTrue(client.files("signals-and-systems") is ApiResult.Success)
            assertTrue(client.notes("signals-and-systems") is ApiResult.Success)
        }
        val paths = (1..5).map { server.takeRequest().path }
        assertEquals(
            listOf(
                "/api/mobile/v1/courses",
                "/api/mobile/v1/courses/signals-and-systems",
                "/api/mobile/v1/courses/signals-and-systems/sessions",
                "/api/mobile/v1/courses/signals-and-systems/files",
                "/api/mobile/v1/courses/signals-and-systems/notes",
            ),
            paths,
        )
    }

    @Test
    fun conditionalNoteFetchHandlesEtagAnd304() {
        server.enqueue(fixtureResponse("getNote.200.json").setHeader("ETag", "\"v1\""))
        server.enqueue(MockResponse().setResponseCode(304))
        server.enqueue(fixtureResponse("error.not_found.json", 404))
        runBlocking {
            val first = client.noteIfChanged("c", "n", null) as ApiResult.Success
            val fresh = first.value as NoteFetch.Fresh
            assertEquals("\"v1\"", fresh.etag)
            assertEquals("lecture-3-notes", fresh.note.slug)
            assertNull(server.takeRequest().getHeader("If-None-Match"))

            val second = client.noteIfChanged("c", "n", "\"v1\"") as ApiResult.Success
            assertEquals(NoteFetch.NotModified, second.value)
            assertEquals("\"v1\"", server.takeRequest().getHeader("If-None-Match"))

            assertTrue(client.noteIfChanged("c", "n", null) is ApiResult.Failure.NotFound)
        }
    }

    @Test
    fun unknownCourseMapsToNotFound() {
        server.enqueue(fixtureResponse("error.not_found.json", 404))
        assertTrue(runBlocking { client.course("nope") } is ApiResult.Failure.NotFound)
    }
}
