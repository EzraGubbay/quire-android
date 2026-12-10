package com.ezragubbay.quire.core.upload

import com.ezragubbay.quire.core.database.UploadEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UploadProgressSummaryTest {
    private val now = 1_000_000L

    private fun row(
        id: String,
        state: String,
        progress: Long = 0,
        size: Long = 100,
        updatedAt: Long = now,
    ) = UploadEntity(
        id,
        "c",
        "document",
        "pdf",
        "$id.pdf",
        "/x/$id",
        size,
        state,
        progress,
        null,
        null,
        false,
        0,
        updatedAt,
    )

    @Test
    fun nothingSendingIsNull() {
        assertNull(summarizeUploads(emptyList(), now))
        assertNull(summarizeUploads(listOf(row("a", UploadEntity.QUEUED), row("b", UploadEntity.FAILED)), now))
        assertNull(summarizeUploads(listOf(row("a", UploadEntity.PROCESSING)), now))
    }

    @Test
    fun staleRowIsIgnored() {
        assertNull(
            summarizeUploads(listOf(row("a", UploadEntity.UPLOADING, updatedAt = now - UPLOAD_STALE_MS - 1)), now),
        )
    }

    @Test
    fun queuedRowsAreOnlyCounted() {
        val s =
            summarizeUploads(
                listOf(row("a", UploadEntity.UPLOADING, progress = 25), row("b", UploadEntity.QUEUED)),
                now,
            )!!
        assertEquals(1, s.running)
        assertEquals(1, s.queued)
        assertEquals(25, s.percent)
    }

    @Test
    fun runningRowsAggregate() {
        val s =
            summarizeUploads(
                listOf(row("a", UploadEntity.UPLOADING, 100, 200), row("b", UploadEntity.UPLOADING, 300, 600)),
                now,
            )!!
        assertEquals(400L, s.progressBytes)
        assertEquals(800L, s.totalBytes)
        assertEquals(50, s.percent)
    }

    @Test
    fun unknownSizeHasNoPercent() {
        val s = summarizeUploads(listOf(row("a", UploadEntity.UPLOADING, 5, size = 0)), now)!!
        assertNull(s.totalBytes)
        assertNull(s.percent)
    }
}
