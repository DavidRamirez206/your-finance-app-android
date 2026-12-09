package com.yourfinanceapp.app.chat

import com.yourfinanceapp.app.chat.data.ChatApi
import com.yourfinanceapp.app.chat.data.SendAnswer
import com.yourfinanceapp.app.chat.domain.ChatLine
import com.yourfinanceapp.app.chat.domain.ChatUseCases
import com.yourfinanceapp.app.core.db.ChatMessageEntity
import com.yourfinanceapp.app.core.db.ConversationEntity
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.rules.RuleResult
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The chat on the device (FR-CHT-001 to FR-CHT-007, DEC-155, DEC-156). */
class ChatTest : SharedThingsTest() {
    /** The server as the app sees it: answers in order, or by message. */
    private class FakeChatApi : ChatApi {
        val sent = mutableListOf<Triple<String, String, String>>()
        val answers = ArrayDeque<SendAnswer>()
        var position = 0L
        var social: SocialAnswer<Unit> = SocialAnswer.Done(Unit)
        val calls = mutableListOf<String>()
        var failure: RuntimeException? = null
        var onSend: () -> Unit = {}

        override suspend fun openDirect(userId: String): SocialAnswer<String> {
            failure?.let { throw it }
            return SocialAnswer.Done("c-$userId").also { calls += "direct $userId" }
        }
        override suspend fun createGroup(id: String, name: String, people: List<String>): SocialAnswer<String> = SocialAnswer.Done(id).also { calls += "group $name ${people.joinToString()}" }
        override suspend fun rename(id: String, name: String) = social.also { calls += "rename $name" }
        override suspend fun add(id: String, people: List<String>) = social.also { calls += "add ${people.joinToString()}" }
        override suspend fun remove(id: String, userId: String) = social.also { calls += "remove $userId" }
        override suspend fun send(id: String, conversationId: String, text: String): SendAnswer {
            failure?.let { throw it }
            sent += Triple(id, conversationId, text)
            onSend()
            return answers.removeFirstOrNull() ?: SendAnswer.Stored(++position, "2026-03-10T15:00:0${position % 10}Z")
        }
        override suspend fun edit(id: String, text: String) = social.also { calls += "edit $text" }
        override suspend fun delete(id: String) = social.also { calls += "delete" }
        override suspend fun reportMessage(id: String, reason: String, text: String?) = social.also { calls += "report $reason" }
    }

    private val server = FakeChatApi()
    private var now = Instant.parse("2026-03-10T15:00:00Z")
    private val chat by lazy { ChatUseCases(db, server, { isOnline }, { now }, { refreshes++ }) }

    private fun tick(seconds: Long = 1) { now = now.plusSeconds(seconds) }

    private fun lines(conversation: String) = runBlocking { chat.lines(conversation).first() }

    private fun pendingTexts(conversation: String) = lines(conversation).filterIsInstance<ChatLine.Pending>().map { it.message.text to it.message.state }

    private fun storedTexts(conversation: String) = lines(conversation).filterIsInstance<ChatLine.Stored>().map { it.message.body }

    private fun ok(result: RuleResult<String>): String = assertIs<RuleResult.Ok<String>>(result).value

    @Test
    fun `AC-CHT-006-04 offline the chat reads, and hola waits as pending until the connection returns`() = runBlocking {
        me()
        db.chat().upsertConversation(ConversationEntity("c-luis", "direct", null, null))
        db.chatQueue().upsertMessage(ChatMessageEntity("m-1", "c-luis", "u-luis", "Luis", "text", "Hi", null, null, null, 0, position = 1))
        isOnline = false
        ok(chat.send("c-luis", " hola "))
        assertEquals(listOf<String?>("Hi"), storedTexts("c-luis"))
        assertEquals(listOf("hola" to "pending"), pendingTexts("c-luis"))
        assertEquals(emptyList(), server.sent)
        // AC-CHT-007-01: when the connection returns it is sent once, even if it is tried again.
        isOnline = true
        chat.flush()
        chat.flush()
        assertEquals(1, server.sent.size)
        assertEquals(listOf<String?>("Hi", "hola"), storedTexts("c-luis"))
        assertEquals(emptyList(), pendingTexts("c-luis"))
        assertEquals("me", db.chatQueue().messages("c-luis").last().authorId)
    }

