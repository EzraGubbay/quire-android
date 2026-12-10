package com.ezragubbay.quire.feature.chat.ask

import com.ezragubbay.quire.core.data.chat.ThreadRepository
import com.ezragubbay.quire.core.data.course.toModel
import com.ezragubbay.quire.core.database.QuireDatabase
import com.ezragubbay.quire.core.network.ApiResult
import com.ezragubbay.quire.core.network.ThreadDto
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject

/** What 'Ask about this document' needs from the data layer (a seam so the view model is testable without HTTP). */
interface DocumentThreadSource {
    /** The server's get-or-create thread for the file: the one the web Ask panel opens. */
    suspend fun fileThread(
        slug: String,
        fileId: String,
    ): ApiResult<ThreadDto>

    /** The file's cached title, or null when it is not cached. */
    suspend fun cachedTitle(
        slug: String,
        fileId: String,
    ): String?
}

class RepositoryDocumentThreadSource
    @Inject
    constructor(
        private val repository: ThreadRepository,
        private val db: QuireDatabase,
    ) : DocumentThreadSource {
        override suspend fun fileThread(
            slug: String,
            fileId: String,
        ) = repository.fileThread(slug, fileId)

        override suspend fun cachedTitle(
            slug: String,
            fileId: String,
        ): String? =
            db
                .fileDao()
                .getForCourse(slug)
                .firstOrNull { it.fileId == fileId }
                ?.toModel()
                ?.title
    }

@Module
@InstallIn(SingletonComponent::class)
internal interface DocumentThreadSourceModule {
    @Binds
    fun documentThreadSource(impl: RepositoryDocumentThreadSource): DocumentThreadSource
}
