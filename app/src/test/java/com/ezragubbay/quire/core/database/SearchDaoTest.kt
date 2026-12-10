package com.ezragubbay.quire.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SearchDaoTest {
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

    private fun course(
        slug: String,
        name: String,
        code: String? = null,
    ) = CourseEntity(slug, "id-$slug", name, code, "Winter 2026", 20261, "lecture", 0)

    private fun file(
        id: String,
        slug: String,
        title: String,
        type: String = "lecture",
    ) = CourseFileEntity(
        id,
        slug,
        title,
        type,
        null,
        null,
        null,
        null,
        1L,
        true,
        false,
        false,
        "2026-11-02T09:30:00Z",
        0,
    )

    private fun seed() =
        runBlocking {
            db.courseDao().replaceAll(
                listOf(
                    course("signals", "Signals and Systems", "044130"),
                    course("calc", "Calculus", "104031"),
                    course("heb", "אלגברה לינארית", "104166"),
                    course("sys", "Operating Systems"),
                ),
            )
            db.fileDao().replaceForCourse(
                "signals",
                listOf(
                    file("f1", "signals", "Lecture 3: Convolution"),
                    file("f2", "signals", "Convolution Practice", "homework"),
                ),
            )
            db.fileDao().replaceForCourse("calc", listOf(file("f3", "calc", "מבחן מועד א", "exam")))
        }

    @Test
    fun courseSearchIsCaseInsensitiveOnName() =
        runBlocking {
            seed()
            assertEquals(listOf("signals"), db.searchDao().searchCourses(escapeLike("SIGNALS"), 20).map { it.slug })
        }

    @Test
    fun courseSearchMatchesCode() =
        runBlocking {
            seed()
            assertEquals(listOf("calc"), db.searchDao().searchCourses(escapeLike("1040"), 20).map { it.slug })
        }

    @Test
    fun courseSearchFindsPrefix() =
        runBlocking {
            seed()
            assertEquals(
                "calc",
                db
                    .searchDao()
                    .searchCourses(escapeLike("calc"), 20)
                    .first()
                    .slug,
            )
        }

    @Test
    fun prefixOutranksSubstring() =
        runBlocking {
            db.courseDao().replaceAll(listOf(course("a", "Intro to Systems"), course("b", "Systems Theory")))
            assertEquals(listOf("b", "a"), db.searchDao().searchCourses(escapeLike("systems"), 20).map { it.slug })
        }

    @Test
    fun hebrewCourseAndFileAreFound() =
        runBlocking {
            seed()
            assertEquals(listOf("heb"), db.searchDao().searchCourses(escapeLike("אלגברה"), 20).map { it.slug })
            assertEquals(listOf("f3"), db.searchDao().searchFiles(escapeLike("מבחן"), 20).map { it.fileId })
        }

    @Test
    fun fileSearchMatchesTitleAndType() =
        runBlocking {
            seed()
            assertEquals(
                listOf("f2", "f1"),
                db.searchDao().searchFiles(escapeLike("convolution"), 20).map { it.fileId },
            )
            assertEquals(listOf("f3"), db.searchDao().searchFiles(escapeLike("exam"), 20).map { it.fileId })
        }

    @Test
    fun noMatchIsEmpty() =
        runBlocking {
            seed()
            assertTrue(db.searchDao().searchCourses(escapeLike("zzz"), 20).isEmpty())
            assertTrue(db.searchDao().searchFiles(escapeLike("zzz"), 20).isEmpty())
        }

    @Test
    fun likeWildcardsAreLiteral() =
        runBlocking {
            seed()
            assertTrue(db.searchDao().searchCourses(escapeLike("%"), 20).isEmpty())
            assertTrue(db.searchDao().searchFiles(escapeLike("_"), 20).isEmpty())
        }

    @Test
    fun limitIsApplied() =
        runBlocking {
            seed()
            assertEquals(1, db.searchDao().searchCourses(escapeLike("s"), 1).size)
        }
}
