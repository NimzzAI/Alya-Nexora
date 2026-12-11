package com.alya.nexora.network.alya

import com.alya.nexora.core.common.Outcome
import com.alya.nexora.core.models.AuthState
import com.alya.nexora.core.models.MessageId
import com.alya.nexora.core.models.PeerId
import com.alya.nexora.network.bridge.DurableUpdateBatch
import com.alya.nexora.network.bridge.DurableUpdateSink
import com.alya.nexora.network.bridge.MtprotoUpdate
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlyaClientTest {
    private val session = StoredSession("acc", "ref", "1000009")

    private fun client(engine: MockEngine): AlyaClient =
        AlyaClient(AlyaApi("http://localhost:8080", MemoryTokenStore(session), engine), MemoryTokenStore(session))

    private val chatsJson = """
        {"chats":[
          {"id":"1000001","kind":"direct","title":"","unread":2,"created_at":"2026-12-09T04:00:00Z",
           "peer":{"id":"1000005","display_name":"Bob","username":"bob_dev"},
           "last_message":{"id":"m3","chat_id":"1000001","sender_id":"1000005","seq":3,"client_id":"x","text":"halo","created_at":"2026-12-09T04:40:00Z"}},
          {"id":"1000002","kind":"group","title":"Tim","unread":0,"created_at":"2026-12-09T03:00:00Z"}
        ]}
    """.trimIndent()

    @Test
    fun chatsMapDirectToPeerAndGroupToNegativeId() {
        runBlocking {
            val c = client(MockEngine { jsonOk(chatsJson) })
            val result = c.getChats()
            val chats = (result as Outcome.Ok).value
            assertEquals(2, chats.size)
            val dm = chats[0]
            assertEquals(PeerId(1000005L), dm.id)
            assertEquals("Bob", dm.title)
            assertFalse(dm.isGroup)
            assertEquals(2, dm.unreadCount)
            assertEquals(1796791200L, dm.lastMessageDate)
            assertEquals(3, dm.lastMessageId)
            assertEquals(1, dm.readInboxMaxId)
            assertFalse(dm.lastMessageOutgoing)
            val group = chats[1]
            assertEquals(PeerId(-1000002L), group.id)
            assertEquals("Tim", group.title)
            assertTrue(group.isGroup)
            assertNull(group.lastMessagePreview)
        }
    }

    @Test
    fun sendTextCreatesDirectChatForUnknownPeer() {
        runBlocking {
            val bodies = mutableListOf<String>()
            val c = client(
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/v1/chats/direct" -> jsonOk(
                            """{"id":"1000007","kind":"direct","peer":{"id":"1000005","display_name":"Bob"}}""",
                        )
                        "/v1/chats/1000007/messages" -> {
                            bodies.add(request.bodyText())
                            jsonOk(
                                """{"id":"m1","chat_id":"1000007","sender_id":"1000009","seq":1,"client_id":"c","text":"hi","created_at":"2026-12-09T04:40:00Z"}""",
                            )
                        }
                        else -> jsonOk("{}", io.ktor.http.HttpStatusCode.NotFound)
                    }
                },
            )
            val result = c.sendText(PeerId(1000005L), "hi", randomId = 42L)
            val message = (result as Outcome.Ok).value
            assertEquals(MessageId(PeerId(1000005L), 1), message.id)
            assertTrue(message.outgoing)
            assertEquals(42L, message.randomId)
            assertEquals(1, bodies.size)
            assertTrue(bodies[0].contains("\"client_id\":\"c000000000000002a\""))
        }
    }

    @Test
    fun historyIsNewestFirstAndPagesWithBeforeSeq() {
        runBlocking {
            val seen = mutableListOf<String?>()
            val c = client(
                MockEngine { request ->
                    seen.add(request.url.parameters["before_seq"])
                    jsonOk(
                        """{"messages":[
                          {"id":"a","chat_id":"1000002","sender_id":"1000005","seq":1,"text":"1","created_at":"2026-12-09T04:40:00Z"},
                          {"id":"b","chat_id":"1000002","sender_id":"1000009","seq":2,"text":"2","created_at":"2026-12-09T04:41:00Z"},
                          {"id":"c","chat_id":"1000002","sender_id":"1000005","seq":3,"text":"3","created_at":"2026-12-09T04:42:00Z"}
                        ],"has_more":false}""",
                    )
                },
            )
            val group = PeerId(-1000002L)
            val first = (c.getHistory(group, 50) as Outcome.Ok).value
            assertEquals(listOf(3, 2, 1), first.map { it.id.id })
            assertEquals(listOf(false, true, false), first.map { it.outgoing }.reversed())
            c.getHistoryPage(group, 40, 3, 0, 0)
            assertEquals(listOf<String?>(null, "3"), seen)
        }
    }

    @Test
    fun emailLoginFlowUsesAuthStateTypes() {
        runBlocking {
            val store = MemoryTokenStore()
            val engine = MockEngine { request ->
                when (request.url.encodedPath) {
                    "/v1/auth/email/request" -> jsonOk("""{"ok":true,"expires_in":600}""")
                    "/v1/auth/email/verify" -> jsonOk(SESSION_JSON)
                    else -> jsonOk("{}", io.ktor.http.HttpStatusCode.NotFound)
                }
            }
            val c = AlyaClient(AlyaApi("http://localhost:8080", store, engine), store)
            assertEquals(false, (c.isLocallyAuthorized() as Outcome.Ok).value)
            val awaiting = (c.sendAuthCode(" me@example.com ") as Outcome.Ok).value
            assertEquals("me@example.com", awaiting.phone)
            assertEquals(6, awaiting.codeLength)
            val state = (c.signIn(awaiting.phone, awaiting.phoneCodeHash, "123456") as Outcome.Ok).value
            assertTrue(state is AuthState.Authorized)
            assertEquals(PeerId(1000009L), (state as AuthState.Authorized).session.userId)
            assertEquals(true, (c.isLocallyAuthorized() as Outcome.Ok).value)
        }
    }

    @Test
    fun logoutClearsSession() {
        runBlocking {
            val store = MemoryTokenStore(session)
            val engine = MockEngine { jsonOk("{}", io.ktor.http.HttpStatusCode.NoContent) }
            val c = AlyaClient(AlyaApi("http://localhost:8080", store, engine), store)
            assertTrue(c.logout() is Outcome.Ok)
            assertNull(store.load())
        }
    }

    @Test
    fun googleSignInGoesThroughSessionOps() {
        runBlocking {
            val store = MemoryTokenStore()
            val engine = MockEngine { request ->
                assertEquals("/v1/auth/google", request.url.encodedPath)
                assertTrue(request.bodyText().contains("\"id_token\":\"tok\""))
                jsonOk(SESSION_JSON)
            }
            val c = AlyaClient(AlyaApi("http://localhost:8080", store, engine), store)
            val state = (c.signInWithIdToken("google", "tok") as Outcome.Ok).value
            assertEquals(PeerId(1000009L), state.session.userId)
            assertEquals(1, state.session.dcId)
            assertTrue(c.signInWithIdToken("other", "tok") is Outcome.Err)
        }
    }

    @Test
    fun liveEventsAreCommittedToTheDurableSinkThenEmitted() {
        runBlocking {
            val sse = "event: message.new\n" +
                "data: {\"id\":\"m9\",\"chat_id\":\"1000002\",\"sender_id\":\"1000005\",\"seq\":9,\"client_id\":\"z\"," +
                "\"text\":\"halo tim\",\"created_at\":\"2026-12-09T04:40:00Z\"}\n\n"
            val engine = MockEngine { request ->
                when (request.url.encodedPath) {
                    "/v1/chats" -> jsonOk(chatsJson)
                    "/v1/events" -> respond(
                        ByteReadChannel(sse),
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "text/event-stream"),
                    )
                    else -> jsonOk("{}", HttpStatusCode.NotFound)
                }
            }
            val c = client(engine)
            val batches = mutableListOf<DurableUpdateBatch>()
            c.installDurableUpdateSink(
                DurableUpdateSink { batch ->
                    batches.add(batch)
                    true
                },
            )
            val updates = c.updates().take(2).toList()
            assertTrue(updates[0] is MtprotoUpdate.ChatsChanged)
            val message = (updates[1] as MtprotoUpdate.NewMessage).message
            assertEquals(MessageId(PeerId(-1000002L), 9), message.id)
            assertEquals("halo tim", message.text)
            assertFalse(message.outgoing)
            assertEquals(2, batches.size)
            assertEquals(listOf(1L, 2L), batches.map { it.batchId })
            assertEquals(1, batches.map { it.accountGeneration }.toSet().size)
        }
    }
}
