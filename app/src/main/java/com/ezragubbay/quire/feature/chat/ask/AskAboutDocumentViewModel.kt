package com.ezragubbay.quire.feature.chat.ask

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.ezragubbay.quire.core.network.ApiResult
import com.ezragubbay.quire.navigation.ViewerRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A one-shot request for the viewer to open the document-scoped chat [threadId] of [courseSlug]. */
data class AskRequest(
    val courseSlug: String,
    val threadId: String,
    val documentTitle: String,
)

/** Why 'Ask about this document' could not open a chat. */
enum class AskFailure { Offline, Other }

/** Drives the viewer's 'Ask about this document' action, scoped to the viewed file (the [ViewerRoute]). */
@HiltViewModel
class AskAboutDocumentViewModel
    @Inject
    constructor(
        savedState: SavedStateHandle,
        private val source: DocumentThreadSource,
    ) : ViewModel() {
        private val route = savedState.toRoute<ViewerRoute>()
        private val channel = Channel<AskRequest>(Channel.BUFFERED)
        val requests = channel.receiveAsFlow()
        private val failureChannel = Channel<AskFailure>(Channel.BUFFERED)
        val failures = failureChannel.receiveAsFlow()
        private var asking = false

        fun ask() {
            if (asking) return
            asking = true
            viewModelScope.launch {
                try {
                    val result = source.fileThread(route.courseSlug, route.fileId)
                    when (result) {
                        is ApiResult.Success -> {
                            val title = source.cachedTitle(route.courseSlug, route.fileId)
                            channel.send(AskRequest(route.courseSlug, result.value.id, title ?: result.value.title))
                        }
                        is ApiResult.Failure ->
                            failureChannel.send(
                                if (result is ApiResult.Failure.Network) AskFailure.Offline else AskFailure.Other,
                            )
                    }
                } finally {
                    asking = false
                }
            }
        }
    }
