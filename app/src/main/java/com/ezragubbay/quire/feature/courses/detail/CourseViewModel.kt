package com.ezragubbay.quire.feature.courses.detail

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ezragubbay.quire.core.data.course.CourseDetail
import com.ezragubbay.quire.core.data.course.CourseFile
import com.ezragubbay.quire.core.data.course.CourseNote
import com.ezragubbay.quire.core.data.course.CourseRepository
import com.ezragubbay.quire.core.data.course.CourseSession
import com.ezragubbay.quire.core.data.course.Loaded
import com.ezragubbay.quire.core.data.course.SyncState
import com.ezragubbay.quire.core.designsystem.theme.FileType
import com.ezragubbay.quire.core.download.DownloadItem
import com.ezragubbay.quire.core.download.DownloadRepository
import com.ezragubbay.quire.core.download.DownloadState
import com.ezragubbay.quire.core.upload.UploadItem
import com.ezragubbay.quire.core.upload.UploadQueue
import com.ezragubbay.quire.core.upload.UploadTab
import com.ezragubbay.quire.core.upload.UploadTarget
import com.ezragubbay.quire.feature.courses.files.FileSort
import com.ezragubbay.quire.feature.courses.files.FilesView
import com.ezragubbay.quire.feature.courses.files.buildFilesView
import com.ezragubbay.quire.feature.courses.files.parseSelectedTypes
import com.ezragubbay.quire.feature.courses.files.tag
import com.ezragubbay.quire.feature.upload.UploadMessage
import com.ezragubbay.quire.feature.upload.messages
import com.ezragubbay.quire.feature.upload.routedToDocuments
import com.ezragubbay.quire.sync.PinController
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val SUBSCRIPTION_TIMEOUT_MS = 5_000L
private const val FILTER_KEY = "sessionFilter"
private const val FILE_TYPES_KEY = "fileTypes"
private const val FILE_SORT_KEY = "fileSort"

/** What the course screen needs from the data layer (a seam so the ViewModel is testable without Room). */
interface CourseSource {
    fun observeCourse(slug: String): Flow<Loaded<CourseDetail?>>

    fun observeSessions(slug: String): Flow<Loaded<List<CourseSession>>>

    fun observeFiles(slug: String): Flow<Loaded<List<CourseFile>>>

    fun observeNotes(slug: String): Flow<Loaded<List<CourseNote>>>

    /** Download state per file id for this course; a file without an entry is not downloaded. */
    fun observeDownloads(slug: String): Flow<Map<String, DownloadState>>

    suspend fun refresh(slug: String): SyncState
}

class RepositoryCourseSource
    @Inject
    constructor(
        private val repository: CourseRepository,
        private val downloads: DownloadRepository,
    ) : CourseSource {
        override fun observeCourse(slug: String) = repository.observeCourse(slug)

        override fun observeSessions(slug: String) = repository.observeSessions(slug)

        override fun observeFiles(slug: String) = repository.observeFiles(slug)

        override fun observeNotes(slug: String) = repository.observeNotes(slug)

        override fun observeDownloads(slug: String) = downloads.observeAll().map { it.downloadStatesFor(slug) }

        override suspend fun refresh(slug: String) = repository.refreshCourse(slug)
    }

@Module
@InstallIn(SingletonComponent::class)
internal interface CourseSourceModule {
    @Binds
    fun courseSource(impl: RepositoryCourseSource): CourseSource
}

/** The session kinds the Sessions tab can filter by; [key] is the server `kind` and the test-tag segment. */
enum class SessionKind(
    val key: String,
) {
    LECTURE("lecture"),
    RECITATION("recitation"),
}

/** A deck attached to a session; [title] is null when the file is not (yet) cached. */
data class SessionDeck(
    val fileId: String,
    val title: String?,
)

data class SessionRow(
    val kind: String,
    val number: Int,
    val title: String,
    val date: String?,
    val decks: List<SessionDeck>,
    val hasNote: Boolean,
) {
    /** The `session-row-{tag}` test-tag segment. */
    val tag: String get() = "$kind-$number"
}

sealed interface CourseUiState {
    /** First load: nothing cached yet and the refresh is running. */
    data object Loading : CourseUiState

    /** Refresh failed and there is no cache to show. */
    data object Error : CourseUiState

