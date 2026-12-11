package com.friday.assistant.core.common

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

@Serializable
enum class DiagnosticLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR,
}

@Serializable
data class DiagnosticEvent(
    val timestampMs: Long = System.currentTimeMillis(),
    val level: DiagnosticLevel,
    val tag: String,
    val message: String,
)

class DiagnosticStore(
    private val maxEntries: Int = 300,
    private val logSink: ((DiagnosticLevel, String, String) -> Unit)? = null,
) {
    private val lock = Any()
    private val buffer = ArrayDeque<DiagnosticEvent>(maxEntries)
    private val _events = MutableStateFlow<List<DiagnosticEvent>>(emptyList())
    val events: StateFlow<List<DiagnosticEvent>> = _events.asStateFlow()

    fun log(level: DiagnosticLevel, tag: String, message: String) {
        val sanitized = sanitizeSecrets(message)
        val entry = DiagnosticEvent(
            timestampMs = System.currentTimeMillis(),
            level = level,
            tag = tag,
            message = sanitized,
        )
        runCatching { logSink?.invoke(level, tag, sanitized) }
        synchronized(lock) {
            if (buffer.size >= maxEntries) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            _events.value = buffer.toList()
        }
    }

    fun info(tag: String, message: String) = log(DiagnosticLevel.INFO, tag, message)
    fun warn(tag: String, message: String) = log(DiagnosticLevel.WARN, tag, message)
    fun error(tag: String, message: String) = log(DiagnosticLevel.ERROR, tag, message)
    fun debug(tag: String, message: String) = log(DiagnosticLevel.DEBUG, tag, message)

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _events.value = emptyList()
        }
    }

    fun exportReport(capabilities: DeviceCapabilities?): String = buildString {
        appendLine("=== FRIDAY Diagnostic Report ===")
        if (capabilities != null) {
            appendLine(capabilities.summaryForPrompt())
            capabilities.oemAdvisory()?.let { appendLine("Advisory: $it") }
        }
        appendLine("--- Events (${_events.value.size}) ---")
        _events.value.forEach { e ->
            appendLine("[${e.timestampMs}] ${e.level.name}/${e.tag}: ${e.message}")
        }
    }

    companion object {
        private val secretPatterns = listOf(
            Regex("""AIza[0-9A-Za-z\-_]{20,}"""),
            Regex("""sk-[0-9A-Za-z\-_]{16,}"""),
            Regex("""(?i)(bearer\s+)[0-9A-Za-z\-._~+/]+=*"""),
            Regex("""(?i)(api[_-]?key|token|authorization|client[_-]?secret)\s*[:=]\s*[^\s,;"]+"""),
        )

        fun sanitizeSecrets(input: String): String {
            var output = input
            for (pattern in secretPatterns) {
                output = pattern.replace(output, "[REDACTED]")
            }
            return output
        }
    }
}