    @Test
    fun `AC-CHT-007-01 a lost answer sends the same id again, in the order written`() = runBlocking {
        me()
        isOnline = false
        val a = ok(chat.send("c-1", "a"))
        tick()
        ok(chat.send("c-1", "b"))
        isOnline = true
        server.answers += SendAnswer.NoConnection
        chat.flush()
        assertEquals(listOf("a" to "pending", "b" to "pending"), pendingTexts("c-1"))
        chat.flush()
        assertEquals(listOf(a, a), server.sent.take(2).map { it.first })
        assertEquals(listOf("a", "a", "b"), server.sent.map { it.third })
        assertEquals(listOf<String?>("a", "b"), storedTexts("c-1"))
    }

    @Test
    fun `AC-CHT-007-02 a refused message is not sent and the others go`() = runBlocking {
        me()
        isOnline = false
        ok(chat.send("c-luis", "to Luis"))
        tick()
        ok(chat.send("c-trip", "to Trip"))
        isOnline = true
        server.answers += SendAnswer.Refused("BR-CHT-004", "not_friends")
        chat.flush()
        val notSent = lines("c-luis").filterIsInstance<ChatLine.Pending>().single().message
        assertEquals("not_sent", notSent.state)
        assertEquals("BR-CHT-004" to "not_friends", notSent.reasonRule to notSent.reason)
        assertEquals(listOf<String?>("to Trip"), storedTexts("c-trip"))
        // It is not tried again, cannot change, and can be discarded.
        chat.flush()
        assertEquals(2, server.sent.size)
        assertEquals("BR-CHT-008", (chat.changePending(notSent.id, "again") as RuleResult.Rejected).violation.ruleId)
        chat.removePending(notSent.id)
        assertEquals(emptyList(), lines("c-luis"))
    }

    @Test
    fun `AC-CHT-007-03 a pending message changes or leaves before it is sent`() = runBlocking {
        me()
        isOnline = false
        val helo = ok(chat.send("c-1", "helo"))
        tick()
        val other = ok(chat.send("c-1", "oops"))
        assertIs<RuleResult.Ok<Unit>>(chat.changePending(helo, "hello"))
        chat.removePending(other)
        assertEquals("BR-CHT-001", (chat.changePending(helo, " ") as RuleResult.Rejected).violation.ruleId)
        isOnline = true
        chat.flush()
        assertEquals(listOf("hello"), server.sent.map { it.third })
        // Once sent it is no longer pending.
        assertEquals("BR-CHT-008", (chat.changePending(helo, "x") as RuleResult.Rejected).violation.ruleId)
        assertEquals("BR-CHT-001", (chat.send("c-1", "a".repeat(1001)) as RuleResult.Rejected).violation.ruleId)
    }

    @Test
    fun `AC-CHT-001-04 over the limit the message waits and goes by itself, keeping the order`() = runBlocking {
        me()
        isOnline = false
        ok(chat.send("c-1", "31st"))
        tick()
        ok(chat.send("c-1", "32nd"))
        isOnline = true
        server.answers += SendAnswer.Wait(20)
        chat.flush()
        assertEquals(listOf("31st" to "waiting", "32nd" to "pending"), pendingTexts("c-1"))
        assertEquals(1, server.sent.size)
        tick(10)
        chat.flush()
        assertEquals(1, server.sent.size)
        tick(10)
        chat.flush()
        assertEquals(listOf("31st", "31st", "32nd"), server.sent.map { it.third })
        assertEquals(emptyList(), pendingTexts("c-1"))
    }

