package com.ezragubbay.quire.core.data.session

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

/**
 * DataStore and the repository's eager `state` collection run on the runTest scheduler (backgroundScope), never on a
 * real dispatcher: every wait is deterministic and bounded by runTest's timeout, so a lost emission fails fast with a
 * coroutine dump instead of hanging the JVM.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val cipher = FakeCipher()
    private val file: File by lazy { tmp.newFile("session.preferences_pb").also { it.delete() } }

    private fun sessionTest(body: suspend TestScope.() -> Unit) = runTest(timeout = TIMEOUT, testBody = body)

    private fun TestScope.store(scope: CoroutineScope = backgroundScope): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = scope) { file }

    private fun TestScope.repo(dataStore: DataStore<Preferences> = store()) =
        SessionRepository(dataStore, cipher, backgroundScope)

    private suspend fun SessionRepository.signInDefault() = signIn(SERVER, TOKEN, "ezra", "Pixel 9")

    @Test
    fun freshStore_isSignedOut_withNoToken() =
        sessionTest {
            val repo = repo()
            assertEquals(SessionState.SignedOut, repo.current())
            assertNull(repo.token())
        }

    @Test
    fun signIn_exposesSignedInState_andToken() =
        sessionTest {
            val repo = repo()
            repo.signInDefault()
            assertEquals(SessionState.SignedIn(SERVER, "ezra", "Pixel 9"), repo.current())
            assertEquals(TOKEN, repo.token())
            assertEquals(
                SessionState.SignedIn(SERVER, "ezra", "Pixel 9"),
                repo.state.first { it is SessionState.SignedIn },
            )
        }

    @Test
    fun tokenOrNull_isNullImmediately_whenSignedOut() =
        sessionTest {
            assertNull(repo().tokenOrNull())
        }

    @Test
    fun tokenOrNull_isWarmAfterSignIn_andClearedOnSignOut() =
        sessionTest {
            val repo = repo()
            repo.signInDefault()
            advanceUntilIdle()
            assertEquals(TOKEN, repo.tokenOrNull())

            repo.signOut()
            advanceUntilIdle()
            assertNull(repo.tokenOrNull())
        }

    @Test
    fun tokenOrNull_isRestoredByEagerCollection_withoutBlockingRead() =
        sessionTest {
            val dataStore = store()
            repo(dataStore).signInDefault()
            val restored = repo(dataStore)
            restored.state.first { it is SessionState.SignedIn }
            assertEquals(TOKEN, restored.tokenOrNull())
        }

    @Test
    fun signOut_clearsSessionAndToken() =
        sessionTest {
            val repo = repo()
            repo.signInDefault()
            repo.signOut()
            assertEquals(SessionState.SignedOut, repo.current())
            assertNull(repo.token())
            assertEquals(SessionState.SignedOut, repo.state.first { it is SessionState.SignedOut })
        }

    @Test
    fun restore_survivesNewRepositoryOverSameFile() =
        sessionTest {
            // Simulate a process restart: the first DataStore must be closed before another opens the same file.
            val firstScope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
            val first = SessionRepository(store(firstScope), cipher, firstScope)
            first.signInDefault()
            firstScope.coroutineContext[Job]!!.cancelAndJoin()
            val restored = repo()
            assertEquals(SessionState.SignedIn(SERVER, "ezra", "Pixel 9"), restored.current())
            assertEquals(TOKEN, restored.token())
        }

    @Test
    fun signIn_overwritesPreviousSession() =
        sessionTest {
            val repo = repo()
            repo.signInDefault()
            repo.signIn("https://other.example", "tok-2", "someone", "Tablet")
            assertEquals(SessionState.SignedIn("https://other.example", "someone", "Tablet"), repo.current())
            assertEquals("tok-2", repo.token())
        }

    @Test
    fun plainToken_isNeverWrittenToDisk() =
        sessionTest {
            val repo = repo()
            repo.signInDefault()
            repo.current()
            val raw = file.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse("token leaked to disk", raw.contains(TOKEN))
            assertTrue("store file should exist", file.length() > 0)
        }

    @Test
    fun undecryptableStore_resolvesToSignedOut_andIsCleared() =
        sessionTest {
            val repo = repo()
            repo.signInDefault()
            cipher.failDecrypt = true
            assertEquals(SessionState.SignedOut, repo.current())
            assertNull(repo.token())
            cipher.failDecrypt = false
            assertEquals(SessionState.SignedOut, repo.current())
        }

    @Test
    fun corruptedPayload_resolvesToSignedOut() =
        sessionTest {
            val dataStore = store()
            dataStore.edit { it[stringPreferencesKey("session_blob")] = "!!!not-base64!!!" }
            assertEquals(SessionState.SignedOut, repo(dataStore).current())
        }

    @Test
    fun decryptableButMalformedJson_resolvesToSignedOut() =
        sessionTest {
            val dataStore = store()
            val blob =
                java.util.Base64
                    .getEncoder()
                    .encodeToString(cipher.encrypt("{nope".toByteArray()))
            dataStore.edit { it[stringPreferencesKey("session_blob")] = blob }
            assertEquals(SessionState.SignedOut, repo(dataStore).current())
        }

    @Test
    fun state_recoversFromATransientReadError_andWarmsTheToken() =
        sessionTest {
            val dataStore = store()
            repo(dataStore).signInDefault()
            val restored = repo(FlakyDataStore(dataStore, failures = 1))
            advanceTimeBy(RETRY_WINDOW_MS)
            runCurrent()
            assertEquals(SessionState.SignedIn(SERVER, "ezra", "Pixel 9"), restored.state.value)
            assertEquals(TOKEN, restored.tokenOrNull())
        }

    @Test
    fun state_followsALaterSignIn_afterAReadError() =
        sessionTest {
            val repo = repo(FlakyDataStore(store(), failures = 1))
            advanceTimeBy(RETRY_WINDOW_MS)
            runCurrent()
            repo.signInDefault()
            advanceTimeBy(RETRY_WINDOW_MS)
            runCurrent()
            assertEquals(SessionState.SignedIn(SERVER, "ezra", "Pixel 9"), repo.state.value)
        }

    @Test
    fun persistentReadErrors_areRetriedWithBackoff_notInATightLoop() =
        sessionTest {
            val flaky = FlakyDataStore(store(), failures = Int.MAX_VALUE)
            val repo = repo(flaky)
            advanceTimeBy(10_000)
            runCurrent()
            assertTrue("reads=${flaky.reads}", flaky.reads in 2..5)
            assertEquals(SessionState.SignedOut, repo.state.value)
        }

    @Test
    fun readBackoff_resetsAfterEachGoodRead() =
        sessionTest {
            val dataStore = store()
            repo(dataStore).signInDefault()
            val blipping = BlippingDataStore(dataStore, blips = 6)
            val restored = repo(blipping)
            advanceTimeBy(6_500)
            runCurrent()
            // Every blip follows a good read, so each retry waits the base 1 s (6 blips -> 7 reads by 6.5 s).
            assertEquals(7, blipping.reads)
            assertEquals(SessionState.SignedIn(SERVER, "ezra", "Pixel 9"), restored.state.value)
        }

    @Test
    fun signedOutState_hasNoTokenInToString() {
        assertFalse(SessionState.SignedIn(SERVER, "ezra", "Pixel 9").toString().contains(TOKEN))
    }

    private class FlakyDataStore(
        private val delegate: DataStore<Preferences>,
        var failures: Int,
    ) : DataStore<Preferences> {
        var reads = 0

        override val data: Flow<Preferences> =
            flow {
                reads++
                if (failures > 0) {
                    failures--
                    throw IOException("read failed")
                }
                emitAll(delegate.data)
            }

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
            delegate.updateData(transform)
    }

    /** Each read emits the real value and then fails, [blips] times; afterwards it behaves like the delegate. */
    private class BlippingDataStore(
        private val delegate: DataStore<Preferences>,
        var blips: Int,
    ) : DataStore<Preferences> {
        var reads = 0

        override val data: Flow<Preferences> =
            flow {
                reads++
                if (blips > 0) {
                    blips--
                    emit(delegate.data.first())
                    throw IOException("read blipped")
                }
                emitAll(delegate.data)
            }

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
            delegate.updateData(transform)
    }

    private companion object {
        const val SERVER = "https://quire.example.com"
        const val TOKEN = "tok-SECRET-1234567890"
        const val RETRY_WINDOW_MS = 2_000L
        val TIMEOUT = 30.seconds
    }
}
