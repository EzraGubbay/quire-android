package com.ezragubbay.quire.feature.chat.ask

import androidx.lifecycle.SavedStateHandle
import com.ezragubbay.quire.core.network.ApiResult
import com.ezragubbay.quire.core.network.ThreadDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AskAboutDocumentViewModelTest {
    private class FakeSource : DocumentThreadSource {
        val calls = mutableListOf<Pair<String, String>>()
        var title: String? = "Cached title"
        var result: ApiResult<ThreadDto> = ApiResult.Success(THREAD)
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun fileThread(
            slug: String,
            fileId: String,
        ): ApiResult<ThreadDto> {
            calls += slug to fileId
            gate?.await()
            return result
        }

        override suspend fun cachedTitle(
            slug: String,
            fileId: String,
        ) = title
    }

    private val source = FakeSource()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() =
        AskAboutDocumentViewModel(SavedStateHandle(mapOf("courseSlug" to "c", "fileId" to "f")), source)

    @Test
    fun successEmitsOneRequestWithTheCachedTitle() =
        runTest {
            val vm = viewModel()
            vm.ask()
            assertEquals(AskRequest("c", "t1", "Cached title"), vm.requests.first())
            assertEquals(listOf("c" to "f"), source.calls)
        }

    @Test
    fun missingCachedTitleFallsBackToTheThreadTitle() =
        runTest {
            source.title = null
            val vm = viewModel()
            vm.ask()
            assertEquals("Thread title", vm.requests.first().documentTitle)
        }

    @Test
    fun secondAskWhileFirstIsInFlightDoesNotCallTheServerTwice() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            source.gate = gate
            val vm = viewModel()
            vm.ask()
            vm.ask()
            assertEquals(1, source.calls.size)
            gate.complete(Unit)
            assertEquals("t1", vm.requests.first().threadId)
        }

    @Test
    fun failureEmitsNoRequestAndAllowsAnotherAsk() =
        runTest {
            source.result = ApiResult.Failure.NotFound()
            val vm = viewModel()
            vm.ask()
            vm.ask()
            assertEquals(2, source.calls.size)
        }

    private companion object {
        val THREAD = ThreadDto("t1", "c", "Thread title", "f", "2026-11-03T10:00:00Z", "2026-11-03T10:00:00Z")
    }
}