    @Test
    fun `AC-CHT-007-04 editing and deleting need a connection`() = runBlocking {
        me()
        db.chatQueue().upsertMessage(ChatMessageEntity("m-1", "c-1", "me", "Ana", "text", "Hi", null, null, null, 0, position = 1))
        isOnline = false
        assertEquals(SocialAnswer.Offline, chat.edit("m-1", "Hello"))
        assertEquals(SocialAnswer.Offline, chat.delete("m-1"))
        assertEquals("Hi", db.chatQueue().message("m-1")!!.body)
        isOnline = true
        assertEquals(SocialAnswer.Done(Unit), chat.edit("m-1", " Hello "))
        assertEquals("Hello" to true, db.chatQueue().message("m-1")!!.let { it.body to it.edited })
        // AC-CHT-004-02: deleted, it shows "Message deleted" to the author too: no text stays on the device.
        assertEquals(SocialAnswer.Done(Unit), chat.delete("m-1"))
        assertEquals(null to true, db.chatQueue().message("m-1")!!.let { it.body to it.deleted })
        // A change of a message not on this device (it came only to the server) changes nothing here.
        assertEquals(SocialAnswer.Done(Unit), chat.edit("m-elsewhere", "Hello"))
        assertNull(db.chatQueue().message("m-elsewhere"))
        // A refusal changes nothing; an invalid text is refused before asking.
        server.social = SocialAnswer.Refused("BR-CHT-003", "too_late")
        assertEquals(SocialAnswer.Refused("BR-CHT-003", "too_late"), chat.edit("m-1", "Late"))
        assertEquals("BR-CHT-001", (chat.edit("m-1", " ") as SocialAnswer.Refused).ruleId)
        assertEquals(SocialAnswer.Refused("BR-CHT-003", "too_late"), chat.report("m-1", "spam", null))
    }

    @Test
    fun `AC-CHT-002-01 a group chat with friends, checked before asking`() = runBlocking {
        me()
        db.social().upsertFriend(FriendEntity("f-1", "u-luis", "luis", "Luis", "Gómez", "avatar_fox", null, 0))
        assertIs<SocialAnswer.Done<String>>(chat.createGroup(" Trip ", listOf("u-luis")))
        assertEquals("group Trip u-luis", server.calls.single())
        assertEquals(1, refreshes)
        // AC-CHT-002-02: only friends; a name is needed.
        assertEquals("BR-CHT-005", (chat.createGroup("Trip", listOf("u-pedro")) as SocialAnswer.Refused).ruleId)
        assertEquals("BR-CHT-005", (chat.createGroup(" ", listOf("u-luis")) as SocialAnswer.Refused).ruleId)
        assertEquals(SocialAnswer.Done(Unit), chat.rename("g", "Beach"))
        assertEquals(SocialAnswer.Done(Unit), chat.add("g", listOf("u-marta")))
        assertEquals(SocialAnswer.Done(Unit), chat.remove("g", "u-marta"))
        assertEquals(SocialAnswer.Done("c-u-luis"), chat.openDirect("u-luis"))
        isOnline = false
        assertEquals(SocialAnswer.Offline, chat.openDirect("u-luis"))
        assertEquals(SocialAnswer.Offline, chat.createGroup("Trip", listOf("u-luis")))
    }

    @Test
    fun `AC-CHT-002-04 the people of a chat arrive with public fields, and leaving forgets the chat`() = runBlocking {
        me()
        feed.row("conversation", """{"id":"c-trip","kind":"group","thing_kind":null,"thing_id":null,"name":"Trip"}""")
        feed.row(
            "conversation_member",
            """{"id":"cm-me","conversation_id":"c-trip","user_id":"me","role":"manager","joined_at":"2026-03-10T15:00:00Z","member":{"id":"me","username":"ana.x","first_name":"Ana","last_name":"Pérez"}}""",
        )
        feed.row(
            "conversation_member",
            """{"id":"cm-luis","conversation_id":"c-trip","user_id":"u-luis","role":"member","joined_at":"2026-03-10T15:00:01Z","member":{"id":"u-luis","username":"luis","first_name":"Luis","last_name":"Gómez"}}""",
        )
        // A person whose public fields did not come is kept without them.
        feed.row("conversation_member", """{"id":"cm-x","conversation_id":"c-trip","user_id":"u-x","role":"member","joined_at":"2026-03-10T15:00:03Z","member":null}""")
        feed.row("conversation_member", """{"id":"cm-y","conversation_id":"c-trip","user_id":"u-y","role":"member","joined_at":"2026-03-10T15:00:04Z","member":{"id":"u-y"}}""")
        feed.row(
            "chat_message",
            """{"id":"m-1","conversation_id":"c-trip","author_id":"u-luis","author_name":"Luis Gómez","kind":"text","body":null,"event":null,"amount_minor":null,"currency":null,"received_at":"2026-03-10T15:00:02Z","position":7,"edited":true,"deleted":true}""",
        )
        download()
        assertEquals("Trip", db.chatQueue().conversation("c-trip")!!.name)
        assertEquals(listOf("Ana", "Luis", null, null), db.chatQueue().members("c-trip").map { it.firstName })
        assertEquals(7L to true, db.chatQueue().message("m-1")!!.let { it.position to it.deleted })
        assertEquals(listOf("c-trip"), chat.chats().first().map { it.id })
        // Luis leaves: only his row goes. Then the user is removed: nothing of the chat stays.
        feed.gone("conversation_member", "cm-luis")
        download()
        assertEquals(listOf("Ana", null, null), db.chatQueue().members("c-trip").map { it.firstName })
        isOnline = false
        chat.send("c-trip", "bye")
        feed.gone("conversation_member", "cm-me")
        feed.gone("conversation_member", "cm-unknown")
        download()
        assertNull(db.chatQueue().conversation("c-trip"))
        assertEquals(emptyList(), db.chatQueue().messages("c-trip"))
        assertEquals(emptyList(), lines("c-trip"))
    }

