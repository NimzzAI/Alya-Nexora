package com.alya.nexora.core.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.alya.nexora.core.database.entity.MessageEntity
import com.alya.nexora.core.models.Message
import com.alya.nexora.core.models.MessageId
import com.alya.nexora.core.models.PeerId
import com.alya.nexora.core.models.ReplyButton
import com.alya.nexora.core.models.ReplyButtonType
import com.alya.nexora.core.models.ReplyMarkup
import com.alya.nexora.core.models.ReplyMarkupKind
import com.alya.nexora.core.models.TextEntity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class MessageMediaFieldsTest {
    @Test
    fun schemaVersionIsCurrent() {
        assertEquals(12, DatabaseProvider.SCHEMA_VERSION)
    }

    @Test
    fun onlyCurrentSchemaIsCompatible() {
        assertTrue(DatabaseProvider.hasMigrationPath(1))
        assertTrue(DatabaseProvider.hasMigrationPath(0, 1))
        assertTrue(DatabaseProvider.hasMigrationPath(1, 2))
        assertTrue(DatabaseProvider.hasMigrationPath(2, 3))
        assertTrue(DatabaseProvider.hasMigrationPath(3, 4))
        assertTrue(DatabaseProvider.hasMigrationPath(8, 9))
        assertTrue(DatabaseProvider.hasMigrationPath(9, 10))
        assertTrue(DatabaseProvider.hasMigrationPath(10, 11))
        assertTrue(DatabaseProvider.hasMigrationPath(11, 12))
        assertTrue(DatabaseProvider.hasMigrationPath(13, 14))
        assertFalse(DatabaseProvider.hasMigrationPath(32))
        assertFalse(DatabaseProvider.hasMigrationPath(3, 2))
    }

    @Test
    fun roomExecutorIsDedicated() {
        val name = AtomicReference<String>()
        val done = CountDownLatch(1)
        DatabaseProvider.roomExecutor.execute {
            name.set(Thread.currentThread().name)
            done.countDown()
        }
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals("alyanexora-room", name.get())
    }

    @Test
    fun messageRoundtripsDurationAndSize() {
        val message =
            Message(
                id = MessageId(PeerId(42), 7),
                senderId = PeerId(1),
                text = null,
                date = 1L,
                editDate = 2L,
                outgoing = false,
                pending = true,
                randomId = 55L,
                mediaCacheKey = "doc:1",
                mediaKind = "video",
                thumbCacheKey = "doc:1:thumb",
                mediaDuration = 12,
                mediaWidth = 1280,
                mediaHeight = 720,
                fileSize = 8_000_000,
                supportsStreaming = true,
                replyQuote = "bold",
                replyQuoteEntities = listOf(TextEntity("bold", 0, 4)),
                replyToMsgId = 3,
                replyToTopId = 42,
                forumTopic = true,
                fwdFrom = "Alice",
                fwdFromId = 100L,
                fwdDate = 1_700_000_000L,
                viaBot = "gif",
                senderName = "Bob",
                summaryFromLanguage = "en",
                replyMarkup =
                    ReplyMarkup(
                        kind = ReplyMarkupKind.Inline,
                        rows =
                            listOf(
                                listOf(
                                    ReplyButton(
                                        ReplyButtonType.Url,
                                        "Open",
                                        url = "https://t.me",
                                    ),
                                ),
                            ),
                    ),
            )
        val entity = message.toEntity()
        assertEquals(12, entity.mediaDuration)
        assertEquals(1280, entity.mediaWidth)
        assertEquals(720, entity.mediaHeight)
        val back = entity.toModel()
        assertEquals(12, back.mediaDuration)
        assertEquals(1280, back.mediaWidth)
        assertEquals(720, back.mediaHeight)
        assertEquals("video", back.mediaKind)
        assertEquals("doc:1:thumb", back.thumbCacheKey)
        assertEquals("bold", back.replyQuote)
        assertEquals(listOf(TextEntity("bold", 0, 4)), back.replyQuoteEntities)
        assertEquals(3, back.replyToMsgId)
        assertEquals(42, back.replyToTopId)
        assertEquals(true, back.forumTopic)
        assertEquals("Alice", back.fwdFrom)
        assertEquals(100L, back.fwdFromId)
        assertEquals(1_700_000_000L, back.fwdDate)
        assertEquals("gif", back.viaBot)
        assertEquals("Bob", back.senderName)
        assertEquals(2L, back.editDate)
        assertEquals(ReplyMarkupKind.Inline, back.replyMarkup?.kind)
        assertEquals(
            "https://t.me",
            back.replyMarkup
                ?.rows
                ?.single()
                ?.single()
                ?.url,
        )
        assertEquals(true, back.pending)
        assertEquals(55L, back.randomId)
        assertEquals(true, back.supportsStreaming)
        assertEquals(8_000_000L, back.fileSize)
        val richChecklist =
            com.alya.nexora.core.models.Checklist(
                "😀 task",
                othersCanComplete = true,
                entities = listOf(TextEntity("bold", 3, 4)),
                items =
                    listOf(
                        com.alya.nexora.core.models.ChecklistItem(
                            -7,
                            "😀 task",
                            done = true,
                            completedBy = 42,
                            completedAt = 9,
                            entities = listOf(TextEntity("italic", 3, 4)),
                        ),
                    ),
            )
        val todo =
            Message(
                MessageId(PeerId(42), 8),
                null,
                null,
                2,
                outgoing = false,
                mediaKind = "todo",
                checklist = richChecklist,
            )
        assertEquals(richChecklist, todo.toEntity().toModel().checklist)
    }

    @Test
    fun chatRoundtripsUnreadMentionAndReactionCounts() {
        val chat =
            com.alya.nexora.core.models.Chat(
                id = PeerId(9),
                title = "Ada",
                unreadMentionsCount = 3,
                unreadReactionsCount = 2,
            )
        val back = chat.toEntity().toModel()
        assertEquals(3, back.unreadMentionsCount)
        assertEquals(2, back.unreadReactionsCount)
    }

    @Test
    fun entityDefaultsKeepNullMetrics() {
        val entity =
            MessageEntity(
                chatId = 1L,
                id = 2,
                senderId = null,
                text = "hi",
                date = 0L,
                outgoing = true,
                mediaCacheKey = null,
                mediaKind = null,
            )
        val model = entity.toModel()
        assertEquals(null, model.mediaDuration)
        assertEquals(null, model.mediaWidth)
        assertEquals(null, model.mediaHeight)
        assertEquals(false, model.supportsStreaming)
    }
}
