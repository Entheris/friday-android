package com.friday.assistant.core.memory

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.friday.assistant.core.common.ChatMessage
import com.friday.assistant.core.common.CustomWebhookTool
import com.friday.assistant.core.common.MemoryFact
import com.friday.assistant.core.common.NoteItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Local SQLite implementation of [EventStore] with AES-256-GCM payload encryption via [CryptoEngine].
 * Data stays strictly on-device until the user explicitly exports or wipes it.
 */
class SqliteEventStore(
    context: Context,
    private val crypto: CryptoEngine,
    dbName: String = "friday_event_store_v1.db",
) : SQLiteOpenHelper(context.applicationContext, dbName, null, DB_VERSION), EventStore {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE messages (
                id TEXT PRIMARY KEY,
                timestamp_ms INTEGER NOT NULL,
                encrypted_payload TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_messages_ts ON messages(timestamp_ms)")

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
        // Initial v1 schema. Future migrations will alter tables safely without data loss.
    }

    override suspend fun appendMessage(message: ChatMessage) = withContext(Dispatchers.IO) {
        val encrypted = crypto.encryptString(json.encodeToString(message))
        val values = ContentValues().apply {
            put("id", message.id)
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
                    json.decodeFromString<ChatMessage>(crypto.decryptString(payload))
                }.getOrNull()?.let { result.add(it) }
            }
        }
        result.reversed()
    }

    override suspend fun clearMessages() = withContext(Dispatchers.IO) {
        writableDatabase.delete("messages", null, null)
        Unit
    }

    override suspend fun upsertFact(fact: MemoryFact) = withContext(Dispatchers.IO) {
        val normalizedKey = fact.key.trim().lowercase()
        val existing = listFactsInternal().firstOrNull { it.key.trim().lowercase() == normalizedKey }
        val toStore = if (existing != null) {
            fact.copy(id = existing.id, createdAtMs = existing.createdAtMs, updatedAtMs = System.currentTimeMillis())
        } else {
            fact.copy(updatedAtMs = System.currentTimeMillis())
        }
        val encrypted = crypto.encryptString(json.encodeToString(toStore))
        val values = ContentValues().apply {
            put("id", toStore.id)
            put("key_lower", normalizedKey)
            put("updated_at_ms", toStore.updatedAtMs)
            put("encrypted_payload", encrypted)
        }
        writableDatabase.insertWithOnConflict("memory_facts", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        Unit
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
                    json.decodeFromString<MemoryFact>(crypto.decryptString(cursor.getString(0)))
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
        val encrypted = crypto.encryptString(json.encodeToString(note))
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
                    json.decodeFromString<NoteItem>(crypto.decryptString(cursor.getString(0)))
                }.getOrNull()?.let { result.add(it) }
            }
        }
        result
    }

    override suspend fun toggleNoteDone(id: String): Boolean = withContext(Dispatchers.IO) {
        val note = listNotes().firstOrNull { it.id == id } ?: return@withContext false
        upsertNote(note.copy(isDone = !note.isDone))
        true
    }

    override suspend fun deleteNote(id: String): Boolean = withContext(Dispatchers.IO) {
        writableDatabase.delete("notes", "id = ?", arrayOf(id)) > 0
    }

    override suspend fun upsertWebhook(webhook: CustomWebhookTool) = withContext(Dispatchers.IO) {
        val encrypted = crypto.encryptString(json.encodeToString(webhook))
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
                    json.decodeFromString<CustomWebhookTool>(crypto.decryptString(cursor.getString(0)))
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
        json.encodeToString(bundle)
    }

    override suspend fun wipeAllData() = withContext(Dispatchers.IO) {
        writableDatabase.delete("messages", null, null)
        writableDatabase.delete("memory_facts", null, null)
        writableDatabase.delete("notes", null, null)
        writableDatabase.delete("webhooks", null, null)
        Unit
    }

    companion object {
        private const val DB_VERSION = 1
    }
}
