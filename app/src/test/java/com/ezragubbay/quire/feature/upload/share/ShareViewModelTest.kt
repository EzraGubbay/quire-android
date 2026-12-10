package com.ezragubbay.quire.feature.upload.share

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.ezragubbay.quire.core.data.course.Course
import com.ezragubbay.quire.core.data.course.Loaded
import com.ezragubbay.quire.core.data.course.SyncState
import com.ezragubbay.quire.core.upload.EnqueueResult
import com.ezragubbay.quire.core.upload.FakeUploadQueue
import com.ezragubbay.quire.core.upload.UploadRejected
import com.ezragubbay.quire.core.upload.UploadRejection
import com.ezragubbay.quire.core.upload.UploadTab
import com.ezragubbay.quire.feature.courses.list.CoursesSource
import com.ezragubbay.quire.feature.upload.UploadMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ShareViewModelTest {
    private class FakeSource : CoursesSource {
        val flow = MutableSharedFlow<Loaded<List<Course>>>(replay = 1)
        var refreshCalls = 0

        override fun observeCourses(): Flow<Loaded<List<Course>>> = flow

        override suspend fun refreshCourses(): SyncState {
            refreshCalls++
            return SyncState.Synced
        }
    }

    private val source = FakeSource()
    private val queue = FakeUploadQueue()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun course(slug: String) =
        Course(slug, "id-$slug", "Course $slug", "0001", "Winter 2026", 20261, "lecture", 0)

    private fun files(vararg names: String) = SharedFiles(names.map { Uri.parse("content://docs.example/$it") })

    private fun TestScope.latest(vm: ShareViewModel): () -> ShareUiState {
        var latest: ShareUiState = vm.state.value
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { latest = it } }
        return { latest }
    }

    private fun TestScope.opened(vm: ShareViewModel): MutableList<String> {
        val slugs = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.openCourse.collect { slugs += it } }
        return slugs
    }

    private fun synced(vararg slugs: String) = Loaded(slugs.map(::course), SyncState.Synced)

    @Test
    fun hiddenUntilShared_thenPickingListsCourses() =
        runTest {
            val vm = ShareViewModel(queue, source)
            val state = latest(vm)
            source.flow.emit(synced("a", "b"))
            assertEquals(ShareUiState.Hidden, state())
            vm.onShare(files("x.pdf", "y.pdf"))
            val picking = state() as ShareUiState.Picking
            assertEquals(2, picking.fileCount)
            assertEquals(listOf("a", "b"), picking.courses.map { it.slug })
        }

    @Test
    fun emptyCache_refreshesOncePerShare_andShowsLoading() =
        runTest {
            val vm = ShareViewModel(queue, source)
            val state = latest(vm)
            source.flow.emit(Loaded(emptyList(), SyncState.Refreshing))
            vm.onShare(files("x.pdf"))
            assertTrue((state() as ShareUiState.Picking).loading)
            vm.onSheetShown()
            vm.onSheetShown()
            assertEquals(1, source.refreshCalls)
            vm.onShare(files("y.pdf"))
            vm.onSheetShown()
            assertEquals(2, source.refreshCalls)
        }

    @Test
    fun cachedCourses_skipRefresh() =
        runTest {
            val vm = ShareViewModel(queue, source)
            source.flow.emit(synced("a"))
            vm.onShare(files("x.pdf"))
            vm.onSheetShown()
            assertEquals(0, source.refreshCalls)
        }

    @Test
    fun choose_enqueuesAsFilesAndOpensCourse() =
        runTest {
            val vm = ShareViewModel(queue, source)
            val state = latest(vm)
            val slugs = opened(vm)
            source.flow.emit(synced("a"))
            val shared = files("x.pdf", "y.md")
            vm.onShare(shared)
            queue.nextResult = EnqueueResult(listOf("1", "2"), emptyList(), emptyList())
            vm.choose("a")
            assertEquals(listOf(Triple("a", UploadTab.FILES, shared.uris)), queue.enqueued)
            assertEquals(listOf("a"), slugs)
            assertEquals(ShareUiState.Hidden, state())
        }

    @Test
    fun partialRejection_showsResultThenFinishOpensCourse() =
        runTest {
            val vm = ShareViewModel(queue, source)
            val state = latest(vm)
            val slugs = opened(vm)
            source.flow.emit(synced("a"))
            vm.onShare(files("x.pdf", "y.png"))
            queue.nextResult =
                EnqueueResult(listOf("1"), listOf(UploadRejected("y.png", UploadRejection.UNSUPPORTED)), emptyList())
            vm.choose("a")
            assertEquals(
                ShareUiState.Result(listOf(UploadMessage.Rejected("y.png", UploadRejection.UNSUPPORTED)), "a"),
                state(),
            )
            assertTrue(slugs.isEmpty())
            vm.finish()
            assertEquals(listOf("a"), slugs)
            assertEquals(ShareUiState.Hidden, state())
        }

    @Test
    fun allRejected_resultHasNoSlug_finishOpensNothing() =
        runTest {
            val vm = ShareViewModel(queue, source)
            val state = latest(vm)
            val slugs = opened(vm)
            source.flow.emit(synced("a"))
            vm.onShare(files("y.png"))
            queue.nextResult =
                EnqueueResult(emptyList(), listOf(UploadRejected("y.png", UploadRejection.UNSUPPORTED)), emptyList())
            vm.choose("a")
            assertEquals(null, (state() as ShareUiState.Result).courseSlug)
            vm.finish()
            assertTrue(slugs.isEmpty())
            assertEquals(ShareUiState.Hidden, state())
        }

    @Test
    fun secondChooseWhilePreparing_isIgnored() =
        runTest {
            val vm = ShareViewModel(queue, source)
            val state = latest(vm)
            source.flow.emit(synced("a", "b"))
            vm.onShare(files("x.pdf"))
            val gate = CompletableDeferred<Unit>()
            queue.enqueueGates += gate
            vm.choose("a")
            assertEquals(ShareUiState.Preparing, state())
            vm.choose("b")
            gate.complete(Unit)
            assertEquals(1, queue.enqueued.size)
        }

    @Test
    fun dismissWhilePreparing_cancelsWhatWasQueued_andOpensNothing() =
        runTest {
            val vm = ShareViewModel(queue, source)
            val state = latest(vm)
            val slugs = opened(vm)
            source.flow.emit(synced("a"))
            vm.onShare(files("x.pdf", "y.md"))
            val gate = CompletableDeferred<Unit>()
            queue.enqueueGates += gate
            vm.choose("a")
            vm.dismiss()
            queue.nextResult = EnqueueResult(listOf("1", "2"), emptyList(), emptyList())
            gate.complete(Unit)
            assertEquals(listOf("1", "2"), queue.cancelled)
            assertTrue(slugs.isEmpty())
            assertEquals(ShareUiState.Hidden, state())
        }

    @Test
    fun dismissThenViewModelCleared_beforeStagingEnds_stillCancelsWhatWasQueued() =
        runTest {
            val store = ViewModelStore()
            val vm = ViewModelProvider(store, factory { ShareViewModel(queue, source) })[ShareViewModel::class.java]
            source.flow.emit(synced("a"))
            vm.onShare(files("x.pdf"))
            val gate = CompletableDeferred<Unit>()
            queue.enqueueGates += gate
            vm.choose("a")
            vm.dismiss()
            store.clear()
            queue.nextResult = EnqueueResult(listOf("1"), emptyList(), emptyList())
            gate.complete(Unit)
            assertEquals(listOf("1"), queue.cancelled)
        }

    @Test
    fun choose_passesAnAbandonCheck_thatFlipsOnDismiss() =
        runTest {
            val vm = ShareViewModel(queue, source)
            source.flow.emit(synced("a"))
            vm.onShare(files("x.pdf"))
            queue.enqueueGates += CompletableDeferred<Unit>()
            vm.choose("a")
            val check = queue.abandonChecks.single()
            assertTrue(!check())
            vm.dismiss()
            assertTrue(check())
        }

    @Test
    fun uploadStarted_firesOnlyWhenSomethingWasQueued() =
        runTest {
            val vm = ShareViewModel(queue, source)
            val started = mutableListOf<Unit>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.uploadStarted.collect { started += it }
            }
            source.flow.emit(synced("a"))
            vm.onShare(files("x.png"))
            queue.nextResult =
                EnqueueResult(emptyList(), listOf(UploadRejected("x.png", UploadRejection.UNSUPPORTED)), emptyList())
            vm.choose("a")
            assertTrue(started.isEmpty())
            vm.finish()
            vm.onShare(files("y.pdf"))
            queue.nextResult = EnqueueResult(listOf("1"), emptyList(), emptyList())
            vm.choose("a")
            assertEquals(1, started.size)
        }

    @Test
    fun dismissWhilePreparing_withRejections_staysHidden() =
        runTest {
            val vm = ShareViewModel(queue, source)
            val state = latest(vm)
            source.flow.emit(synced("a"))
            vm.onShare(files("x.pdf", "y.png"))
            val gate = CompletableDeferred<Unit>()
            queue.enqueueGates += gate
            vm.choose("a")
            vm.dismiss()
            queue.nextResult =
                EnqueueResult(listOf("1"), listOf(UploadRejected("y.png", UploadRejection.UNSUPPORTED)), emptyList())
            gate.complete(Unit)
            assertEquals(ShareUiState.Hidden, state())
            assertEquals(listOf("1"), queue.cancelled)
        }

    @Test
    fun newShareWhilePreparing_takesTheSheet_andKeepsTheEarlierUpload() =
        runTest {
            val vm = ShareViewModel(queue, source)
            val state = latest(vm)
            val slugs = opened(vm)
            source.flow.emit(synced("a", "b"))
            vm.onShare(files("old.pdf"))
            val gate = CompletableDeferred<Unit>()
            queue.enqueueGates += gate
            vm.choose("a")
            val fresh = files("new.pdf")
            vm.onShare(fresh)
            assertEquals(1, (state() as ShareUiState.Picking).fileCount)
            queue.nextResult = EnqueueResult(listOf("1"), emptyList(), emptyList())
            gate.complete(Unit)
            assertTrue(state() is ShareUiState.Picking)
            assertTrue(queue.cancelled.isEmpty())
            assertTrue(slugs.isEmpty())
            vm.choose("b")
            assertEquals(fresh.uris, queue.enqueued.last().third)
            assertEquals(listOf("b"), slugs)
        }

    @Test
    fun newShareReplacesOld_andDismissHides() =
        runTest {
            val vm = ShareViewModel(queue, source)
            val state = latest(vm)
            source.flow.emit(synced("a"))
            vm.onShare(files("old.pdf"))
            val fresh = files("new.pdf")
            vm.onShare(fresh)
            assertEquals(fresh, vm.pending.value)
            vm.choose("a")
            assertEquals(fresh.uris, queue.enqueued.single().third)
            vm.onShare(files("again.pdf"))
            vm.dismiss()
            assertEquals(ShareUiState.Hidden, state())
        }

    private fun factory(create: () -> ViewModel) =
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
        }
}
