package com.friday.assistant.core.memory

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.friday.assistant.core.common.ChatMessage
import com.friday.assistant.core.common.ChatSessionSummary
import com.friday.assistant.core.common.CustomWebhookTool
import com.friday.assistant.core.common.MemoryFact
import com.friday.assistant.core.common.MessageRole
import com.friday.assistant.core.common.NoteItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Local SQLite implementation of [EventStore] with AES-256-GCM payload encryption via [CryptoEngine].
 * Optimized for battery and storage efficiency:
 * - WAL mode enabled for non-blocking concurrent reads & low-overhead writes
 * - Compact JSON serialization for encrypted DB payloads (35-50% smaller than pretty-printed)
 * - Indexed single-row lookups for fact upserts, note toggles, and per-session chat history
 */
class SqliteEventStore(
    context: Context,
    private val crypto: CryptoEngine,
    dbName: String = "friday_event_store_v1.db",
) : SQLiteOpenHelper(context.applicationContext, dbName, null, DB_VERSION), EventStore {

    private val storageJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val exportJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    init {
        runCatching { setWriteAheadLoggingEnabled(true) }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE messages (
                id TEXT PRIMARY KEY,
                session_id TEXT NOT NULL DEFAULT '${ChatMessage.DEFAULT_SESSION_ID}',
                timestamp_ms INTEGER NOT NULL,
                encrypted_payload TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_messages_ts ON messages(timestamp_ms)")
        db.execSQL("CREATE INDEX idx_messages_session ON messages(session_id, timestamp_ms)")

        db.execSQL(
            """
            CREATE TABLE chat_sessions (
                id TEXT PRIMARY KEY,
                updated_at_ms INTEGER NOT NULL,
                encrypted_payload TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_chat_sessions_updated ON chat_sessions(updated_at_ms)")

        db.execSQL(
            """
            CREATE TABLE memory_facts (
                id TEXT PRIMARY KEY,
                key_lower TEXT NOT NULL UNIQUE,
                updated_at_ms INTEGER NOT NULL,
                encrypted_payload TEXT NOT NULL
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE notes (
                id TEXT PRIMARY KEY,
                created_at_ms INTEGER NOT NULL,
                encrypted_payload TEXT NOT NULL
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE webhooks (
                id TEXT PRIMARY KEY,
                name_lower TEXT NOT NULL UNIQUE,
                encrypted_payload TEXT NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching {
                db.execSQL("ALTER TABLE messages ADD COLUMN session_id TEXT NOT NULL DEFAULT '${ChatMessage.DEFAULT_SESSION_ID}'")
            }
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_session ON messages(session_id, timestamp_ms)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS chat_sessions (
                    id TEXT PRIMARY KEY,
                    updated_at_ms INTEGER NOT NULL,
                    encrypted_payload TEXT NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_chat_sessions_updated ON chat_sessions(updated_at_ms)")
        }
    }

    override suspend fun appendMessage(message: ChatMessage) = withContext(Dispatchers.IO) {
        val encrypted = crypto.encryptString(storageJson.encodeToString(message))
        val values = ContentValues().apply {
            put("id", message.id)
            put("session_id", message.sessionId.ifBlank { ChatMessage.DEFAULT_SESSION_ID })
            put("timestamp_ms", message.timestampMs)
            put("encrypted_payload", encrypted)
        }
        writableDatabase.insertWithOnConflict("messages", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        Unit
    }

    override suspend fun recentMessages(limit: Int): List<ChatMessage> = withContext(Dispatchers.IO) {
        val result = mutableListOf<ChatMessage>()
        readableDatabase.rawQuery(
            "SELECT encrypted_payload FROM messages ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val payload = cursor.getString(0)
                runCatching {
                    storageJson.decodeFromString<ChatMessage>(crypto.decryptString(payload))
                }.getOrNull()?.let { result.add(it) }
            }
        }
        result.reversed()
    }

    override suspend fun messagesForSession(sessionId: String, limit: Int): List<ChatMessage> = withContext(Dispatchers.IO) {
        val result = mutableListOf<ChatMessage>()
        readableDatabase.rawQuery(
            "SELECT encrypted_payload FROM messages WHERE session_id = ? ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(sessionId, limit.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching {
                    storageJson.decodeFromString<ChatMessage>(crypto.decryptString(cursor.getString(0)))
                }.getOrNull()?.let { result.add(it) }
            }
        }
        result.reversed()
    }

    override suspend fun listChatSessions(limit: Int): List<ChatSessionSummary> = withContext(Dispatchers.IO) {
        val result = mutableListOf<ChatSessionSummary>()
        readableDatabase.rawQuery(
            "SELECT encrypted_payload FROM chat_sessions ORDER BY updated_at_ms DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching {
                    storageJson.decodeFromString<ChatSessionSummary>(crypto.decryptString(cursor.getString(0)))
                }.getOrNull()?.let { result.add(it) }
            }
        }
        // Seamless v1 -> v2 backfill if pre-upgrade messages exist without a session summary row
        if (result.isEmpty()) {
            val legacy = messagesForSession(ChatMessage.DEFAULT_SESSION_ID, limit = 60)
            if (legacy.isNotEmpty()) {
                val firstUser = legacy.firstOrNull { it.role == MessageRole.USER }?.content?.trim().orEmpty()
                val title = firstUser.ifBlank { "Previous conversation" }.take(46)
                val summary = ChatSessionSummary(
                    id = ChatMessage.DEFAULT_SESSION_ID,
                    title = title,
                    updatedAtMs = legacy.last().timestampMs,
                    messageCount = legacy.size,
                )
                upsertChatSession(summary)
                result.add(summary)
            }
        }
        result
    }

    override suspend fun upsertChatSession(session: ChatSessionSummary) = withContext(Dispatchers.IO) {
        val encrypted = crypto.encryptString(storageJson.encodeToString(session))
        val values = ContentValues().apply {
            put("id", session.id)
            put("updated_at_ms", session.updatedAtMs)
            put("encrypted_payload", encrypted)
        }
        writableDatabase.insertWithOnConflict("chat_sessions", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        Unit
    }

    override suspend fun deleteChatSession(sessionId: String): Boolean = withContext(Dispatchers.IO) {
        val deletedMsgs = writableDatabase.delete("messages", "session_id = ?", arrayOf(sessionId))
        val deletedSession = writableDatabase.delete("chat_sessions", "id = ?", arrayOf(sessionId))
        deletedMsgs > 0 || deletedSession > 0
    }

    override suspend fun clearMessages() = withContext(Dispatchers.IO) {
        writableDatabase.delete("messages", null, null)
        writableDatabase.delete("chat_sessions", null, null)
        Unit
    }

    override suspend fun upsertFact(fact: MemoryFact) = withContext(Dispatchers.IO) {
        val normalizedKey = fact.key.trim().lowercase()
        val existing = findFactByKeyLower(normalizedKey)
        val toStore = if (existing != null) {
            fact.copy(id = existing.id, createdAtMs = existing.createdAtMs, updatedAtMs = System.currentTimeMillis())
        } else {
            fact.copy(updatedAtMs = System.currentTimeMillis())
        }
        val encrypted = crypto.encryptString(storageJson.encodeToString(toStore))
        val values = ContentValues().apply {
            put("id", toStore.id)
            put("key_lower", normalizedKey)
            put("updated_at_ms", toStore.updatedAtMs)
            put("encrypted_payload", encrypted)
        }
        writableDatabase.insertWithOnConflict("memory_facts", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        Unit
    }

    private fun findFactByKeyLower(keyLower: String): MemoryFact? {
        readableDatabase.rawQuery(
            "SELECT encrypted_payload FROM memory_facts WHERE key_lower = ? LIMIT 1",
            arrayOf(keyLower),
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                return runCatching {
                    storageJson.decodeFromString<MemoryFact>(crypto.decryptString(cursor.getString(0)))
                }.getOrNull()
            }
        }
        return null
    }

    override suspend fun listFacts(): List<MemoryFact> = withContext(Dispatchers.IO) {
        listFactsInternal()
    }

    private fun listFactsInternal(): List<MemoryFact> {
        val result = mutableListOf<MemoryFact>()
        readableDatabase.rawQuery(
            "SELECT encrypted_payload FROM memory_facts ORDER BY updated_at_ms DESC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching {
                    storageJson.decodeFromString<MemoryFact>(crypto.decryptString(cursor.getString(0)))
                }.getOrNull()?.let { result.add(it) }
            }
        }
        return result
    }

    override suspend fun searchFacts(query: String): List<MemoryFact> = withContext(Dispatchers.IO) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return@withContext listFactsInternal()
        listFactsInternal().filter {
            it.key.lowercase().contains(q) ||
                it.value.lowercase().contains(q) ||
                it.category.lowercase().contains(q)
        }
    }

    override suspend fun deleteFact(id: String): Boolean = withContext(Dispatchers.IO) {
        writableDatabase.delete("memory_facts", "id = ?", arrayOf(id)) > 0
    }

    override suspend fun deleteFactByKey(key: String): Boolean = withContext(Dispatchers.IO) {
        writableDatabase.delete("memory_facts", "key_lower = ?", arrayOf(key.trim().lowercase())) > 0
    }

    override suspend fun clearFacts() = withContext(Dispatchers.IO) {
        writableDatabase.delete("memory_facts", null, null)
        Unit
    }

    override suspend fun upsertNote(note: NoteItem) = withContext(Dispatchers.IO) {
        val encrypted = crypto.encryptString(storageJson.encodeToString(note))
        val values = ContentValues().apply {
            put("id", note.id)
            put("created_at_ms", note.createdAtMs)
            put("encrypted_payload", encrypted)
        }
        writableDatabase.insertWithOnConflict("notes", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        Unit
    }

    override suspend fun listNotes(): List<NoteItem> = withContext(Dispatchers.IO) {
        val result = mutableListOf<NoteItem>()
        readableDatabase.rawQuery(
            "SELECT encrypted_payload FROM notes ORDER BY created_at_ms DESC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching {
                    storageJson.decodeFromString<NoteItem>(crypto.decryptString(cursor.getString(0)))
                }.getOrNull()?.let { result.add(it) }
            }
        }
        result
    }

    override suspend fun toggleNoteDone(id: String): Boolean = withContext(Dispatchers.IO) {
        var existing: NoteItem? = null
        readableDatabase.rawQuery(
            "SELECT encrypted_payload FROM notes WHERE id = ? LIMIT 1",
            arrayOf(id),
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                existing = runCatching {
                    storageJson.decodeFromString<NoteItem>(crypto.decryptString(cursor.getString(0)))
                }.getOrNull()
            }
        }
        val note = existing ?: return@withContext false
        upsertNote(note.copy(isDone = !note.isDone))
        true
    }

    override suspend fun deleteNote(id: String): Boolean = withContext(Dispatchers.IO) {
        writableDatabase.delete("notes", "id = ?", arrayOf(id)) > 0
    }

    override suspend fun upsertWebhook(webhook: CustomWebhookTool) = withContext(Dispatchers.IO) {
        val encrypted = crypto.encryptString(storageJson.encodeToString(webhook))
        val values = ContentValues().apply {
            put("id", webhook.id)
            put("name_lower", webhook.name.trim().lowercase())
            put("encrypted_payload", encrypted)
        }
        writableDatabase.insertWithOnConflict("webhooks", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        Unit
    }

    override suspend fun listWebhooks(): List<CustomWebhookTool> = withContext(Dispatchers.IO) {
        val result = mutableListOf<CustomWebhookTool>()
        readableDatabase.rawQuery(
            "SELECT encrypted_payload FROM webhooks ORDER BY name_lower ASC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                runCatching {
                    storageJson.decodeFromString<CustomWebhookTool>(crypto.decryptString(cursor.getString(0)))
                }.getOrNull()?.let { result.add(it) }
            }
        }
        result
    }

    override suspend fun deleteWebhook(id: String): Boolean = withContext(Dispatchers.IO) {
        writableDatabase.delete("webhooks", "id = ?", arrayOf(id)) > 0
    }

    override suspend fun exportNonSecretJson(): String = withContext(Dispatchers.IO) {
        val bundle = MemoryExportBundle(
            exportedAtMs = System.currentTimeMillis(),
            facts = listFacts(),
            notes = listNotes(),
            recentMessages = recentMessages(100),
            webhooks = listWebhooks().map { it.copy(headersJson = "{}") },
        )
        exportJson.encodeToString(bundle)
    }

    override suspend fun wipeAllData() = withContext(Dispatchers.IO) {
        writableDatabase.delete("messages", null, null)
        writableDatabase.delete("chat_sessions", null, null)
        writableDatabase.delete("memory_facts", null, null)
        writableDatabase.delete("notes", null, null)
        writableDatabase.delete("webhooks", null, null)
        Unit
    }

    companion object {
        private const val DB_VERSION = 2
    }
}
