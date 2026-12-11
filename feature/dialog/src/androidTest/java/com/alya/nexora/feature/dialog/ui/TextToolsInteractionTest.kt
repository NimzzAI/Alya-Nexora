package com.alya.nexora.feature.dialog.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import com.alya.nexora.core.models.Message
import com.alya.nexora.core.models.MessageId
import com.alya.nexora.core.models.PeerId
import com.alya.nexora.core.models.TextEntity
import com.alya.nexora.core.models.TextToolText
import com.alya.nexora.core.models.TextToolsAvailability
import com.alya.nexora.core.ui.components.languageDisplayName
import com.alya.nexora.core.ui.theme.AlyaNexoraTheme
import com.alya.nexora.feature.dialog.DialogTextToolsState
import com.alya.nexora.feature.dialog.InlineTranslation
import com.alya.nexora.feature.dialog.R
import com.alya.nexora.feature.dialog.TextToolsAction

class TextToolsInteractionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun summaryReplacesBodyAndOriginalRestoresRichCodeBlock() {
        val original = "val answer = 42"
        val message =
            Message(
                MessageId(PeerId(5), 11),
                null,
                original,
                10,
                outgoing = false,
                entities = listOf(TextEntity("pre", 0, original.length, "kotlin")),
            )
        val summary = "Defines the answer."
        compose.setContent {
            AlyaNexoraTheme(dynamicColor = false) {
                MessageBubble(
                    message,
                    null,
                    showSender = false,
                    joinsMessageAbove = false,
                    joinsMessageBelow = false,
                    mediaRepository = null,
                    inlineTranslation =
                        InlineTranslation(
                            message,
                            TextToolText(summary),
                            summary = true,
                        ),
                )
            }
        }
        val summaryLabel = compose.activity.getString(R.string.dialog_tools_summary_result)
        val showOriginal = compose.activity.getString(R.string.dialog_tools_show_original)
        compose.onNodeWithText(summaryLabel).assertIsDisplayed()
        compose.onNodeWithText(summary).assertIsDisplayed()
        compose.onNodeWithText(original).assertDoesNotExist()

        compose.onNodeWithText(showOriginal).performClick()
        compose.onNodeWithText(original).assertIsDisplayed()
        compose.onNodeWithText("KOTLIN").assertIsDisplayed()
        compose.onNodeWithText(summary).assertDoesNotExist()

        compose.onNodeWithText(summaryLabel).performClick()
        compose.onNodeWithText(summary).assertIsDisplayed()
        compose.onNodeWithText("KOTLIN").assertDoesNotExist()
    }

    @Test
    fun translationBarTogglesChatInOneTap() {
        var state by mutableStateOf(
            DialogTextToolsState(
                availability = TextToolsAvailability(),
                chatAllowed = true,
            ),
        )
        var lastAction: TextToolsAction? = null
        compose.setContent {
            AlyaNexoraTheme(dynamicColor = false) {
                DialogTranslationMenu(state) { action ->
                    lastAction = action
                    if (action is TextToolsAction.ChatEnabled) {
                        state =
                            state.copy(chatEnabled = action.enabled)
                    }
                }
            }
        }
        val translate = compose.activity.getString(
            R.string.dialog_tools_target_language,
            languageDisplayName(state.targetLanguage)
        )
        val original = compose.activity.getString(R.string.dialog_tools_show_original)
        compose.onNodeWithText(translate).assertDoesNotExist()
        compose.runOnIdle { state = state.copy(hasChatTranslationContent = true) }
        compose.onNodeWithText(translate).performClick()
        val flood =
            com.alya.nexora.core.common.telegram.TelegramError
                .parse("FLOOD_WAIT_17")
        compose.runOnIdle {
            assertEquals(TextToolsAction.ChatEnabled(true), lastAction)
            state = state.copy(chatError = flood, hasChatTranslationContent = false)
        }
        compose.onNodeWithText(compose.activity.getString(R.string.dialog_tools_retry_after, 17))
            .assertIsDisplayed()
        compose.onNodeWithText(original).performClick()
        compose.runOnIdle {
            assertEquals(TextToolsAction.ChatEnabled(false), lastAction)
            state =
                state.copy(
                    availability = TextToolsAvailability(peerTranslationsDisabled = true),
                    chatError = null,
                    peerError = flood,
                )
        }
        compose.onNodeWithText(compose.activity.getString(R.string.dialog_retry_load))
            .performClick()
        compose.runOnIdle { assertEquals(TextToolsAction.PeerDisabled(false), lastAction) }
    }
}