    data class Content(
        val title: String,
        /** `code · semester`, or null when neither is known. */
        val subtitle: String?,
        val sessionFilter: SessionKind,
        /** Sessions of [sessionFilter], in timeline order. */
        val sessions: List<SessionRow>,
        val files: List<CourseFile>,
        /** [files] filtered, sorted and grouped for the Files tab. */
        val filesView: FilesView,
        val notes: List<CourseNote>,
        /** Network is down but cached data is shown. */
        val offline: Boolean,
        /** The course is pinned 'Available offline'. */
        val pinned: Boolean = false,
        /** The storage cap is holding auto-download back. */
        val capWarning: Boolean = false,
        /** Pending and failed uploads that end up in Documents (the Files tab). */
        val fileUploads: List<UploadItem> = emptyList(),
        /** Pending and failed Markdown uploads that end up in Notes. */
        val noteUploads: List<UploadItem> = emptyList(),
        /** Picked files are being copied for upload (a large pick can take a while). */
        val preparingUpload: Boolean = false,
        /** Download state per fileId; a file without an entry is not downloaded. */
        val downloads: Map<String, DownloadState> = emptyMap(),
    ) : CourseUiState
}

/** Sessions of [kind] as a timeline: by date (undated last), then by number. */
internal fun List<CourseSession>.timeline(kind: SessionKind): List<CourseSession> =
    filter { it.kind == kind.key }.sortedWith(
        compareBy<CourseSession> { it.date == null }.thenBy { it.date }.thenBy { it.number },
    )

/** Download state of this course's files, keyed by file id. */
internal fun List<DownloadItem>.downloadStatesFor(slug: String): Map<String, DownloadState> =
    filter { it.courseSlug == slug }.associate { it.fileId to it.state }

private data class Bundle(
    val detail: Loaded<CourseDetail?>,
    val sessions: List<CourseSession>,
    val files: List<CourseFile>,
    val notes: List<CourseNote>,
    /** (pinned, cap warning). */
    val pin: Pair<Boolean, Boolean>,
    val uploads: List<UploadItem> = emptyList(),
    val preparing: Boolean = false,
    val downloads: Map<String, DownloadState> = emptyMap(),
)

/** The flows besides the course data that feed the screen state. */
private data class Extras(
    val selection: Triple<String?, ArrayList<String>?, String?>,
    val pin: Pair<Boolean, Boolean>,
    val uploads: List<UploadItem>,
    val preparing: Boolean,
    val downloads: Map<String, DownloadState>,
)

