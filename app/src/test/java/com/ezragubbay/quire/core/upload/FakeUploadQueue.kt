package com.ezragubbay.quire.core.upload

import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** In-memory [UploadQueue] for view-model tests. */
class FakeUploadQueue : UploadQueue {
    val items = MutableStateFlow<List<UploadItem>>(emptyList())
    var nextResult = EnqueueResult(emptyList(), emptyList(), emptyList())
    val enqueued = mutableListOf<Triple<String, UploadTab, List<Uri>>>()
    val abandonChecks = mutableListOf<() -> Boolean>()
    val retried = mutableListOf<String>()
    val cancelled = mutableListOf<String>()
    val dismissed = mutableListOf<String>()

    /** Each enqueue waits on the next gate (when any), so a test can hold picks mid-staging. */
    val enqueueGates = ArrayDeque<CompletableDeferred<Unit>>()
    var clearedAll = 0
    var failClear = false

    override fun observe(courseSlug: String): Flow<List<UploadItem>> = items

    override fun observeAll(): Flow<List<UploadItem>> = items

    override suspend fun enqueue(
        courseSlug: String,
        tab: UploadTab,
        uris: List<Uri>,
        abandoned: () -> Boolean,
    ): EnqueueResult {
        abandonChecks += abandoned
        enqueued += Triple(courseSlug, tab, uris)
        enqueueGates.removeFirstOrNull()?.await()
        return nextResult
    }

    override suspend fun retry(id: String) {
        retried += id
    }

    override suspend fun cancel(id: String) {
        cancelled += id
    }

    override suspend fun dismiss(id: String) {
        dismissed += id
    }

    override suspend fun clearAll() {
        clearedAll++
        if (failClear) error("WorkManager is not initialized")
    }
}
