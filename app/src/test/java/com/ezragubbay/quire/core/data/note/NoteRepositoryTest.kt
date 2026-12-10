package com.ezragubbay.quire.core.data.note

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.ezragubbay.quire.core.data.course.FakeBrowseApi
import com.ezragubbay.quire.core.data.course.networkDown
import com.ezragubbay.quire.core.database.QuireDatabase
import com.ezragubbay.quire.core.network.ApiResult
import com.ezragubbay.quire.core.network.NoteDetailDto
import com.ezragubbay.quire.core.network.NoteFetch
import com.ezragubbay.quire.core.network.NoteLinkDto
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NoteRepositoryTest {
    private lateinit var db: QuireDatabase
    private val api = FakeBrowseApi()
    private lateinit var repo: NoteRepository

    @Before
    fun setUp() {
        db =
            Room
                .inMemoryDatabaseBuilder(
                    ApplicationProvider.getApplicationContext<Context>(),
                    QuireDatabase::class.java,
                ).build()
        repo = NoteRepository(db.noteBodyDao(), api)
    }

    @After
    fun tearDown() = db.close()

    private fun fresh(
        markdown: String = "# Hi",
        etag: String? = "\"v1\"",
    ) = ApiResult.Success<NoteFetch>(
        NoteFetch.Fresh(
            NoteDetailDto(
                "n1",
                "slug",
                "Title",
                "2026-11-02T12:00:00Z",
                markdown,
                "# Normalized",
                listOf(NoteLinkDto("Other", "id2", "note"), NoteLinkDto("Nope")),
            ),
            etag,
        ),
    )

    @Test
    fun rendersFromCacheWithTheServerDown() =
        runBlocking {
            api.noteFetches = listOf(fresh(), networkDown)
            assertNull(repo.refresh("c1", "n1"))

            val failure = repo.refresh("c1", "n1")

            assertTrue(failure is ApiResult.Failure.Network)
            val cached = repo.observe("n1").first()!!
            assertEquals("# Hi", cached.markdown)
            assertEquals("# Normalized", cached.bodyNormalized)
            assertEquals(listOf(NoteLink("Other", "id2", "note"), NoteLink("Nope", null, null)), cached.links)
        }

    @Test
    fun notModifiedKeepsTheBodyAndSendsTheStoredEtag() =
        runBlocking {
            api.noteFetches = listOf(fresh(), ApiResult.Success(NoteFetch.NotModified))
            repo.refresh("c1", "n1")

            assertNull(repo.refresh("c1", "n1"))

            assertEquals(listOf(null, "\"v1\""), api.sentEtags)
            assertEquals("# Hi", repo.observe("n1").first()?.markdown)
        }

    @Test
    fun notFoundDeletesTheCachedBody() =
        runBlocking {
            api.noteFetches = listOf(fresh(), ApiResult.Failure.NotFound())
            repo.refresh("c1", "n1")

            val failure = repo.refresh("c1", "n1")

            assertTrue(failure is ApiResult.Failure.NotFound)
            assertNull(repo.observe("n1").first())
        }

    @Test
    fun noCacheSendsNoIfNoneMatch() =
        runBlocking {
            api.noteFetches = listOf(networkDown)
            repo.refresh("c1", "n1")
            assertEquals(listOf<String?>(null), api.sentEtags)
            assertNull(repo.observe("n1").first())
        }

    @Test
    fun aNotModifiedWhoseRowVanished_refetchesTheBody() =
        runBlocking {
            api.noteFetches = listOf(fresh(), ApiResult.Success(NoteFetch.NotModified), fresh())
            repo.refresh("c1", "n1")
            api.beforeNoteReturn = { if (api.sentEtags.size == 2) db.noteBodyDao().delete("n1") }

            assertNull(repo.refresh("c1", "n1"))

            assertEquals(listOf(null, "\"v1\"", null), api.sentEtags)
            assertEquals("# Hi", repo.observe("n1").first()?.markdown)
        }

    @Test
    fun aNotModifiedWithNoCache_refetchesTheBody() =
        runBlocking {
            api.noteFetches = listOf(ApiResult.Success(NoteFetch.NotModified), fresh())

            assertNull(repo.refresh("c1", "n1"))

            assertEquals(listOf<String?>(null, null), api.sentEtags)
            assertEquals("# Hi", repo.observe("n1").first()?.markdown)
        }

    @Test
    fun aNotModifiedTwiceWithNoRow_failsInsteadOfLoadingForever() =
        runBlocking {
            api.noteFetches = listOf(ApiResult.Success(NoteFetch.NotModified))

            val failure = repo.refresh("c1", "n1")

            assertTrue(failure is ApiResult.Failure.Server)
            assertEquals(304, (failure as ApiResult.Failure.Server).httpCode)
            assertEquals(2, api.sentEtags.size)
            assertNull(repo.observe("n1").first())
        }
}
