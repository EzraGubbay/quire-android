package com.ezragubbay.quire.core.network

/** Read-only browse surface of the mobile API. [QuireClient] implements it; repositories depend on this seam. */
interface BrowseApi {
    suspend fun courses(): ApiResult<List<CourseSummaryDto>>

    suspend fun course(slug: String): ApiResult<CourseDetailDto>

    suspend fun sessions(slug: String): ApiResult<List<CourseSessionDto>>

    suspend fun files(slug: String): ApiResult<List<CourseFileDto>>

    suspend fun notes(slug: String): ApiResult<List<NoteDto>>

    suspend fun note(
        slug: String,
        noteId: String,
    ): ApiResult<NoteDetailDto>

    /**
     * Conditional note fetch: sends [etag] as `If-None-Match` when non-null. A 304 is [NoteFetch.NotModified], a 200 is
     * [NoteFetch.Fresh] with the response `ETag`.
     */
    suspend fun noteIfChanged(
        slug: String,
        noteId: String,
        etag: String?,
    ): ApiResult<NoteFetch>
}

/** Outcome of a conditional note fetch. */
sealed interface NoteFetch {
    data class Fresh(
        val note: NoteDetailDto,
        val etag: String?,
    ) : NoteFetch

    data object NotModified : NoteFetch
}
