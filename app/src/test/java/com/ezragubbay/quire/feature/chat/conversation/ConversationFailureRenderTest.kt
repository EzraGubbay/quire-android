package com.ezragubbay.quire.feature.chat.conversation

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.ezragubbay.quire.R
import com.ezragubbay.quire.core.designsystem.theme.QuireTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ConversationFailureRenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var retried = 0

    private fun show(state: ConversationUiState) {
        rule.setContent {
            QuireTheme {
                ConversationContent(state, {}, {}, {}, {}, onRetry = { retried++ })
            }
        }
        rule.waitForIdle()
    }

    private fun live(
        failure: ChatFailure,
        retryable: Boolean,
    ) = ConversationUiState(
        live = listOf(Bubble(Role.User, "Q")),
        historyLoaded = true,
        error = failure,
        errorRetryable = retryable,
    )

    @Test
    fun liveRetryableFailure_showsRetry() {
        show(live(ChatFailure.Provider, true))
        rule.onNodeWithTag(CHAT_ERROR_TAG).assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(R.string.conversation_error_provider)).assertIsDisplayed()
        rule.onNodeWithTag(ACTION_RETRY_TAG).assertIsDisplayed().performClick()
        assertEquals(1, retried)
    }

    @Test
    fun liveNonRetryableProviderFailure_finalWording_noRetry() {
        show(live(ChatFailure.Provider, false))
        rule.onNodeWithText(rule.activity.getString(R.string.conversation_error_provider_final)).assertIsDisplayed()
        rule.onNodeWithTag(ACTION_RETRY_TAG).assertDoesNotExist()
    }

    @Test
    fun liveBudget_noRetry() {
        show(live(ChatFailure.Budget, false))
        rule.onNodeWithTag(CHAT_ERROR_TAG).assertIsDisplayed()
        rule.onNodeWithTag(ACTION_RETRY_TAG).assertDoesNotExist()
    }
}
