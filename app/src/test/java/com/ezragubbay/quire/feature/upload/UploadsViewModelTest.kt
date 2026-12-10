package com.ezragubbay.quire.feature.upload

import com.ezragubbay.quire.core.data.course.Course
import com.ezragubbay.quire.core.data.course.Loaded
import com.ezragubbay.quire.core.data.course.SyncState
import com.ezragubbay.quire.core.upload.FakeUploadQueue
import com.ezragubbay.quire.core.upload.UploadItem
import com.ezragubbay.quire.core.upload.UploadTarget
import com.ezragubbay.quire.feature.courses.list.CoursesSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UploadsViewModelTest {
    private class FakeSource(
        courses: List<Course>,
    ) : CoursesSource {
        val flow = MutableStateFlow(Loaded(courses, SyncState.Synced))

        override fun observeCourses(): Flow<Loaded<List<Course>>> = flow

        override suspend fun refreshCourses(): SyncState = SyncState.Synced
    }

    private val queue = FakeUploadQueue()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun item(
        id: String,
        slug: String,
    ) = UploadItem(id, "$id.pdf", UploadTarget.DOCUMENT, UploadItem.State.QUEUED, 0, 10, null, slug)

    private fun TestScope.latest(vm: UploadsViewModel): () -> List<UploadGroup> {
        var latest = vm.state.value
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { latest = it } }
        return { latest }
    }

    private fun course(slug: String) = Course(slug, "id-$slug", "Name $slug", null, null, 0, "lecture", 0)

    @Test
    fun groupsByCourse_inFirstItemOrder_withNames() =
        runTest {
            val vm = UploadsViewModel(queue, FakeSource(listOf(course("a"), course("b"))))
            val state = latest(vm)
            queue.items.value = listOf(item("1", "b"), item("2", "a"), item("3", "b"))

            assertEquals(listOf("b", "a"), state().map { it.courseSlug })
            assertEquals(listOf("Name b", "Name a"), state().map { it.courseName })
            assertEquals(listOf("1", "3"), state().first().items.map { it.id })
        }

    @Test
    fun unknownCourse_fallsBackToSlug() =
        runTest {
            val vm = UploadsViewModel(queue, FakeSource(emptyList()))
            val state = latest(vm)
            queue.items.value = listOf(item("1", "gone"))

            assertEquals("gone", state().single().courseName)
        }

    @Test
    fun actionsForwardToTheQueue() =
        runTest {
            val vm = UploadsViewModel(queue, FakeSource(emptyList()))
            vm.retry("r")
            vm.cancel("c")
            vm.dismiss("d")

            assertEquals(listOf("r"), queue.retried)
            assertEquals(listOf("c"), queue.cancelled)
            assertEquals(listOf("d"), queue.dismissed)
        }
}
