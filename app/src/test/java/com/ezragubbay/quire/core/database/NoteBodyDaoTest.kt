package com.ezragubbay.quire.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NoteBodyDaoTest {
    private lateinit var db: QuireDatabase

    @Before
    fun setUp() {
        db =
            Room
                .inMemoryDatabaseBuilder(
                    ApplicationProvider.getApplicationContext<Context>(),
                    QuireDatabase::class.java,
                ).build()
    }

    @After
    fun tearDown() = db.close()

    private fun note(
        id: String,
        slug: String = "c1",
    ) = NoteEntity(id, slug, "s-$id", "Note $id", null, null, "2026-11-02T12:00:00Z")

    private fun body(
        id: String,
        slug: String = "c1",
    ) = NoteBodyEntity(id, slug, "Note $id", "2026-11-02T12:00:00Z", "# $id", null, "[]", "\"e\"", 1L)

    @Test
    fun replacingTheNoteListKeepsBodiesOfListedNotesAndDropsTheRest() =
        runBlocking {
            db.courseDao().replaceAll(
                listOf(
                    CourseEntity("c1", "id1", "C1", null, null, 0, "lecture", 0),
                    CourseEntity("c2", "id2", "C2", null, null, 0, "lecture", 0),
                ),
            )
            db.noteBodyDao().upsert(body("a"))
            db.noteBodyDao().upsert(body("b"))
            db.noteBodyDao().upsert(body("x", slug = "c2"))

            db.noteDao().replaceForCourse("c1", listOf(note("a")))

            assertEquals("# a", db.noteBodyDao().get("a")?.markdown)
            assertNull(db.noteBodyDao().get("b"))
            assertEquals("# x", db.noteBodyDao().get("x")?.markdown)
        }

    @Test
    fun touchUpdatesFetchedAtOnly() =
        runBlocking {
            db.noteBodyDao().upsert(body("a"))
            db.noteBodyDao().touch("a", 99L)
            val row = db.noteBodyDao().get("a")!!
            assertEquals(99L, row.fetchedAt)
            assertEquals("# a", row.markdown)
        }

    @Test
    fun clearCourseCacheEmptiesBodies() =
        runBlocking {
            db.noteBodyDao().upsert(body("a"))
            db.accountCacheDao().clearCourseCache()
            assertNull(db.noteBodyDao().get("a"))
        }
}
