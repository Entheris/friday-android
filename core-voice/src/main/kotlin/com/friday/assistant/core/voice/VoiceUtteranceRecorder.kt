package com.friday.assistant.core.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Direct PCM AudioRecord capture with live amplitude feed and Voice Activity Detection (VAD).
 * Used for:
 * 1) Owner voiceprint enrollment (2.8s guided samples)
 * 2) Live voiceprint verification tester
 * 3) Owner-locked full spoken command capture (verifies speaker BEFORE sending audio to AI or running tools)
 */
class VoiceUtteranceRecorder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    @Volatile
    private var stopRequested = false

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    fun stopEarly() {
        stopRequested = true
    }

    fun cancel() {
        stopRequested = true
        activeJob?.cancel()
        activeJob = null
        _isRecording.value = false
        _amplitude.value = 0f
    }

    @SuppressLint("MissingPermission")
    fun recordFixedWindow(
        durationMs: Long = 2800L,
        onComplete: (Result<ShortArray>) -> Unit,
    ) {
        cancel()
        stopRequested = false
        activeJob = scope.launch {
            _isRecording.value = true
            val result = captureLoop(
                maxDurationMs = durationMs,
                useVadAutoStop = false,
                silenceHoldMs = durationMs,
            )
            _isRecording.value = false
            _amplitude.value = 0f
            onComplete(result)
        }
    }

    /**
     * Records a full spoken command with automatic end-of-speech VAD (stops ~1.25s after user stops speaking,
     * or immediately when user calls [stopEarly], or at [maxDurationMs]).
     */
    @SuppressLint("MissingPermission")
    fun recordSpokenCommand(
        maxDurationMs: Long = 10_000L,
        silenceHoldMs: Long = 1250L,
        onComplete: (Result<ShortArray>) -> Unit,
    ) {
        cancel()
        stopRequested = false
        activeJob = scope.launch {
            _isRecording.value = true
            val result = captureLoop(
                maxDurationMs = maxDurationMs,
                useVadAutoStop = true,
                silenceHoldMs = silenceHoldMs,
            )
            _isRecording.value = false
            _amplitude.value = 0f
            onComplete(result)
        }
    }

    @SuppressLint("MissingPermission")
    private fun captureLoop(
        maxDurationMs: Long,
        useVadAutoStop: Boolean,
        silenceHoldMs: Long,
    ): Result<ShortArray> = runCatching {
        val sampleRate = SpeakerVoiceprintExtractor.SAMPLE_RATE_HZ
        val maxSamples = ((sampleRate * maxDurationMs) / 1000L).toInt()
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2,
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw IllegalStateException("Microphone AudioRecord failed to initialize.")
        }

        val collected = ShortArray(maxSamples)
        var offset = 0
        val chunk = ShortArray(800) // 50ms chunks
        var speechDetected = false
        var lastSpeechMs = System.currentTimeMillis()
        val startMs = System.currentTimeMillis()

        try {
            recorder.startRecording()
            while (offset < maxSamples && !stopRequested) {
                val toRead = minOf(chunk.size, maxSamples - offset)
                val read = recorder.read(chunk, 0, toRead)
                if (read <= 0) break

                System.arraycopy(chunk, 0, collected, offset, read)
                offset += read

                var sumSq = 0.0
                var peak = 0
                for (i in 0 until read) {
                    val v = chunk[i].toInt()
                    val a = abs(v)
                    if (a > peak) peak = a
                    val n = v / 32768.0
                    sumSq += n * n
                }
                val rms = sqrt(sumSq / read).toFloat()
                _amplitude.value = (rms * 5.5f).coerceIn(0.06f, 1f)

                val now = System.currentTimeMillis()
                if (peak > 1250 || rms > 0.028f) {
                    speechDetected = true
                    lastSpeechMs = now
                }

                if (useVadAutoStop) {
                    if (speechDetected && (now - lastSpeechMs >= silenceHoldMs) && (now - startMs >= 900L)) {
                        break
                    }
                    if (!speechDetected && (now - startMs >= 4500L)) {
                        throw IllegalStateException("No speech detected. Tap the orb and speak closer to the mic.")
                    }
                }
            }
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }

        collected.copyOf(offset)
    }
}