    @Test
    fun `ADR-0028 a message from the socket is stored like a downloaded one`() = runBlocking {
        me()
        val live = """{"id":"m-9","conversation_id":"c-1","author_id":"u-luis","author_name":"Luis","kind":"text","body":"Hi","event":null,"amount_minor":null,"currency":null,"received_at":"2026-03-10T15:00:00Z","position":3,"edited":false,"deleted":false}"""
        chat.receivedLive(Json.parseToJsonElement(live).jsonObject)
        assertEquals("Hi" to 3L, db.chatQueue().message("m-9")!!.let { it.body to it.position })
        // An edit of a message already here keeps its version; missing fields take their defaults.
        chat.receivedLive(Json.parseToJsonElement("""{"id":"m-9","conversation_id":"c-1","received_at":"2026-03-10T15:00:00Z","amount_minor":"500","edited":true}""").jsonObject)
        assertEquals(listOf<Any?>("text", 500L, 0L, true, null), db.chatQueue().message("m-9")!!.let { listOf(it.kind, it.amountMinor, it.position, it.edited, it.body) })
        // An unreadable one is ignored.
        chat.receivedLive(Json.parseToJsonElement("""{"id":"m-x"}""").jsonObject)
        chat.receivedLive(Json.parseToJsonElement("""{"id":"m-y","conversation_id":"c-1","received_at":"yesterday"}""").jsonObject)
        chat.receivedLive(Json.parseToJsonElement("""{"conversation_id":"c-1"}""").jsonObject)
        assertNull(db.chatQueue().message("m-x"))
        // DEC-156: the pushes of a chat count until it is opened.
        assertEquals(1, chat.pushed("c-1"))
        assertEquals(2, chat.pushed("c-1"))
        chat.opened("c-1")
        assertEquals(1, chat.pushed("c-1"))
        assertTrue(true)
    }

    @Test
    fun `BR-XCT-009 a call that breaks is a call without an answer, and a message removed meanwhile is skipped`() = runBlocking {
        me()
        server.failure = IllegalStateException("broken")
        assertEquals(SocialAnswer.NoConnection, chat.openDirect("u-luis"))
        ok(chat.send("c-1", "first"))
        assertEquals(listOf("first" to "pending"), pendingTexts("c-1"))
        // While the first goes, the user removes the last one: it is not sent.
        server.failure = null
        isOnline = false
        tick()
        ok(chat.send("c-1", "second"))
        tick()
        ok(chat.send("c-1", "third"))
        isOnline = true
        server.onSend = { runBlocking { db.chatQueue().allPending().lastOrNull()?.let { db.chatQueue().deletePending(it.id) } } }
        chat.flush()
        assertEquals(listOf("first", "second"), server.sent.map { it.third })
        assertEquals(listOf<String?>("first", "second"), storedTexts("c-1"))
    }
}
