package com.ezragubbay.quire.feature.notes

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.ezragubbay.quire.core.data.note.CachedNote
import com.ezragubbay.quire.core.data.note.NoteLink
import com.ezragubbay.quire.core.data.note.NoteRepository
import com.ezragubbay.quire.core.markdown.NoteBlock
import com.ezragubbay.quire.core.markdown.mathMarkdownBlocks
import com.ezragubbay.quire.core.markdown.noteMarkdownBlocks
import com.ezragubbay.quire.core.network.ApiResult
import com.ezragubbay.quire.navigation.NoteReaderRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface NoteReaderUiState {
    data object Loading : NoteReaderUiState

    data object Error : NoteReaderUiState

    /**
     * [refreshing] is a network revalidation in flight; [stale] means the last revalidation failed (not a 404), so
     * the cached copy on screen may be out of date.
     */
    data class Ready(
        val title: String,
        val blocks: List<NoteBlock>,
        val links: List<NoteLink> = emptyList(),
        val refreshing: Boolean = false,
        val stale: Boolean = false,
    ) : NoteReaderUiState
}

/** Cache-first note reader: shows the cached body at once, revalidates in the background. */
@HiltViewModel
class NoteReaderViewModel
    @Inject
    constructor(
        savedState: SavedStateHandle,
        private val repository: NoteRepository,
    ) : ViewModel() {
        private val route = savedState.toRoute<NoteReaderRoute>()

        /** Null failure = the last revalidation succeeded. */
        private sealed interface Refresh {
            data object Running : Refresh

            data class Done(
                val failure: ApiResult.Failure?,
            ) : Refresh
        }

        private val refresh = MutableStateFlow<Refresh>(Refresh.Running)

        val state: StateFlow<NoteReaderUiState> =
            combine(repository.observe(route.noteId), refresh) { cached, refresh ->
                val failure = (refresh as? Refresh.Done)?.failure
                when {
                    cached != null ->
                        NoteReaderUiState.Ready(
                            title = cached.title,
                            blocks = noteBlocks(cached),
                            links = cached.links,
                            refreshing = refresh is Refresh.Running,
                            stale = failure != null && failure !is ApiResult.Failure.NotFound,
                        )
                    failure != null -> NoteReaderUiState.Error
                    else -> NoteReaderUiState.Loading
                }
            }.flowOn(Dispatchers.Default)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), NoteReaderUiState.Loading)

        private var refreshJob: Job? = null

        /**
         * Renders the server's `bodyNormalized`; falls back to the raw body through the app's own pipeline for a server
         * older than contract 1.9.0 (remove the fallback once that is the minimum server).
         */
        private fun noteBlocks(cached: CachedNote): List<NoteBlock> =
            cached.bodyNormalized?.let { noteMarkdownBlocks(linkWikiTargets(it, cached.links)) }
                ?: mathMarkdownBlocks(linkWikiTargets(cached.markdown, cached.links))

        init {
            refresh()
        }

        /** Revalidates the note (pull-to-refresh, retry). Ignored while a revalidation is already running. */
        fun refresh() {
            if (refreshJob?.isActive == true) return
            refresh.value = Refresh.Running
            refreshJob =
                viewModelScope.launch {
                    refresh.value = Refresh.Done(repository.refresh(route.courseSlug, route.noteId))
                }
        }

        fun retry() = refresh()

        private companion object {
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }
