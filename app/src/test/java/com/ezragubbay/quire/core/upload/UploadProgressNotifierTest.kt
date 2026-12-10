package com.ezragubbay.quire.core.upload

import com.ezragubbay.quire.core.database.UploadEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UploadProgressNotifierTest {
    private class FakePoster : UploadNotificationPoster {
        val events = mutableListOf<String>()
        val shown = mutableListOf<UploadProgressSummary>()

        override fun show(summary: UploadProgressSummary) {
            shown += summary
            events += "show"
        }

        override fun clear() {
            events += "clear"
        }
    }

    private fun row(
        state: String,
        progress: Long = 0,
    ) = UploadEntity("u", "c", "document", "pdf", "a.pdf", "/x", 1000, state, progress, null, null, false, 0, 0)

    @Test
    fun startClearsFirst() =
        runTest {
            val poster = FakePoster()
            UploadProgressNotifier(MutableStateFlow(emptyList()), poster, backgroundScope, clock = { 0L }).start()
            assertEquals("clear", poster.events.first())
        }

    @Test
    fun runningRowShows_thenSettledClears() =
        runTest {
            val rows = MutableStateFlow<List<UploadEntity>>(emptyList())
            val poster = FakePoster()
            UploadProgressNotifier(rows, poster, backgroundScope, clock = { 0L }).start()

            rows.value = listOf(row(UploadEntity.UPLOADING, progress = 500))
            advanceTimeBy(UPLOAD_THROTTLE_MS + 1)
            runCurrent()
            assertEquals(50, poster.shown.last().percent)

            rows.value = emptyList()
            advanceTimeBy(UPLOAD_THROTTLE_MS + 1)
            runCurrent()
            assertEquals("clear", poster.events.last())
        }

    @Test
    fun samePercentDoesNotRepost() =
        runTest {
            val rows = MutableStateFlow(listOf(row(UploadEntity.UPLOADING, progress = 500)))
            val poster = FakePoster()
            UploadProgressNotifier(rows, poster, backgroundScope, clock = { 0L }).start()
            advanceTimeBy(UPLOAD_THROTTLE_MS + 1)
            runCurrent()
            val count = poster.shown.size

            rows.value = listOf(row(UploadEntity.UPLOADING, progress = 501))
            advanceTimeBy(UPLOAD_THROTTLE_MS * 3)
            runCurrent()
            assertEquals(count, poster.shown.size)
        }
}
