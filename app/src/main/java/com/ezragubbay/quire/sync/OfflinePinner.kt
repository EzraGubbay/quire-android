package com.ezragubbay.quire.sync

import com.ezragubbay.quire.core.database.DownloadDao
import com.ezragubbay.quire.core.database.DownloadEntity
import com.ezragubbay.quire.core.database.FileDao
import com.ezragubbay.quire.core.download.DownloadRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** What the UI does with offline pinning. */
interface PinController {
    fun observePinned(): Flow<Set<String>>

    /** True while the storage cap is holding auto-download back (or stored bytes already exceed it). */
    fun observeCapWarning(): Flow<Boolean>

    /** Pins the course and queues downloads for every PDF-renderable cached file. */
    suspend fun pin(slug: String)

    /** Unpins; [removeFiles] also deletes the course's downloads, otherwise they stay as plain downloads. */
    suspend fun unpin(
        slug: String,
        removeFiles: Boolean,
    )
}

/** The sync pass's view of pinning: snapshot before a course refresh, reconcile after it. */
interface PinnedSync {
    /** The course's files before a refresh, or null when it is not pinned (nothing to do after it). */
    suspend fun snapshot(slug: String): List<PinFile>?

    /** Auto-downloads what changed since [before]; deletes what the server dropped. */
    suspend fun afterRefresh(
        slug: String,
        before: List<PinFile>,
    )

    /**
     * Called after a successful course-list refresh with the slugs the server still lists: pinned courses outside
     * it were deleted on the server and lose their pin and downloads.
     */
    suspend fun forgetMissing(present: Collection<String>) {}

    object None : PinnedSync {
        override suspend fun snapshot(slug: String): List<PinFile>? = null

        override suspend fun afterRefresh(
            slug: String,
            before: List<PinFile>,
        ) = Unit
    }
}

/** The cached files and the downloads [OfflinePinner] works over (seams so the logic is unit-testable). */
interface PinStorage {
    suspend fun files(slug: String): List<PinFile>

    suspend fun held(slug: String): List<HeldDownload>

    suspend fun usedBytes(): Long

    fun observeUsedBytes(): Flow<Long>

    suspend fun enqueue(
        slug: String,
        fileId: String,
        wifiOnly: Boolean,
    )

    suspend fun remove(fileId: String)
}

class RoomPinStorage(
    private val files: FileDao,
    private val dao: DownloadDao,
    private val downloads: DownloadRepository,
) : PinStorage {
    override suspend fun files(slug: String) =
        files.getForCourse(slug).map { PinFile(it.fileId, it.updatedAt, it.hasPdf, it.sizeBytes) }

    override suspend fun held(slug: String) =
        dao
            .getAll()
            .filter {
                it.courseSlug == slug
            }.map { HeldDownload(it.fileId, it.state == DownloadEntity.FAILED, it.progressBytes) }

    override suspend fun usedBytes() = downloads.storageBytes()

    override fun observeUsedBytes() = downloads.observeStorageBytes()

    override suspend fun enqueue(
        slug: String,
        fileId: String,
        wifiOnly: Boolean,
    ) = downloads.enqueue(slug, fileId, PDF, wifiOnly)

    override suspend fun remove(fileId: String) = downloads.remove(fileId)

    private companion object {
        const val PDF = "pdf"
    }
}

/**
 * Offline pinning: a pinned course keeps its PDF-renderable files on the phone. Pure rules live in
 * [PinnedCourseDiff] and [AutoDownloadPolicy]; this class applies them to storage and settings.
 * [wifiOnly] is read per run so the sync 'Wi-Fi only' switch also governs auto-download.
 */
class OfflinePinner(
    private val settings: OfflineSettingsStore,
    private val storage: PinStorage,
    private val wifiOnly: suspend () -> Boolean,
) : PinController,
    PinnedSync {
    override fun observePinned(): Flow<Set<String>> = settings.settings.map { it.pinned }.distinctUntilChanged()

    override fun observeCapWarning(): Flow<Boolean> =
        combine(settings.settings, storage.observeUsedBytes()) { s, used ->
            s.pinned.isNotEmpty() && (s.capPausedSlugs.isNotEmpty() || AutoDownloadPolicy.isOverCap(used, s.capBytes))
        }.distinctUntilChanged()

    override suspend fun pin(slug: String) {
        settings.addPin(slug)
        reconcile(slug, emptyList())
    }

    override suspend fun unpin(
        slug: String,
        removeFiles: Boolean,
    ) {
        settings.removePin(slug)
        if (removeFiles) storage.held(slug).forEach { storage.remove(it.fileId) }
    }

    override suspend fun forgetMissing(present: Collection<String>) {
        // An empty list is likelier a server hiccup than every course being deleted: never wipe all pins on it.
        if (present.isEmpty()) return
        (settings.current().pinned - present.toSet()).forEach { unpin(it, removeFiles = true) }
    }

    override suspend fun snapshot(slug: String): List<PinFile>? =
        if (slug in settings.current().pinned) storage.files(slug) else null

    override suspend fun afterRefresh(
        slug: String,
        before: List<PinFile>,
    ) {
        if (slug in settings.current().pinned) reconcile(slug, before)
    }

    private suspend fun reconcile(
        slug: String,
        before: List<PinFile>,
    ) {
        val held = storage.held(slug)
        val diff = PinnedCourseDiff.compute(before, storage.files(slug), held, settings.staleFiles(slug))
        diff.removed.forEach { storage.remove(it) }
        // Plan before touching changed files: a replacement frees its old copy's bytes, but if the cap blocks it the
        // old copy stays (better than no offline copy) and is remembered as stale so a later pass retries it.
        val changedIds = diff.changed.map { it.fileId }.toSet()
        val credit = held.filter { it.fileId in changedIds }.associate { it.fileId to it.bytes }
        val plan = AutoDownloadPolicy.plan(diff.toDownload, storage.usedBytes(), settings.current().capBytes, credit)
        // An enqueue would keep a finished download, so the old copy of each allowed changed file goes just before.
        plan.allowed.filter { it.fileId in changedIds }.forEach { storage.remove(it.fileId) }
        settings.setStaleFiles(
            slug,
            plan.blocked
                .map { it.fileId }
                .filter { it in changedIds }
                .toSet(),
        )
        val wifi = wifiOnly()
        // Batch first: a download that settles instantly must find its batch already open.
        settings.startBatch(slug, plan.allowed.map { it.fileId })
        plan.allowed.forEach { storage.enqueue(slug, it.fileId, wifi) }
        settings.setCapPaused(slug, plan.paused)
    }
}
