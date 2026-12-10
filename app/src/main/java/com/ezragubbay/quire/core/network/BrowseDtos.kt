package com.ezragubbay.quire.core.network

import kotlinx.serialization.Serializable

/** Server-computed semester ordering key (`year`, open-set `term`, comparable `sortKey`). */
@Serializable
data class SemesterKeyDto(
    val year: Int,
    val term: String,
    val sortKey: Int,
)

/** `GET /courses` item. `type` is the server label as sent; unknown values are tolerated. */
@Serializable
data class CourseSummaryDto(
    val slug: String,
    val id: String,
    val name: String,
    val code: String? = null,
    val semester: String? = null,
    val type: String = "other",
    val fileCount: Int = 0,
    val semesterKey: SemesterKeyDto? = null,
)

/** Per-kind / per-type counts of `GET /courses/{course}`. Keys are server labels (`lecture`, `homework`, ...). */
@Serializable
data class CourseCountsDto(
    val sessions: Map<String, Int> = emptyMap(),
    val files: Map<String, Int> = emptyMap(),
    val notes: Int = 0,
)

/** `GET /courses/{course}`: the [CourseSummaryDto] fields (flat, as on the wire) plus [counts]. */
@Serializable
data class CourseDetailDto(
    val slug: String,
    val id: String,
    val name: String,
    val code: String? = null,
    val semester: String? = null,
    val type: String = "other",
    val fileCount: Int = 0,
    val semesterKey: SemesterKeyDto? = null,
    val counts: CourseCountsDto = CourseCountsDto(),
) {
    fun toSummary() = CourseSummaryDto(slug, id, name, code, semester, type, fileCount, semesterKey)
}

/** `GET /courses/{course}/sessions` item; `kind` is `lecture` or `recitation`. */
@Serializable
data class CourseSessionDto(
    val kind: String,
    val number: Int,
    val title: String,
    val date: String? = null,
    val fileIds: List<String> = emptyList(),
    val noteId: String? = null,
)

@Serializable
data class FileSessionRefDto(
    val number: Int,
    val title: String,
)

/** `GET /courses/{course}/files` item. `type` is one of lecture/recitation/homework/exam/book/paper/other. */
@Serializable
data class CourseFileDto(
    val fileId: String,
    val title: String,
    val type: String,
    val session: FileSessionRefDto? = null,
    val folder: String? = null,
    val pageCount: Int? = null,
    val sizeBytes: Long = 0,
    val hasPdf: Boolean = false,
    val hasOriginal: Boolean = false,
    val hasMarkdown: Boolean = false,
    val updatedAt: String = "",
    val order: Int = 0,
)

@Serializable
data class NoteSessionRefDto(
    val kind: String,
    val number: Int,
)

/** `GET /courses/{course}/notes` item. */
@Serializable
data class NoteDto(
    val id: String,
    val slug: String,
    val title: String,
    val session: NoteSessionRefDto? = null,
    val updatedAt: String = "",
)

/** `GET /courses/{course}/notes/{noteId}`: one note with its raw Markdown body. */
@Serializable
data class NoteDetailDto(
    val id: String,
    val slug: String,
    val title: String,
    val updatedAt: String = "",
    val markdown: String = "",
    /** The body after the server's math-delimiter normalization, what the web reader renders (contract 1.9.0). */
    val bodyNormalized: String? = null,
    /** Wiki-links found in the body, resolved by the server (contract 1.9.0). */
    val links: List<NoteLinkDto> = emptyList(),
)

/**
 * One `[[target]]` wiki-link of a note. [kind] is an open string set (`note`, `document`, others later);
 * [resolvedId] is null when the server found no match.
 */
@Serializable
data class NoteLinkDto(
    val target: String,
    val resolvedId: String? = null,
    val kind: String? = null,
)
