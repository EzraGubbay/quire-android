package com.ezragubbay.quire.feature.chat.conversation

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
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

    private fun history(vararg bubbles: Bubble) = ConversationUiState(history = bubbles.toList(), historyLoaded = true)

    private val question = Bubble(Role.User, "Q")

    private fun failed(
        failure: ChatFailure,
        retryable: Boolean,
        text: String = "",
    ) = Bubble(Role.Assistant, text, failure = failure, retryable = retryable)

    @Test
    fun historyFailedLast_showsErrorNotBlank_andRetry() {
        show(history(question, failed(ChatFailure.Provider, true)))
        rule.onNodeWithTag("message-error-1").assertIsDisplayed()
        rule.onNodeWithTag(ACTION_RETRY_TAG).assertIsDisplayed()
        rule.onAllNodesWithTag(ANSWER_MARKDOWN_TAG).assertCountEquals(0)
        rule.onNodeWithText(rule.activity.getString(R.string.conversation_copy)).assertDoesNotExist()
        rule.onNodeWithTag(ACTION_RETRY_TAG).performClick()
        assertEquals(1, retried)
    }

    @Test
    fun historyBudget_noRetry() {
        show(history(question, failed(ChatFailure.Budget, false)))
        rule.onNodeWithTag("message-error-1").assertIsDisplayed()
        rule.onNodeWithTag(ACTION_RETRY_TAG).assertDoesNotExist()
    }

    @Test
    fun historyRetryableNotLast_noRetry() {
        show(history(question, failed(ChatFailure.Provider, true), question, Bubble(Role.Assistant, "ok")))
        rule.onNodeWithTag("message-error-1").assertIsDisplayed()
        rule.onNodeWithTag(ACTION_RETRY_TAG).assertDoesNotExist()
    }

    @Test
    fun historyPartialFailed_keepsTextAndError() {
        show(history(question, failed(ChatFailure.Provider, true, text = "par")))
        rule.onAllNodesWithTag(ANSWER_MARKDOWN_TAG).assertCountEquals(1)
        rule.onNodeWithTag("message-error-1").assertIsDisplayed()
    }

    @Test
    fun liveErrorWithHistoryFailure_singleRetry() {
        show(
            ConversationUiState(
                history = listOf(question, failed(ChatFailure.Provider, true)),
                live = listOf(Bubble(Role.User, "Again")),
                historyLoaded = true,
                error = ChatFailure.Provider,
                errorRetryable = true,
            ),
        )
        rule.onAllNodesWithTag(ACTION_RETRY_TAG).assertCountEquals(1)
    }

    @Test
    fun liveBudget_noRetry() {
        show(live(ChatFailure.Budget, false))
        rule.onNodeWithTag(CHAT_ERROR_TAG).assertIsDisplayed()
        rule.onNodeWithTag(ACTION_RETRY_TAG).assertDoesNotExist()
    }
}
