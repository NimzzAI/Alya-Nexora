package com.alya.nexora.feature.dialog.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import com.alya.nexora.core.database.toModel
import com.alya.nexora.core.ui.loading.AlyaNexoraBusyIconButton
import com.alya.nexora.core.ui.theme.AlyaNexoraTheme
import com.alya.nexora.feature.dialog.R
import com.alya.nexora.feature.dialog.store.validSendSchedule

class SendOptionsInteractionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun localFailureShowsNotSentAndAllowsExplicitRetry() {
        val context = compose.activity
        var retried: Long? = null
        val message = com.alya.nexora.core.database.entity.MessageEntity(
            chatId = 7, id = -37, senderId = 7, text = "Fixture", date = 100,
            outgoing = true, pending = true, randomId = 123, mediaCacheKey = null, mediaKind = null,
        )
        val row = com.alya.nexora.core.database.entity.OutgoingTextSendEntity(
            123, message, false, false, null, null,
            com.alya.nexora.core.database.entity.OutgoingSendPhase.FAILED,
        )
        compose.setContent {
            AlyaNexoraTheme(dynamicColor = false) {
                MessageBubble(
                    message.toModel().copy(pending = false, failed = true), null,
                    showSender = false, joinsMessageAbove = false, joinsMessageBelow = false,
                    mediaRepository = null, onRetrySend = { retried = row.randomId },
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.dialog_outbox_failed), substring = true)
            .assertIsDisplayed()
        compose.onNodeWithText(
            context.getString(R.string.dialog_outbox_uncertain),
            substring = true
        ).assertDoesNotExist()
        compose.onNodeWithText(context.getString(com.alya.nexora.core.ui.R.string.status_retry))
            .performClick()
        compose.runOnIdle { assertEquals(123L, retried) }
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Test
    fun editingAttachmentActionWorksWithBlankCaptionAndDisablesDuringUpload() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val label = context.getString(R.string.dialog_replace_attachment)
        var busy by mutableStateOf(false)
        var editing by mutableStateOf(true)
        var replacements = 0
        var sends = 0
        var pending by mutableStateOf(emptyList<com.alya.nexora.core.models.UploadItem>())
        compose.setContent {
            AlyaNexoraTheme(dynamicColor = false) {
                DialogWriteBar(
                    composer = androidx.compose.ui.text.input.TextFieldValue(""),
                    onComposerChange = {},
                    sending = busy,
                    canSendPlain = true,
                    canSendPhotos = true,
                    isChannel = false,
                    editing = editing,
                    editingBody = "synthetic attachment",
                    replyBody = null,
                    pendingAttach = pending,
                    hasFailed = false,
                    onSend = { sends++ },
                    onRetryFailed = {},
                    onCancelEdit = { editing = false },
                    onClearReply = {},
                    onClearAttach = {},
                    onReplaceAttachment = {
                        replacements++
                        pending = listOf(
                            com.alya.nexora.core.models.UploadItem(
                                "synthetic-replacement",
                                "photo"
                            )
                        )
                    })
            }
        }
        compose.onNodeWithContentDescription(label).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, replacements); assertEquals(0, sends) }
        compose.onNodeWithContentDescription(context.getString(R.string.dialog_editing))
            .assertIsEnabled()
        compose.waitForIdle()
        composerUiProof("replace-attachment.png")
        compose.onNodeWithContentDescription(context.getString(R.string.dialog_editing))
            .performClick()
        compose.runOnIdle { assertEquals(1, sends); busy = true }
        compose.onNodeWithContentDescription(label).assertIsNotEnabled()
        compose.runOnIdle { busy = false; editing = false }
        compose.onNodeWithContentDescription(label).assertDoesNotExist()
    }

    @Test
    fun longPressOpensOptionsWithoutSendingAndSilentChoiceRunsOnlyOnce() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val silentLabel = context.getString(R.string.dialog_send_silent)
        var plain = 0
        var silent = 0
        compose.setContent {
            var menu by remember { mutableStateOf(false) }
            AlyaNexoraTheme(dynamicColor = false) {
                androidx.compose.foundation.layout.Column(
                    androidx.compose.ui.Modifier.fillMaxSize(),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.Bottom
                ) {
                    Text("synthetic photo attachment")
                    com.alya.nexora.core.ui.components.ChatComposerLayout(
                        style = com.alya.nexora.core.ui.ComposerStyle.Material,
                        leftAction = com.alya.nexora.core.ui.ComposerSlotAction.None,
                        rightAction = com.alya.nexora.core.ui.ComposerSlotAction.None,
                        leftEnabled = false,
                        rightEnabled = false,
                        sendEnabled = true,
                        sending = false,
                        editing = false,
                        leftDescription = "",
                        rightDescription = "",
                        sendDescription = "synthetic send",
                        onLeft = {},
                        onRight = {},
                        onSend = { plain++ },
                        onSendLongClick = { menu = true },
                        sendMenu = {
                            SendOptionsMenu(menu,
                                { menu = false },
                                { silent++; menu = false },
                                { menu = false })
                        }) { Text("synthetic caption") }
                }
            }
        }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("synthetic send").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_100)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("synthetic send").performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText(silentLabel).assertIsDisplayed()
        composerUiProof("send-menu.png")
        compose.onNodeWithText(silentLabel).performClick()
        compose.runOnIdle { assertEquals(0, plain); assertEquals(1, silent) }
        compose.onNodeWithContentDescription("synthetic send").performClick()
        compose.runOnIdle { assertEquals(1, plain); assertEquals(1, silent) }
    }

    @Test
    fun uncertainSendOffersAnExplicitRetryAndReadySendDoesNot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var phase by mutableStateOf(com.alya.nexora.core.database.entity.OutgoingSendPhase.READY)
        var retried: Long? = null
        val row = com.alya.nexora.core.database.entity.OutgoingTextSendEntity(
            randomId = 321,
            message = com.alya.nexora.core.database.entity.MessageEntity(
                chatId = 7,
                id = -1,
                senderId = null,
                text = "synthetic retry",
                date = 100,
                outgoing = true,
                pending = true,
                randomId = 321,
                mediaCacheKey = null,
                mediaKind = null
            ),
            silent = true, noWebpage = false, scheduleDate = null, webpageUrl = null,
        )
        compose.setContent {
            AlyaNexoraTheme(dynamicColor = false) {
                val failed = phase == com.alya.nexora.core.database.entity.OutgoingSendPhase.UNCERTAIN
                MessageBubble(
                    row.message.toModel().copy(pending = !failed, failed = failed), null,
                    showSender = false, joinsMessageAbove = false, joinsMessageBelow = false,
                    mediaRepository = null, sendUncertain = failed,
                    onRetrySend = if (failed) ({
                        retried = row.randomId
                        phase = com.alya.nexora.core.database.entity.OutgoingSendPhase.READY
                    }) else null,
                )
            }
        }
        val retry = context.getString(com.alya.nexora.core.ui.R.string.status_retry)
        compose.onNodeWithText(retry).assertDoesNotExist()
        compose.runOnIdle { phase = com.alya.nexora.core.database.entity.OutgoingSendPhase.UNCERTAIN }
        compose.onNodeWithText(
            context.getString(R.string.dialog_outbox_uncertain),
            substring = true
        ).assertIsDisplayed()
        compose.onNodeWithText(retry).performClick()
        compose.runOnIdle { assertEquals(321L, retried) }
        compose.onNodeWithText(retry).assertDoesNotExist()
    }

    @Test
    fun mediaNoticeKeepsCaptionAndExplicitRetryAtLargeFontInDarkTheme() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var phase by mutableStateOf(com.alya.nexora.core.database.entity.OutgoingSendPhase.UNCERTAIN)
        var retried: Long? = null
        val message = com.alya.nexora.core.database.entity.MessageEntity(
            chatId = 7,
            id = -1,
            senderId = null,
            text = "synthetic media caption with longer text",
            date = 100,
            outgoing = true,
            pending = true,
            randomId = 123,
            mediaCacheKey = "local:fixture",
            mediaKind = "photo"
        )
        val item = com.alya.nexora.core.database.entity.OutgoingMediaItemEntity(
            123, 123, 0, "image/png",
            com.alya.nexora.core.database.RetainedMediaSource(
                "00000000-0000-0000-0000-000000000001.bin",
                3,
                "0".repeat(64)
            ), message
        )
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(
                    density.density,
                    1.5f
                )
            ) {
                AlyaNexoraTheme(darkTheme = true, dynamicColor = false) {
                    val send = outgoingBubbleSend(
                        message.toModel(), emptyList(), listOf(
                            com.alya.nexora.core.database.entity.OutgoingMediaSend(
                                com.alya.nexora.core.database.entity.OutgoingMediaBatchEntity(
                                    123,
                                    7,
                                    100,
                                    true,
                                    null,
                                    false,
                                    phase
                                ), listOf(item)
                            )
                        )
                    )!!
                    val failed =
                        send.phase == com.alya.nexora.core.database.entity.OutgoingSendPhase.UNCERTAIN
                    MessageBubble(
                        message.toModel().copy(pending = !failed, failed = failed), null,
                        showSender = false, joinsMessageAbove = false, joinsMessageBelow = false,
                        mediaRepository = null, sendUncertain = failed,
                        onRetrySend = if (failed) ({
                            retried = send.id
                            phase = com.alya.nexora.core.database.entity.OutgoingSendPhase.READY
                        }) else null,
                    )
                }
            }
        }
        compose.onNodeWithText("synthetic media caption", substring = true).assertIsDisplayed()
        compose.onNodeWithText(context.getString(com.alya.nexora.core.ui.R.string.status_retry))
            .performClick()
        compose.runOnIdle { assertEquals(123L, retried) }
        compose.onNodeWithText(context.getString(com.alya.nexora.core.ui.R.string.status_retry))
            .assertDoesNotExist()
    }

    @Test
    fun scheduleCloseAndActionStayVisibleWhenSwitchingTimeFields() {
        var visible by mutableStateOf(true)
        var dismissed = 0
        compose.setContent {
            AlyaNexoraTheme(darkTheme = false, dynamicColor = false) {
                if (visible) ScheduleMessageSheet(
                    onDismiss = { visible = false; dismissed++ },
                    onSchedule = { error("unexpected schedule") })
            }
        }
        val close =
            compose.onNodeWithContentDescription(compose.activity.getString(R.string.dialog_cancel))
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performClick()
        compose.waitForIdle()
        close.assertIsDisplayed()
        val top = close.fetchSemanticsNode().boundsInWindow.top
        fields[1].performClick()
        close.assertIsDisplayed()
        assertEquals(top, close.fetchSemanticsNode().boundsInWindow.top, 2f)
        val button = SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.Role,
            androidx.compose.ui.semantics.Role.Button
        )
        compose.onNode(hasText(compose.activity.getString(R.string.dialog_send_schedule)) and button)
            .assertIsDisplayed()
        composerUiProof("schedule-keyboard.png")
        close.performClick()
        compose.runOnIdle { assertEquals(1, dismissed) }
    }

    @Test
    fun scheduleSheetCancelDoesNotSendAndConfirmEmitsAValidatedTime() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var scheduled: Int? = null
        var dismissed = 0
        compose.setContent {
            var visible by remember { mutableStateOf(true) }
            AlyaNexoraTheme(dynamicColor = false) {
                Button(onClick = { visible = true }) { Text("reopen synthetic sheet") }
                if (visible) ScheduleMessageSheet(
                    onDismiss = { dismissed++; visible = false },
                    onSchedule = { scheduled = it; visible = false },
                )
            }
        }
        composerUiProof("schedule-sheet.png")
        val button = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
        compose.onNodeWithContentDescription(context.getString(R.string.dialog_cancel))
            .assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, dismissed); assertNull(scheduled) }
        compose.onNodeWithText("reopen synthetic sheet").performClick()
        val schedule = context.getString(R.string.dialog_send_schedule)
        compose.onNode(hasText(schedule) and button).performScrollTo().performClick()
        compose.runOnIdle {
            assertNotNull(scheduled); assertTrue(
            validSendSchedule(
                scheduled,
                System.currentTimeMillis() / 1000
            )
        )
        }
    }
}

internal fun composerUiProof(name: String) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val bitmap = instrumentation.uiAutomation.takeScreenshot()
    java.io.File(instrumentation.targetContext.cacheDir, name).outputStream().use {
        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
    }
    bitmap.recycle()
}
