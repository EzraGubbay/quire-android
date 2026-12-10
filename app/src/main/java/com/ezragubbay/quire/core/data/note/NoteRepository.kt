package com.ezragubbay.quire.core.data.note

import com.ezragubbay.quire.core.database.NoteBodyDao
import com.ezragubbay.quire.core.database.NoteBodyEntity
import com.ezragubbay.quire.core.network.ApiResult
import com.ezragubbay.quire.core.network.BrowseApi
import com.ezragubbay.quire.core.network.NoteFetch
import com.ezragubbay.quire.core.network.NoteLinkDto
import com.ezragubbay.quire.core.network.QuireJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer

/** A note body held for offline reading. [links] are the server-resolved wiki-links of [markdown]. */
data class CachedNote(
    val id: String,
    val courseSlug: String,
    val title: String,
    val updatedAt: String,
    val markdown: String,
    val bodyNormalized: String?,
    val links: List<NoteLink>,
)

data class NoteLink(
    val target: String,
    val resolvedId: String?,
    val kind: String?,
)

/**
 * Serves a note's body from Room and revalidates it with the server's ETag. A failed refresh never clears the
 * cache; only a 404 does, because the note is gone.
 */
class NoteRepository(
    private val dao: NoteBodyDao,
    private val api: BrowseApi,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun observe(noteId: String): Flow<CachedNote?> = dao.observe(noteId).map { it?.toModel() }

    /** Revalidates the cached body. Returns null on success (fresh or not modified), else the failure. */
    suspend fun refresh(
        slug: String,
        noteId: String,
    ): ApiResult.Failure? {
        val cached = dao.get(noteId)
        val first = api.noteIfChanged(slug, noteId, cached?.etag)
        // A 304 means "keep what you have", but the row can be gone (cleared or deleted since the read above):
        // fetch the body once more, unconditionally, instead of leaving the reader with nothing to show.
        val notModifiedWithoutBody =
            first is ApiResult.Success &&
                first.value == NoteFetch.NotModified &&
                (cached == null || dao.touch(noteId, clock()) == 0)
        val result = if (notModifiedWithoutBody) api.noteIfChanged(slug, noteId, null) else first
        return when (result) {
            is ApiResult.Success -> {
                when (val fetch = result.value) {
                    is NoteFetch.Fresh -> dao.upsert(fetch.toEntity(slug, clock()))
                    NoteFetch.NotModified -> if (notModifiedWithoutBody) return NO_CACHED_BODY
                }
                null
            }
            is ApiResult.Failure -> {
                if (result is ApiResult.Failure.NotFound) dao.delete(noteId)
                result
            }
        }
    }

    private fun NoteFetch.Fresh.toEntity(
        slug: String,
        now: Long,
    ) = NoteBodyEntity(
        noteId = note.id,
        courseSlug = slug,
        title = note.title,
        updatedAt = note.updatedAt,
        markdown = note.markdown,
        bodyNormalized = note.bodyNormalized,
        linksJson = QuireJson.encodeToString(LINKS, note.links),
        etag = etag,
        fetchedAt = now,
    )

    private fun NoteBodyEntity.toModel() =
        CachedNote(
            id = noteId,
            courseSlug = courseSlug,
            title = title,
            updatedAt = updatedAt,
            markdown = markdown,
            bodyNormalized = bodyNormalized,
            links = decodeLinks(linksJson),
        )

    private fun decodeLinks(json: String): List<NoteLink> =
        try {
            QuireJson.decodeFromString(LINKS, json).map { NoteLink(it.target, it.resolvedId, it.kind) }
        } catch (_: SerializationException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }

    private companion object {
        val LINKS = ListSerializer(NoteLinkDto.serializer())
        val NO_CACHED_BODY = ApiResult.Failure.Server(304, "Not modified, but no cached body")
    }
}
