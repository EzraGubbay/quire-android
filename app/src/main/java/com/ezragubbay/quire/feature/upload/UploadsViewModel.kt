package com.ezragubbay.quire.feature.upload

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ezragubbay.quire.core.upload.UploadItem
import com.ezragubbay.quire.core.upload.UploadQueue
import com.ezragubbay.quire.feature.courses.list.CoursesSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val SUBSCRIPTION_TIMEOUT_MS = 5_000L

/** The uploads of one course, for the cross-course queue screen. */
data class UploadGroup(
    val courseSlug: String,
    val courseName: String,
    val items: List<UploadItem>,
)

@HiltViewModel
class UploadsViewModel
    @Inject
    constructor(
        private val uploads: UploadQueue,
        courses: CoursesSource,
    ) : ViewModel() {
        /** Pending and failed uploads grouped by course, in the order each course's first upload was queued. */
        val state: StateFlow<List<UploadGroup>> =
            combine(uploads.observeAll(), courses.observeCourses()) { items, loaded ->
                val names = loaded.data.associate { it.slug to it.name }
                items
                    .groupBy { it.courseSlug }
                    .map { (slug, rows) -> UploadGroup(slug, names[slug] ?: slug, rows) }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIPTION_TIMEOUT_MS), emptyList())

        fun retry(id: String) {
            viewModelScope.launch { uploads.retry(id) }
        }

        fun cancel(id: String) {
            viewModelScope.launch { uploads.cancel(id) }
        }

        fun dismiss(id: String) {
            viewModelScope.launch { uploads.dismiss(id) }
        }
    }
