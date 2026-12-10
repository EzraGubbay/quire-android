package com.ezragubbay.quire.push

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationPromptStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scopes = mutableListOf<CoroutineScope>()
    private val file: File by lazy { tmp.newFile("settings.preferences_pb").also { it.delete() } }

    @After
    fun tearDown() = scopes.forEach { it.cancel() }

    /** A store over [file]; a second call closes the earlier stores first, as a fresh process would. */
    private suspend fun TestScope.store(): NotificationPromptStore {
        scopes.forEach { it.coroutineContext.job.cancelAndJoin() }
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()).also { scopes += it }
        return NotificationPromptStore(PreferenceDataStoreFactory.create(scope = scope) { file })
    }

    @Test
    fun uploadPermissionAsked_defaultsToFalse() =
        runTest(timeout = 30.seconds) {
            assertFalse(store().uploadPermissionAsked())
        }

    @Test
    fun uploadPermissionAsked_persistsAcrossInstances() =
        runTest(timeout = 30.seconds) {
            store().markUploadPermissionAsked()

            assertTrue(store().uploadPermissionAsked())
        }
}
