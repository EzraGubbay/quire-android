package com.ezragubbay.quire.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * JVM check of the 6 -> 7 migration: builds a real v6 database from the exported schema, then lets Room migrate it
 * (Room throws on open if the migrated schema does not match the entities).
 */
@RunWith(RobolectricTestRunner::class)
class QuireDatabaseMigration6To7Test {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun createV6(path: File) {
        val schema = JSONObject(File("schemas/com.ezragubbay.quire.core.database.QuireDatabase/6.json").readText())
        val database = schema.getJSONObject("database")
        val raw = SQLiteDatabase.openOrCreateDatabase(path, null)
        val entities = database.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            raw.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) {
                raw.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
        }
        val setup = database.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) raw.execSQL(setup.getString(i))
        raw.execSQL(
            "INSERT INTO courses (slug, id, name, code, semester, semesterKey, type, fileCount) " +
                "VALUES ('c1', 'id1', 'C1', NULL, NULL, 0, 'lecture', 1)",
        )
        raw.execSQL(
            "INSERT INTO files (fileId, courseSlug, title, type, sessionNumber, sessionTitle, folder, pageCount, " +
                "sizeBytes, hasPdf, hasOriginal, hasMarkdown, updatedAt, `order`) " +
                "VALUES ('f1', 'c1', 'T', 'lecture', NULL, NULL, NULL, NULL, 1, 1, 0, 0, '2026-11-02T09:30:00Z', 0)",
        )
        raw.execSQL("PRAGMA user_version = 6")
        raw.close()
    }

    @Test
    fun v6DatabaseMigratesAndKeepsCachedFiles() =
        runBlocking {
            val path = context.getDatabasePath("migrate-6-7.db").also { it.parentFile?.mkdirs() }
            createV6(path)

            val db =
                Room
                    .databaseBuilder(context, QuireDatabase::class.java, path.path)
                    .addMigrations(*ALL_MIGRATIONS)
                    .build()
            val files = db.fileDao().getForCourse("c1")
            val body = db.noteBodyDao().get("n1")
            db.noteBodyDao().upsert(NoteBodyEntity("n1", "c1", "T", "x", "md", null, "[]", null, 1L))
            val stored = db.noteBodyDao().get("n1")
            db.close()

            assertEquals(listOf("f1"), files.map { it.fileId })
            assertNull(body)
            assertEquals("md", stored?.markdown)
        }
}
