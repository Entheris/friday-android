package com.friday.assistant.core.memory

import com.friday.assistant.core.common.ChatMessage
import com.friday.assistant.core.common.ChatSessionSummary
import com.friday.assistant.core.common.CustomWebhookTool
import com.friday.assistant.core.common.MemoryFact
import com.friday.assistant.core.common.NoteItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class MemoryExportBundle(
    val exportedAtMs: Long,
    val facts: List<MemoryFact>,
    val notes: List<NoteItem>,
    val recentMessages: List<ChatMessage>,
    val webhooks: List<CustomWebhookTool>,
)

interface EventStore {
    suspend fun appendMessage(message: ChatMessage)
    suspend fun recentMessages(limit: Int = 40): List<ChatMessage>
    suspend fun messagesForSession(sessionId: String, limit: Int = 80): List<ChatMessage>
    suspend fun listChatSessions(limit: Int = 25): List<ChatSessionSummary>
    suspend fun upsertChatSession(session: ChatSessionSummary)
    suspend fun deleteChatSession(sessionId: String): Boolean
    suspend fun clearMessages()

    suspend fun upsertFact(fact: MemoryFact)
    suspend fun listFacts(): List<MemoryFact>
    suspend fun searchFacts(query: String): List<MemoryFact>
    suspend fun deleteFact(id: String): Boolean
    suspend fun deleteFactByKey(key: String): Boolean
    suspend fun clearFacts()

    suspend fun upsertNote(note: NoteItem)
    suspend fun listNotes(): List<NoteItem>
    suspend fun toggleNoteDone(id: String): Boolean
    suspend fun deleteNote(id: String): Boolean

    suspend fun upsertWebhook(webhook: CustomWebhookTool)
    suspend fun listWebhooks(): List<CustomWebhookTool>
    suspend fun deleteWebhook(id: String): Boolean

    suspend fun exportNonSecretJson(): String
    suspend fun wipeAllData()
}

class InMemoryEventStore : EventStore {
    private val lock = Any()
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val messages = mutableListOf<ChatMessage>()
    private val sessions = linkedMapOf<String, ChatSessionSummary>()
    private val facts = linkedMapOf<String, MemoryFact>()
    private val notes = linkedMapOf<String, NoteItem>()
    private val webhooks = linkedMapOf<String, CustomWebhookTool>()

    override suspend fun appendMessage(message: ChatMessage) {
        synchronized(lock) {
            messages.add(message)
        }
    }

    override suspend fun recentMessages(limit: Int): List<ChatMessage> = synchronized(lock) {
        messages.takeLast(limit)
    }

    override suspend fun messagesForSession(sessionId: String, limit: Int): List<ChatMessage> = synchronized(lock) {
        messages.filter { it.sessionId == sessionId }.takeLast(limit)
    }

    override suspend fun listChatSessions(limit: Int): List<ChatSessionSummary> = synchronized(lock) {
        sessions.values.sortedByDescending { it.updatedAtMs }.take(limit)
    }

    override suspend fun upsertChatSession(session: ChatSessionSummary) {
        synchronized(lock) {
            sessions[session.id] = session
        }
    }

    override suspend fun deleteChatSession(sessionId: String): Boolean = synchronized(lock) {
        val removed = sessions.remove(sessionId) != null
        val removedMsgs = messages.removeAll { it.sessionId == sessionId }
        removed || removedMsgs
    }

    override suspend fun clearMessages() {
        synchronized(lock) {
            messages.clear()
            sessions.clear()
        }
    }

    override suspend fun upsertFact(fact: MemoryFact) {
        synchronized(lock) {
            val existing = facts.values.firstOrNull { it.key.equals(fact.key, ignoreCase = true) }
            if (existing != null) {
                facts[existing.id] = fact.copy(id = existing.id, createdAtMs = existing.createdAtMs)
            } else {
                facts[fact.id] = fact
            }
        }
    }

    override suspend fun listFacts(): List<MemoryFact> = synchronized(lock) {
        facts.values.sortedByDescending { it.updatedAtMs }
    }

    override suspend fun searchFacts(query: String): List<MemoryFact> = synchronized(lock) {
        val q = query.trim().lowercase()
        val all = facts.values.sortedByDescending { it.updatedAtMs }
        if (q.isEmpty()) all else all.filter {
            it.key.lowercase().contains(q) ||
                it.value.lowercase().contains(q) ||
                it.category.lowercase().contains(q)
        }
    }

    override suspend fun deleteFact(id: String): Boolean = synchronized(lock) {
        facts.remove(id) != null
    }

    override suspend fun deleteFactByKey(key: String): Boolean = synchronized(lock) {
        val match = facts.values.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: return false
        facts.remove(match.id) != null
    }

    override suspend fun clearFacts() {
        synchronized(lock) {
            facts.clear()
        }
    }

    override suspend fun upsertNote(note: NoteItem) {
        synchronized(lock) {
            notes[note.id] = note
        }
    }

    override suspend fun listNotes(): List<NoteItem> = synchronized(lock) {
        notes.values.sortedByDescending { it.createdAtMs }
    }

    override suspend fun toggleNoteDone(id: String): Boolean = synchronized(lock) {
        val existing = notes[id] ?: return false
        notes[id] = existing.copy(isDone = !existing.isDone)
        true
    }

    override suspend fun deleteNote(id: String): Boolean = synchronized(lock) {
        notes.remove(id) != null
    }

    override suspend fun upsertWebhook(webhook: CustomWebhookTool) {
        synchronized(lock) {
            webhooks[webhook.id] = webhook
        }
    }

    override suspend fun listWebhooks(): List<CustomWebhookTool> = synchronized(lock) {
        webhooks.values.sortedBy { it.name.lowercase() }
    }

    override suspend fun deleteWebhook(id: String): Boolean = synchronized(lock) {
        webhooks.remove(id) != null
    }

    override suspend fun exportNonSecretJson(): String = synchronized(lock) {
        val bundle = MemoryExportBundle(
            exportedAtMs = System.currentTimeMillis(),
            facts = facts.values.sortedByDescending { it.updatedAtMs },
            notes = notes.values.sortedByDescending { it.createdAtMs },
            recentMessages = messages.takeLast(100),
            webhooks = webhooks.values.sortedBy { it.name.lowercase() }.map { it.copy(headersJson = "{}") },
        )
        json.encodeToString(bundle)
    }

    override suspend fun wipeAllData() {
        synchronized(lock) {
            messages.clear()
            sessions.clear()
            facts.clear()
            notes.clear()
            webhooks.clear()
        }
    }
}
