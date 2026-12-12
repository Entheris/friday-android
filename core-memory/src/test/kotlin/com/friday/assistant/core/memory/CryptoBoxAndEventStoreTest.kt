package com.friday.assistant.core.memory

import com.friday.assistant.core.common.ChatMessage
import com.friday.assistant.core.common.ChatSessionSummary
import com.friday.assistant.core.common.MemoryFact
import com.friday.assistant.core.common.MessageRole
import com.friday.assistant.core.common.NoteItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException

class CryptoBoxAndEventStoreTest {

    @Test
    fun `aes gcm crypto box round trips with unique iv per encryption`() {
        val box = SoftwareAesGcmCryptoBox()
        val secret = "Friday encrypted memory payload #1"
        val enc1 = box.encryptString(secret)
        val enc2 = box.encryptString(secret)

        assertNotEquals("Randomized IV must produce distinct ciphertexts", enc1, enc2)
        assertEquals(secret, box.decryptString(enc1))
        assertEquals(secret, box.decryptString(enc2))
    }

    @Test(expected = AEADBadTagException::class)
    fun `aes gcm crypto box rejects tampered ciphertext`() {
        val box = SoftwareAesGcmCryptoBox()
        val raw = box.encrypt("sensitive fact".toByteArray())
        raw[raw.lastIndex] = (raw[raw.lastIndex].toInt() xor 0xFF).toByte()
        box.decrypt(raw)
    }

    @Test
    fun `event store supports fact upsert search delete and full wipe`() = runTest {
        val store = InMemoryEventStore()
        store.upsertFact(MemoryFact(key = "Valorant Team", value = "Paper Rex"))
        store.upsertFact(MemoryFact(key = "valorant team", value = "Sentinels"))
        store.upsertNote(NoteItem(title = "Buy espresso beans"))
        store.appendMessage(ChatMessage(role = MessageRole.USER, content = "Hello FRIDAY"))

        val facts = store.listFacts()
        assertEquals(1, facts.size)
        assertEquals("Sentinels", facts.single().value)
        assertEquals(1, store.searchFacts("sentinels").size)

        val exported = store.exportNonSecretJson()
        assertTrue(exported.contains("Sentinels"))
        assertTrue(exported.contains("Buy espresso beans"))

        store.wipeAllData()
        assertTrue(store.listFacts().isEmpty())
        assertTrue(store.listNotes().isEmpty())
        assertTrue(store.recentMessages().isEmpty())
        assertFalse(store.deleteFactByKey("valorant team"))
    }

    @Test
    fun `event store isolates multi-session chat history and supports switching and deleting sessions`() = runTest {
        val store = InMemoryEventStore()
        store.appendMessage(ChatMessage(role = MessageRole.USER, content = "First chat topic", sessionId = "s1", timestampMs = 1000L))
        store.appendMessage(ChatMessage(role = MessageRole.ASSISTANT, content = "Reply 1", sessionId = "s1", timestampMs = 1100L))
        store.upsertChatSession(ChatSessionSummary(id = "s1", title = "First chat topic", updatedAtMs = 1100L, messageCount = 2))

        store.appendMessage(ChatMessage(role = MessageRole.USER, content = "Second chat topic", sessionId = "s2", timestampMs = 2000L))
        store.upsertChatSession(ChatSessionSummary(id = "s2", title = "Second chat topic", updatedAtMs = 2000L, messageCount = 1))

        val sessions = store.listChatSessions()
        assertEquals(2, sessions.size)
        assertEquals("s2", sessions[0].id)
        assertEquals("s1", sessions[1].id)
        assertEquals(2, store.messagesForSession("s1").size)
        assertEquals(1, store.messagesForSession("s2").size)

        assertTrue(store.deleteChatSession("s2"))
        assertEquals(1, store.listChatSessions().size)
        assertEquals("s1", store.listChatSessions().single().id)
        assertEquals(2, store.messagesForSession("s1").size)
    }
}
