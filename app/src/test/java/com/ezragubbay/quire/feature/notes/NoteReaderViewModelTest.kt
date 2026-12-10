package com.ezragubbay.quire.feature.notes

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.ezragubbay.quire.core.data.course.FakeBrowseApi
import com.ezragubbay.quire.core.data.course.networkDown
import com.ezragubbay.quire.core.data.note.NoteRepository
import com.ezragubbay.quire.core.database.QuireDatabase
import com.ezragubbay.quire.core.markdown.NoteBlock
import com.ezragubbay.quire.core.network.ApiResult
import com.ezragubbay.quire.core.network.NoteDetailDto
import com.ezragubbay.quire.core.network.NoteFetch
import com.ezragubbay.quire.core.network.NoteLinkDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NoteReaderViewModelTest {
    private lateinit var db: QuireDatabase
    private val store = ViewModelStore()
    private val api = FakeBrowseApi()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db =
            Room
                .inMemoryDatabaseBuilder(
                    ApplicationProvider.getApplicationContext<Context>(),
                    QuireDatabase::class.java,
                ).build()
    }

    @After
    fun tearDown() {
        // Cancels every viewModelScope (and so the Room collectors) before the database goes away.
        store.clear()
        db.close()
        Dispatchers.resetMain()
    }

    private fun fresh(markdown: String = "# Hello") =
        ApiResult.Success<NoteFetch>(NoteFetch.Fresh(NoteDetailDto("n1", "s", "Title", "t", markdown), "\"v1\""))

    private fun freshWith(
        markdown: String,
        normalized: String?,
    ) = ApiResult.Success<NoteFetch>(
        NoteFetch.Fresh(
            NoteDetailDto(
                "n1",
                "s",
                "Title",
                "t",
                markdown,
                normalized,
                listOf(NoteLinkDto("Other", "id2", "note")),
            ),
            "\"v1\"",
        ),
    )

    private var created = 0

    private fun vm() =
        NoteReaderViewModel(
            SavedStateHandle(mapOf("courseSlug" to "c1", "noteId" to "n1")),
            NoteRepository(db.noteBodyDao(), api),
        ).also { store.put("vm${created++}", it) }

    private suspend fun NoteReaderViewModel.until(predicate: (NoteReaderUiState) -> Boolean): NoteReaderUiState =
        withTimeout(TIMEOUT_MS) { state.first(predicate) }

    @Test
    fun noCacheThenNetworkShowsReady() =
        runBlocking {
            api.noteFetches = listOf(fresh())
            val ready = vm().until { it is NoteReaderUiState.Ready && !it.refreshing } as NoteReaderUiState.Ready
            assertEquals("Title", ready.title)
            assertFalse(ready.stale)
        }

    @Test
    fun offlineWithCacheIsReadyAndStale() =
        runBlocking {
            api.noteFetches = listOf(fresh(), networkDown)
            vm().until { it is NoteReaderUiState.Ready && !it.refreshing }

            val ready = vm().until { it is NoteReaderUiState.Ready && it.stale } as NoteReaderUiState.Ready

            assertEquals("Title", ready.title)
        }

    @Test
    fun offlineWithoutCacheIsError() =
        runBlocking {
            api.noteFetches = listOf(networkDown)
            assertEquals(NoteReaderUiState.Error, vm().until { it !is NoteReaderUiState.Loading })
        }

    @Test
    fun retryAndPullToRefreshCallRefreshAgain() =
        runBlocking {
            api.noteFetches = listOf(networkDown, fresh(), ApiResult.Success(NoteFetch.NotModified))
            val vm = vm()
            vm.until { it is NoteReaderUiState.Error }

            vm.retry()
            vm.until { it is NoteReaderUiState.Ready && !it.refreshing }
            vm.refresh()
            withTimeout(TIMEOUT_MS) {
                while (api.sentEtags.size < 3) kotlinx.coroutines.yield()
            }

            assertEquals(listOf(null, null, "\"v1\""), api.sentEtags)
            assertTrue(vm.state.value is NoteReaderUiState.Ready)
        }

    @Test
    fun rendersTheNormalizedBodyAndKeepsWikiLinksTappable() =
        runBlocking {
            api.noteFetches = listOf(freshWith("RAW-SENTINEL [[Other]]", "NORMALIZED \$x\$ [[Other]]"))
            val ready = vm().until { it is NoteReaderUiState.Ready && !it.refreshing } as NoteReaderUiState.Ready
            val text = (ready.blocks.single() as NoteBlock.Text).markdown
            assertTrue(text.contains("NORMALIZED \$\$x\$\$"))
            assertFalse(text.contains("RAW-SENTINEL"))
            assertTrue(text.contains("[Other](quire-wiki:Other)"))
        }

    @Test
    fun nullNormalizedBodyFallsBackToTheRawPipeline() =
        runBlocking {
            api.noteFetches = listOf(freshWith("RAW \\(x\\) [[Other]]", null))
            val ready = vm().until { it is NoteReaderUiState.Ready && !it.refreshing } as NoteReaderUiState.Ready
            val text = (ready.blocks.single() as NoteBlock.Text).markdown
            assertTrue(text.contains("RAW \$\$x\$\$"))
            assertTrue(text.contains("[Other](quire-wiki:Other)"))
        }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
