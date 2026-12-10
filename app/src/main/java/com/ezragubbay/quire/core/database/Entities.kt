package com.ezragubbay.quire.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "courses", indices = [Index("semesterKey")])
data class CourseEntity(
    @PrimaryKey val slug: String,
    val id: String,
    val name: String,
    val code: String?,
    val semester: String?,
    /** Server sortKey for [semester]; larger is more recent, 0 when the server could not parse the label. */
    val semesterKey: Int,
    val type: String,
    val fileCount: Int,
)

/** Detail-only counts, kept apart from [CourseEntity] so a list refresh never wipes them. */
@Entity(
    tableName = "course_counts",
    foreignKeys = [ForeignKey(CourseEntity::class, ["slug"], ["courseSlug"], onDelete = ForeignKey.CASCADE)],
)
data class CourseCountsEntity(
    @PrimaryKey val courseSlug: String,
    /** JSON object of kind -> count. */
    val sessionCounts: String,
    /** JSON object of type -> count. */
    val fileCounts: String,
    val noteCount: Int,
)

@Entity(
    tableName = "sessions",
    primaryKeys = ["courseSlug", "kind", "number"],
    foreignKeys = [ForeignKey(CourseEntity::class, ["slug"], ["courseSlug"], onDelete = ForeignKey.CASCADE)],
)
data class CourseSessionEntity(
    val courseSlug: String,
    val kind: String,
    val number: Int,
    val title: String,
    val date: String?,
    /** Comma-joined file ids (UUIDs, so never contain a comma). */
    val fileIds: String,
    val noteId: String?,
)

@Entity(
    tableName = "files",
    indices = [Index("courseSlug")],
    foreignKeys = [ForeignKey(CourseEntity::class, ["slug"], ["courseSlug"], onDelete = ForeignKey.CASCADE)],
)
data class CourseFileEntity(
    @PrimaryKey val fileId: String,
    val courseSlug: String,
    val title: String,
    val type: String,
    val sessionNumber: Int?,
    val sessionTitle: String?,
    val folder: String?,
    val pageCount: Int?,
    val sizeBytes: Long,
    val hasPdf: Boolean,
    val hasOriginal: Boolean,
    val hasMarkdown: Boolean,
    val updatedAt: String,
    /** Server list position (ascending); 0 for rows cached before the column existed. */
    @ColumnInfo(defaultValue = "0") val order: Int,
)

@Entity(
    tableName = "notes",
    indices = [Index("courseSlug")],
    foreignKeys = [ForeignKey(CourseEntity::class, ["slug"], ["courseSlug"], onDelete = ForeignKey.CASCADE)],
)
data class NoteEntity(
    @PrimaryKey val id: String,
    val courseSlug: String,
    val slug: String,
    val title: String,
    val sessionKind: String?,
    val sessionNumber: Int?,
    val updatedAt: String,
)

/**
 * A note's body cached for offline reading, keyed by note id. Deliberately no foreign key to `notes`: that table is
 * replaced wholesale on every list refresh, which would wipe the bodies; [NoteDao.replaceForCourse] prunes instead.
 */
@Entity(tableName = "note_bodies", indices = [Index("courseSlug")])
data class NoteBodyEntity(
    @PrimaryKey val noteId: String,
    val courseSlug: String,
    val title: String,
    val updatedAt: String,
    val markdown: String,
    val bodyNormalized: String?,
    /** `QuireJson` array of the server's resolved wiki-links. */
    val linksJson: String,
    val etag: String?,
    val fetchedAt: Long,
)

/** Persisted state of one offline download. Room is the source of truth; the worker and repository write it. */
@Entity(tableName = "downloads", indices = [Index("courseSlug")])
data class DownloadEntity(
    @PrimaryKey val fileId: String,
    val courseSlug: String,
    /** `pdf`, `original` or `markdown` (the content endpoint's `format` query value). */
    val format: String,
    /** One of [DownloadEntity.QUEUED], [RUNNING], [DONE], [FAILED]. */
    val state: String,
    /** Bytes on disk so far (the `.part` length while running, the file size once done). */
    val progressBytes: Long,
    /** Full size when known, else [UNKNOWN_TOTAL]. */
    val totalBytes: Long,
    /** Absolute path of the finished file; set only when [state] is [DONE]. */
    val localPath: String?,
    /** Validator of the bytes in the `.part` file; used with `If-Range` to resume. */
    val etag: String?,
    val error: String?,
    val updatedAt: Long,
) {
    companion object {
        const val QUEUED = "QUEUED"
        const val RUNNING = "RUNNING"
        const val DONE = "DONE"
        const val FAILED = "FAILED"
        const val UNKNOWN_TOTAL = -1L
    }
}

/** The last-read page (0-based) of one file in the PDF viewer. */
@Entity(tableName = "reading_positions")
data class ReadingPositionEntity(
    @PrimaryKey val fileId: String,
    val page: Int,
    val updatedAt: Long,
)

/** One cached chat thread (global recent list and per-course lists). No FK: threads can be cached before courses. */
@Entity(tableName = "threads", indices = [Index("courseSlug")])
data class ThreadEntity(
    @PrimaryKey val id: String,
    val courseSlug: String,
    val title: String,
    val documentId: String?,
    val createdAt: String,
    val updatedAt: String,
)

/**
 * One queued upload (PDF or Markdown picked on a course's Files or Notes tab). Room is the source of truth; the
 * worker and repository write it. [id] doubles as the `Idempotency-Key`, so every retry of the same row is safe.
 * [courseSlug] is deliberately not a foreign key: a course-list refresh must never drop a pending upload.
 */
@Entity(tableName = "uploads", indices = [Index("courseSlug")])
data class UploadEntity(
    @PrimaryKey val id: String,
    val courseSlug: String,
    /** `document`, `note` or `auto` (a Notes-tab pick the server routes; replaced by its answer). */
    val target: String,
    /** `pdf` or `markdown`. */
    val format: String,
    val displayName: String,
    /** Absolute path of the app-private staged copy. */
    val localPath: String,
    val sizeBytes: Long,
    /** One of [QUEUED], [UPLOADING], [PROCESSING], [DONE], [FAILED]. */
    val state: String,
    val progressBytes: Long,
    /** The server's job id once the POST was accepted; a retry then polls instead of posting again. */
    val serverUploadId: String?,
    val error: String?,
    /** The server accepted the job and then reported it `failed`: a Retry needs a new idempotency key. */
    val serverFailed: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
) {
    companion object {
        const val QUEUED = "QUEUED"
        const val UPLOADING = "UPLOADING"
        const val PROCESSING = "PROCESSING"
        const val DONE = "DONE"
        const val FAILED = "FAILED"
    }
}
