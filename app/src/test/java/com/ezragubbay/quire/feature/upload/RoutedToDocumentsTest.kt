package com.ezragubbay.quire.feature.upload

import com.ezragubbay.quire.core.upload.UploadItem
import com.ezragubbay.quire.core.upload.UploadTarget
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class RoutedToDocumentsTest {
    private fun item(
        id: String,
        target: UploadTarget,
    ) = UploadItem(id, "$id.pdf", target, UploadItem.State.PROCESSING, 0, 10, null)

    private suspend fun routed(vararg emissions: List<UploadItem>) = flowOf(*emissions).routedToDocuments().toList()

    @Test
    fun autoThenDocument_emitsTheNameOnce() =
        runTest {
            val result =
                routed(
                    listOf(item("a", UploadTarget.AUTO)),
                    listOf(item("a", UploadTarget.DOCUMENT)),
                    listOf(item("a", UploadTarget.DOCUMENT)),
                )

            assertEquals(listOf("a.pdf"), result)
        }

    @Test
    fun autoThenNote_emitsNothing() =
        runTest {
            val result = routed(listOf(item("a", UploadTarget.AUTO)), listOf(item("a", UploadTarget.NOTE)))

            assertEquals(emptyList<String>(), result)
        }

    @Test
    fun documentFromTheStart_emitsNothing() =
        runTest {
            assertEquals(emptyList<String>(), routed(listOf(item("a", UploadTarget.DOCUMENT))))
        }

    @Test
    fun anAutoRowThatDisappears_isForgotten() =
        runTest {
            val result =
                routed(
                    listOf(item("a", UploadTarget.AUTO)),
                    emptyList(),
                    listOf(item("a", UploadTarget.DOCUMENT)),
                )

            assertEquals(emptyList<String>(), result)
        }
}
