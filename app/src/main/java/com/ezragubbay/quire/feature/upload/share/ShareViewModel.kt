package com.ezragubbay.quire.feature.upload.share

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ezragubbay.quire.core.data.course.Course
import com.ezragubbay.quire.core.data.course.Loaded
import com.ezragubbay.quire.core.data.course.showsLoading
import com.ezragubbay.quire.core.upload.UploadQueue
import com.ezragubbay.quire.core.upload.UploadTab
import com.ezragubbay.quire.feature.courses.list.CoursesSource
import com.ezragubbay.quire.feature.upload.UploadMessage
import com.ezragubbay.quire.feature.upload.messages
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

private const val SUBSCRIPTION_TIMEOUT_MS = 5_000L

sealed interface ShareUiState {
    /** Nothing shared (or the share was handled): the sheet is not shown. */
    data object Hidden : ShareUiState

    data class Picking(
        val fileCount: Int,
        val courses: List<Course>,
        val loading: Boolean,
    ) : ShareUiState

    /** Staging the files (they are copied into app storage before the share grant can lapse). */
    data object Preparing : ShareUiState

    /** Some or all files were refused; [courseSlug] is set when at least one was queued. */
    data class Result(
        val messages: List<UploadMessage>,
        val courseSlug: String?,
    ) : ShareUiState
}

/**
 * Holds a share from another app until a course is chosen, then hands the files to the upload queue. Activity-scoped
 * and only hosted by the signed-in shell, so a share that arrives while signed out waits for pairing to finish.
 */
@HiltViewModel
class ShareViewModel
    @Inject
    constructor(
        private val uploads: UploadQueue,
        private val courses: CoursesSource,
    ) : ViewModel() {
        private sealed interface Phase {
            data object Picking : Phase

            data object Preparing : Phase

            data class Done(
                val messages: List<UploadMessage>,
                val courseSlug: String?,
            ) : Phase
        }

        /**
         * One course choice being staged. A dismiss abandons it (its queued uploads are cancelled); a new share
         * detaches it.
         */
        private class Attempt {
            @Volatile var abandoned = false
        }

        private var attempt: Attempt? = null

        private val pendingFiles = MutableStateFlow<SharedFiles?>(null)
        private val phase = MutableStateFlow<Phase>(Phase.Picking)
        private var refreshedForShare = false
        private val openCourseEvents = Channel<String>(Channel.BUFFERED)
        private val uploadStartedEvents = Channel<Unit>(Channel.BUFFERED)

        val pending: StateFlow<SharedFiles?> = pendingFiles

        /** The course to open once the files are queued. */
        val openCourse: Flow<String> = openCourseEvents.receiveAsFlow()

        /** Emits once per choice that actually queued an upload (not when every file was refused). */
        val uploadStarted: Flow<Unit> = uploadStartedEvents.receiveAsFlow()

        val state: StateFlow<ShareUiState> =
            combine(pendingFiles, phase, courses.observeCourses()) { files, phase, loaded ->
                when {
                    files == null -> ShareUiState.Hidden
                    phase is Phase.Done -> ShareUiState.Result(phase.messages, phase.courseSlug)
                    phase is Phase.Preparing -> ShareUiState.Preparing
                    else -> picking(files, loaded)
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIPTION_TIMEOUT_MS), ShareUiState.Hidden)

        private fun picking(
            files: SharedFiles,
            loaded: Loaded<List<Course>>,
        ) = ShareUiState.Picking(files.uris.size, loaded.data, loaded.showsLoading)

        /**
         * A new share replaces any pending one and takes the sheet at once, in Picking. A choice still being staged for
         * the earlier share is detached, not cancelled: its uploads continue (they show in the course's Uploads list)
         * but it never touches the sheet or navigates.
         */
        fun onShare(files: SharedFiles) {
            attempt = null
            refreshedForShare = false
            phase.value = Phase.Picking
            pendingFiles.value = files
        }

        /** Called when the sheet appears: a freshly paired install has no cached courses yet, so fetch them once. */
        fun onSheetShown() {
            if (pendingFiles.value == null || refreshedForShare) return
            refreshedForShare = true
            viewModelScope.launch {
                if (courses
                        .observeCourses()
                        .first()
                        .data
                        .isEmpty()
                ) {
                    courses.refreshCourses()
                }
            }
        }

        fun choose(slug: String) {
            val files = pendingFiles.value ?: return
            if (phase.value != Phase.Picking) return
            phase.value = Phase.Preparing
            val mine = Attempt().also { attempt = it }
            viewModelScope.launch {
                // Not cancellable: a view model cleared mid-staging must still undo an abandoned attempt's uploads.
                withContext(NonCancellable) {
                    val result = uploads.enqueue(slug, UploadTab.FILES, files.uris) { mine.abandoned }
                    if (attempt !== mine) {
                        // Dismissed or replaced while staging: staging stops early once abandoned, but files queued
                        // before that are undone here.
                        if (mine.abandoned) result.enqueuedIds.forEach { uploads.cancel(it) }
                        return@withContext
                    }
                    attempt = null
                    if (result.enqueuedIds.isNotEmpty()) uploadStartedEvents.trySend(Unit)
                    val messages = result.messages()
                    if (messages.isEmpty()) {
                        clear()
                        openCourseEvents.send(slug)
                    } else {
                        phase.value = Phase.Done(messages, slug.takeIf { result.enqueuedIds.isNotEmpty() })
                    }
                }
            }
        }

        /** The Result sheet's button: close it, and open the course when something was queued. */
        fun finish() {
            val slug = (phase.value as? Phase.Done)?.courseSlug
            clear()
            if (slug != null) openCourseEvents.trySend(slug)
        }

        /**
         * Closes the sheet. When files are still being staged this abandons that attempt: staging stops before the next
         * file and schedules nothing more, what was already queued is cancelled, and nothing navigates or shows a
         * result. This holds even if the view model is cleared first. (A view model cleared mid-prepare without a
         * dismiss, for example the activity finishing, keeps its uploads: that is unchanged.)
         */
        fun dismiss() {
            attempt?.abandoned = true
            clear()
        }

        private fun clear() {
            attempt = null
            pendingFiles.value = null
            phase.value = Phase.Picking
        }
    }