private fun toUiState(
    bundle: Bundle,
    selected: SessionKind?,
    slug: String,
    fileTypes: Set<FileType>,
    fileSort: FileSort,
): CourseUiState {
    val detail = bundle.detail.data
    val state = bundle.detail.state
    if (detail == null) {
        return when {
            state is SyncState.Failed -> CourseUiState.Error
            else -> CourseUiState.Loading
        }
    }
    val filter =
        selected
            ?: if (bundle.sessions.any { it.kind == SessionKind.LECTURE.key }) {
                SessionKind.LECTURE
            } else if (bundle.sessions.isNotEmpty()) {
                SessionKind.RECITATION
            } else {
                SessionKind.LECTURE
            }
    val titles = bundle.files.associate { it.fileId to it.title }
    val course = detail.course
    return CourseUiState.Content(
        title = course.name.ifBlank { slug },
        subtitle =
            listOfNotNull(course.code, course.semester)
                .filter(String::isNotBlank)
                .joinToString(" · ")
                .ifEmpty { null },
        sessionFilter = filter,
        sessions =
            bundle.sessions.timeline(filter).map { s ->
                SessionRow(
                    kind = s.kind,
                    number = s.number,
                    title = s.title,
                    date = s.date,
                    decks = s.fileIds.map { SessionDeck(it, titles[it]) },
                    hasNote = s.noteId != null,
                )
            },
        files = bundle.files,
        filesView = buildFilesView(bundle.files, fileTypes, fileSort),
        notes = bundle.notes,
        offline = (state as? SyncState.Failed)?.isOffline == true,
        pinned = bundle.pin.first,
        capWarning = bundle.pin.second,
        fileUploads = bundle.uploads.filter { it.target == UploadTarget.DOCUMENT },
        // AUTO: picked on the Notes tab, the server has not said yet where it goes.
        noteUploads = bundle.uploads.filter { it.target == UploadTarget.NOTE || it.target == UploadTarget.AUTO },
        preparingUpload = bundle.preparing,
        downloads = bundle.downloads,
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CourseViewModel
    @Inject
    constructor(
        private val savedState: SavedStateHandle,
        private val source: CourseSource,
        private val pins: PinController,
        private val uploads: UploadQueue,
    ) : ViewModel() {
        // Type-safe navigation puts the route's `slug` argument in the SavedStateHandle.
        private val slug: String = checkNotNull(savedState["slug"])

        /** The explicit Lectures / Recitations choice (survives process death); null picks a default. */
        private val selectedFilter = savedState.getStateFlow<String?>(FILTER_KEY, null)

        /** Files-tab filter and sort, kept in the SavedStateHandle so they survive rotation and process death. */
        private val fileTypes = savedState.getStateFlow<ArrayList<String>?>(FILE_TYPES_KEY, null)
        private val fileSort = savedState.getStateFlow<String?>(FILE_SORT_KEY, null)

        private val selection = combine(selectedFilter, fileTypes, fileSort) { f, t, s -> Triple(f, t, s) }

        /** Number of picks being staged for upload; a second pick must not hide the first one's "Preparing". */
        private val preparing = MutableStateFlow(0)

        /** (pinned, cap warning) for this course. */
        private val pinState =
            combine(pins.observePinned(), pins.observeCapWarning()) { pinned, warn ->
                (slug in pinned) to
                    warn
            }

        val state: StateFlow<CourseUiState> =
            combine(
                source.observeCourse(slug),
                source.observeSessions(slug),
                source.observeFiles(slug),
                source.observeNotes(slug),
                combine(
                    selection,
                    pinState,
                    uploads.observe(slug),
                    preparing,
                    source.observeDownloads(slug),
                ) { sel, pin, up, prep, dl -> Extras(sel, pin, up, prep > 0, dl) },
            ) { detail, sessions, files, notes, extras ->
                val (selected, types, sort) = extras.selection
                toUiState(
                    Bundle(
                        detail,
                        sessions.data,
                        files.data,
                        notes.data,
                        extras.pin,
                        extras.uploads,
                        extras.preparing,
                        extras.downloads,
                    ),
                    SessionKind.entries.firstOrNull { it.key == selected },
                    slug,
                    parseSelectedTypes(types),
                    FileSort.fromKey(sort),
                )
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIPTION_TIMEOUT_MS), CourseUiState.Loading)

        private val uploadMessages = Channel<UploadMessage>(Channel.UNLIMITED)

        init {
            // On a server that routes Notes-tab picks itself, "saved to Documents" is known only once it answers.
            viewModelScope.launch {
                uploads.observe(slug).routedToDocuments().collect {
                    uploadMessages.trySend(UploadMessage.SavedToDocuments(it))
                }
            }
        }

        /** One-shot notes about picked files (refusals, a PDF that went to Documents); shown as snackbars. */
        val messages: Flow<UploadMessage> = uploadMessages.receiveAsFlow()

        /** Files picked on [tab]: stage and queue them; refusals come back through [messages]. */
        fun onPicked(
            tab: UploadTab,
            uris: List<Uri>,
        ) {
            viewModelScope.launch {
                preparing.update { it + 1 }
                try {
                    uploads.enqueue(slug, tab, uris).messages().forEach { uploadMessages.trySend(it) }
                } finally {
                    preparing.update { it - 1 }
                }
            }
        }

        fun retryUpload(id: String) {
            viewModelScope.launch { uploads.retry(id) }
        }

        fun cancelUpload(id: String) {
            viewModelScope.launch { uploads.cancel(id) }
        }

        fun dismissUpload(id: String) {
            viewModelScope.launch { uploads.dismiss(id) }
        }

        fun selectSessionFilter(kind: SessionKind) {
            savedState[FILTER_KEY] = kind.key
        }

        /** Toggles [type] in the Files-tab multi-select filter. */
        fun toggleFileType(type: FileType) {
            val current = parseSelectedTypes(savedState.get<ArrayList<String>?>(FILE_TYPES_KEY))
            val next = if (type in current) current - type else current + type
            savedState[FILE_TYPES_KEY] = ArrayList(next.map { it.tag })
        }

        fun selectFileSort(sort: FileSort) {
            savedState[FILE_SORT_KEY] = sort.key
        }

        /**
         * Pins the course 'Available offline'. Waits for the course's first refresh to settle so the file list the
         * pin downloads from is the loaded one (a pin made mid-load would queue nothing).
         */
        fun pin() {
            viewModelScope.launch {
                source.observeFiles(slug).first { it.state is SyncState.Synced || it.state is SyncState.Failed }
                pins.pin(slug)
            }
        }

        /** Unpins; [removeFiles] also deletes the downloaded files. */
        fun unpin(removeFiles: Boolean) {
            viewModelScope.launch { pins.unpin(slug, removeFiles) }
        }

        /** Retry from the error state. */
        fun retry() {
            viewModelScope.launch { source.refresh(slug) }
        }
    }
