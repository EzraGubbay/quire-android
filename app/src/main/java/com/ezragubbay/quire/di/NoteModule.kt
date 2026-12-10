package com.ezragubbay.quire.di

import com.ezragubbay.quire.core.data.note.NoteRepository
import com.ezragubbay.quire.core.database.NoteBodyDao
import com.ezragubbay.quire.core.database.QuireDatabase
import com.ezragubbay.quire.core.network.BrowseApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Offline note bodies: the DAO and the repository that revalidates them. */
@Module
@InstallIn(SingletonComponent::class)
object NoteModule {
    @Provides
    fun noteBodyDao(db: QuireDatabase): NoteBodyDao = db.noteBodyDao()

    @Provides
    @Singleton
    fun noteRepository(
        dao: NoteBodyDao,
        api: BrowseApi,
    ) = NoteRepository(dao, api)
}
