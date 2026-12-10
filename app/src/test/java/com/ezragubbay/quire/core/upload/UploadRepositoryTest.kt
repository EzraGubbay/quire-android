package com.ezragubbay.quire.core.upload

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.ezragubbay.quire.core.database.QuireDatabase
import com.ezragubbay.quire.core.database.UploadEntity
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class UploadRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: QuireDatabase
    private lateinit var paths: UploadPaths
    private val scheduler = FakeUploadScheduler()
    private val picked = mutableMapOf<Uri, Pair<UriMeta, ByteArray>>()
    private var ids = 0

    private val stagingThreads = mutableListOf<String>()
    private val opened = mutableListOf<Uri>()

    /** Runs on the staging thread before each open; tests block here to hold an enqueue mid-batch. */
    private var beforeOpen: () -> Unit = {}

    private val source =
        object : UriSource {
            override fun query(uri: Uri) = picked.getValue(uri).first

            override fun open(uri: Uri): InputStream {
                stagingThreads += Thread.currentThread().name
                opened += uri
                beforeOpen()
                return ByteArrayInputStream(picked.getValue(uri).second)
            }
        }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, QuireDatabase::class.java).allowMainThreadQueries().build()
        paths = UploadPaths(tmp.root)
    }

    @After
    fun tearDown() = db.close()

    private fun repo(serverPicksKind: Boolean = false): UploadRepository {
        var next = 0
        return UploadRepository(
            db.uploadDao(),
            scheduler,
            paths,
            UploadStager(source, paths, serverPicksKind = { serverPicksKind }) { "s${ids++}" },
            clock = { 100L + next++ },
            newId = { "fresh${ids++}" },
        )
    }

    private fun pick(
        name: String,
        bytes: ByteArray,
        mime: String? = null,
    ): Uri {
        val uri = Uri.parse("content://t/${picked.size}")
        picked[uri] = UriMeta(name, bytes.size.toLong(), mime) to bytes
        return uri
    }

    private val pdf = "%PDF-1.7\n".toByteArray()
    private val md = "# hi".toByteArray()

    @Test
    fun enqueue_schedulesOneUniqueWorkPerFile_andInsertsQueuedRows() =
        runBlocking {
            val r = repo()
            val result = r.enqueue("c1", UploadTab.FILES, listOf(pick("a.pdf", pdf), pick("b.md", md)))

            assertEquals(listOf("s0", "s1"), result.enqueuedIds)
            assertEquals(listOf("s0", "s1"), scheduler.enqueued)
            val rows = db.uploadDao().getAll().sortedBy { it.id }
            assertEquals(listOf("document", "document"), rows.map { it.target })
            assertEquals(listOf("pdf", "markdown"), rows.map { it.format })
            assertTrue(rows.all { it.state == UploadEntity.QUEUED && it.serverUploadId == null && !it.serverFailed })
        }

    @Test
    fun enqueue_returnsRejections_andInsertsNothingForThem() =
        runBlocking {
            val result = repo().enqueue("c1", UploadTab.FILES, listOf(pick("x.docx", ByteArray(5))))

            assertEquals(listOf(UploadRejected("x.docx", UploadRejection.UNSUPPORTED)), result.rejections)
            assertTrue(result.enqueuedIds.isEmpty())
            assertTrue(db.uploadDao().getAll().isEmpty())
            assertTrue(scheduler.enqueued.isEmpty())
        }

    @Test
    fun pdfOnNotes_isQueuedAsDocument_andReportedAsSavedToDocuments() =
        runBlocking {
            val result = repo().enqueue("c1", UploadTab.NOTES, listOf(pick("p.pdf", pdf), pick("n.md", md)))

            assertEquals(listOf("p.pdf"), result.savedToDocuments)
            val rows = db.uploadDao().getAll().associate { it.displayName to it.target }
            assertEquals(mapOf("p.pdf" to "document", "n.md" to "note"), rows)
        }

    @Test
    fun pdfOnNotes_whenTheServerPicksTheKind_isQueuedAsAuto_withoutASavedToDocumentsNotice() =
        runBlocking {
            val result = repo(serverPicksKind = true).enqueue("c1", UploadTab.NOTES, listOf(pick("p.pdf", pdf)))

            assertTrue(result.savedToDocuments.isEmpty())
            assertEquals(listOf("auto"), db.uploadDao().getAll().map { it.target })
        }

    @Test
    fun retryAfterTransientFailure_keepsTheSameId_andReschedules() =
        runBlocking {
            val r = repo()
            r.enqueue("c1", UploadTab.FILES, listOf(pick("a.pdf", pdf)))
            val row = db.uploadDao().get("s0")!!
            db.uploadDao().update(
                row.copy(state = UploadEntity.FAILED, error = "Network error", serverUploadId = "srv"),
            )
            scheduler.enqueued.clear()

            r.retry("s0")

            val after = db.uploadDao().get("s0")!!
            assertEquals(UploadEntity.QUEUED, after.state)
            assertNull(after.error)
            assertEquals("the accepted job is polled again, not re-uploaded", "srv", after.serverUploadId)
            assertEquals(listOf("s0"), scheduler.enqueued)
        }

    @Test
    fun retryAfterServerFailure_usesANewId_andKeepsTheStagedFile() =
        runBlocking {
            val r = repo()
            r.enqueue("c1", UploadTab.FILES, listOf(pick("a.pdf", pdf)))
            val row = db.uploadDao().get("s0")!!
            db.uploadDao().update(
                row.copy(state = UploadEntity.FAILED, serverUploadId = "srv", serverFailed = true, error = "bad"),
            )
            scheduler.enqueued.clear()

            r.retry("s0")

            assertNull(db.uploadDao().get("s0"))
            val fresh = db.uploadDao().getAll().single()
            assertEquals("fresh1", fresh.id)
            assertEquals(UploadEntity.QUEUED, fresh.state)
            assertNull(fresh.serverUploadId)
            assertFalse(fresh.serverFailed)
            assertEquals(row.localPath, fresh.localPath)
            assertTrue(java.io.File(fresh.localPath).exists())
            assertEquals(listOf("fresh1"), scheduler.enqueued)
        }

    @Test
    fun retryOnANonFailedRow_isANoOp() =
        runBlocking {
            val r = repo()
            r.enqueue("c1", UploadTab.FILES, listOf(pick("a.pdf", pdf)))
            scheduler.enqueued.clear()

            r.retry("s0")

            assertTrue(scheduler.enqueued.isEmpty())
        }

    @Test
    fun cancel_removesRowFileAndWork() =
        runBlocking {
            val r = repo()
            r.enqueue("c1", UploadTab.FILES, listOf(pick("a.pdf", pdf)))
            val file = java.io.File(db.uploadDao().get("s0")!!.localPath)

            r.cancel("s0")

            assertNull(db.uploadDao().get("s0"))
            assertFalse(file.exists())
            assertEquals(listOf("s0"), scheduler.cancelled)
        }

    @Test
    fun clearAll_wipesEverything() =
        runBlocking {
            val r = repo()
            r.enqueue("c1", UploadTab.FILES, listOf(pick("a.pdf", pdf)))
            r.enqueue("c2", UploadTab.FILES, listOf(pick("b.md", md)))

            r.clearAll()

            assertTrue(db.uploadDao().getAll().isEmpty())
            assertTrue(scheduler.cancelledAll)
            assertFalse(paths.root.exists())
        }

    /** Makes the next open block until the returned latch is released; the first latch fires once it is blocked. */
    private fun holdNextOpen(): Pair<CountDownLatch, CountDownLatch> {
        val entered = CountDownLatch(1)
        val gate = CountDownLatch(1)
        beforeOpen = {
            entered.countDown()
            assertTrue(gate.await(AWAIT_SECONDS, TimeUnit.SECONDS))
        }
        return entered to gate
    }

    @Test
    fun clearAllDuringStaging_stopsBeforeTheNextFile() =
        runBlocking {
            val r = repo()
            val second = pick("b.pdf", pdf)
            val uris = listOf(pick("a.pdf", pdf), second)
            val (entered, gate) = holdNextOpen()
            val enqueue = async(Dispatchers.Default) { r.enqueue("c1", UploadTab.FILES, uris) }
            assertTrue(entered.await(AWAIT_SECONDS, TimeUnit.SECONDS))
            val clear = async(start = CoroutineStart.UNDISPATCHED) { r.clearAll() }

            gate.countDown()
            enqueue.await()
            clear.await()

            assertTrue(db.uploadDao().getAll().isEmpty())
            assertFalse("the second pick was never opened", second in opened)
            val leftovers = paths.root.listFiles() ?: emptyArray()
            assertEquals(0, leftovers.size)
        }

    @Test
    fun abandonedDuringStaging_schedulesNothing_andRemovesTheStagedFiles() =
        runBlocking {
            val r = repo()
            val second = pick("b.pdf", pdf)
            val uris = listOf(pick("a.pdf", pdf), second)
            var abandoned = false
            val (entered, gate) = holdNextOpen()
            val enqueue = async(Dispatchers.Default) { r.enqueue("c1", UploadTab.FILES, uris, { abandoned }) }
            assertTrue(entered.await(AWAIT_SECONDS, TimeUnit.SECONDS))

            abandoned = true
            gate.countDown()
            val result = enqueue.await()

            assertTrue(result.enqueuedIds.isEmpty())
            assertTrue(scheduler.enqueued.isEmpty())
            assertTrue(db.uploadDao().getAll().isEmpty())
            assertFalse("the second pick was never opened", second in opened)
            assertEquals(0, (paths.root.listFiles() ?: emptyArray()).size)
        }

    @Test
    fun cancelQueuedBehindStaging_stillAppliesWhenTheCallerIsCancelled() =
        runBlocking {
            val r = repo()
            r.enqueue("c1", UploadTab.FILES, listOf(pick("a.pdf", pdf)))
            val staged = paths.staged("s0")
            assertTrue(staged.exists())
            val (entered, gate) = holdNextOpen()
            val next = listOf(pick("b.pdf", pdf))
            val enqueue = async(Dispatchers.Default) { r.enqueue("c1", UploadTab.FILES, next) }
            assertTrue(entered.await(AWAIT_SECONDS, TimeUnit.SECONDS))
            val tap = launch(start = CoroutineStart.UNDISPATCHED) { r.cancel("s0") }
            tap.cancel()

            gate.countDown()
            tap.join()
            enqueue.await()

            assertNull(db.uploadDao().get("s0"))
            assertFalse(staged.exists())
        }

    @Test
    fun observe_filtersByCourse_andHidesDoneRows() =
        runBlocking {
            val r = repo()
            r.enqueue("c1", UploadTab.FILES, listOf(pick("a.pdf", pdf), pick("b.pdf", pdf)))
            r.enqueue("c2", UploadTab.FILES, listOf(pick("c.pdf", pdf)))
            val done = db.uploadDao().get("s1")!!
            db.uploadDao().update(done.copy(state = UploadEntity.DONE))

            val items = r.observe("c1").first()

            assertEquals(listOf("a.pdf"), items.map { it.displayName })
            assertEquals(UploadItem.State.QUEUED, items.single().state)
        }

    @Test
    fun observeAll_spansCoursesOldestFirst_andHidesDoneRows() =
        runBlocking {
            val r = repo()
            r.enqueue("c1", UploadTab.FILES, listOf(pick("a.pdf", pdf), pick("b.pdf", pdf)))
            r.enqueue("c2", UploadTab.FILES, listOf(pick("c.pdf", pdf)))
            val done = db.uploadDao().get("s1")!!
            db.uploadDao().update(done.copy(state = UploadEntity.DONE))

            val items = r.observeAll().first()

            assertEquals(listOf("a.pdf", "c.pdf"), items.map { it.displayName })
            assertEquals(listOf("c1", "c2"), items.map { it.courseSlug })
        }

    @Test
    fun staging_doesNotRunOnTheCallersThread() =
        runBlocking {
            val caller = Thread.currentThread().name

            repo().enqueue("c1", UploadTab.FILES, listOf(pick("a.pdf", pdf)))

            assertTrue(stagingThreads.isNotEmpty())
            assertTrue("staged on $stagingThreads, caller $caller", stagingThreads.none { it == caller })
        }

    @Test
    fun enqueue_sweepsStagedFilesThatNoRowRefersTo() =
        runBlocking {
            val r = repo()
            r.enqueue("c1", UploadTab.FILES, listOf(pick("a.pdf", pdf)))
            val kept = paths.staged("s0")
            val orphan = paths.staged("orphan").also { it.writeBytes(byteArrayOf(1)) }

            r.enqueue("c1", UploadTab.FILES, listOf(pick("b.md", md)))

            assertFalse(orphan.exists())
            assertTrue("a file with a row survives the sweep", kept.exists())
        }

    private companion object {
        const val AWAIT_SECONDS = 5L
    }
}
