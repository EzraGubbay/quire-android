package com.ezragubbay.quire.di

import com.ezragubbay.quire.BuildConfig
import com.ezragubbay.quire.core.network.ChatApi
import com.ezragubbay.quire.core.network.ChatStreamApi
import com.ezragubbay.quire.core.network.ContentApi
import com.ezragubbay.quire.core.network.NetworkOptions
import com.ezragubbay.quire.core.network.QuireClient
import com.ezragubbay.quire.core.network.QuireClientFactory
import com.ezragubbay.quire.core.network.ServerConfigProvider
import com.ezragubbay.quire.core.network.SessionEvents
import com.ezragubbay.quire.core.network.TokenCache
import com.ezragubbay.quire.core.network.TokenProvider
import com.ezragubbay.quire.core.network.UploadApi
import com.ezragubbay.quire.core.upload.UploadLimitsStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Network graph. [TokenProvider] and [ServerConfigProvider] are bound by the secure-storage module (#25);
 * this module only consumes them.
 */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun sessionEvents(): SessionEvents = SessionEvents()

    /** Inject this to call `invalidate()` on sign-out or after pairing a new token. */
    @Provides
    @Singleton
    fun tokenCache(tokens: TokenProvider): TokenCache = TokenCache(tokens)

    @Provides
    @Singleton
    fun contentApi(
        config: ServerConfigProvider,
        tokens: TokenCache,
        events: SessionEvents,
    ): ContentApi =
        QuireClientFactory.contentApi(
            config = config,
            tokens = tokens,
            events = events,
            options =
                NetworkOptions(
                    allowCleartextLocal = BuildConfig.ALLOW_CLEARTEXT_LOCAL,
                    debugLogging = BuildConfig.DEBUG,
                ),
        )

    @Provides
    @Singleton
    fun uploadApi(
        config: ServerConfigProvider,
        tokens: TokenCache,
        events: SessionEvents,
    ): UploadApi =
        QuireClientFactory.uploadApi(
            config = config,
            tokens = tokens,
            events = events,
            options =
                NetworkOptions(
                    allowCleartextLocal = BuildConfig.ALLOW_CLEARTEXT_LOCAL,
                    debugLogging = BuildConfig.DEBUG,
                ),
        )

    @Provides
    @Singleton
    fun chatStreamApi(
        config: ServerConfigProvider,
        tokens: TokenCache,
        events: SessionEvents,
    ): ChatStreamApi =
        QuireClientFactory.chatStreamApi(
            config = config,
            tokens = tokens,
            events = events,
            options =
                NetworkOptions(
                    allowCleartextLocal = BuildConfig.ALLOW_CLEARTEXT_LOCAL,
                    debugLogging = BuildConfig.DEBUG,
                ),
        )

    @Provides
    @Singleton
    fun chatApi(
        config: ServerConfigProvider,
        tokens: TokenCache,
        events: SessionEvents,
    ): ChatApi =
        QuireClientFactory.chatApi(
            QuireClientFactory.okHttpClient(
                config,
                tokens,
                events,
                NetworkOptions(
                    allowCleartextLocal = BuildConfig.ALLOW_CLEARTEXT_LOCAL,
                    debugLogging = BuildConfig.DEBUG,
                ),
            ),
        )

    @Provides
    @Singleton
    fun quireClient(
        config: ServerConfigProvider,
        tokens: TokenCache,
        events: SessionEvents,
        uploadLimits: UploadLimitsStore,
    ): QuireClient =
        QuireClientFactory.create(
            config = config,
            tokens = tokens,
            events = events,
            options =
                NetworkOptions(
                    allowCleartextLocal = BuildConfig.ALLOW_CLEARTEXT_LOCAL,
                    debugLogging = BuildConfig.DEBUG,
                ),
            onMe = { me ->
                uploadLimits.update(me.limits)
                uploadLimits.updateApiVersion(me.apiVersion)
            },
        )
}
