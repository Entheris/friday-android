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
     * Records a full spoken command with generous adaptive ambient noise-floor VAD:
     * waits for ~2.2s of genuine silence after your last word (never cutting you off mid-sentence
     * or on softer syllables!), supports up to 20s continuous speech, or stops immediately when tapping Stop [stopEarly].
     */
    @SuppressLint("MissingPermission")
    fun recordSpokenCommand(
        maxDurationMs: Long = 20_000L,
        silenceHoldMs: Long = 2200L,
        skipTapBlanking: Boolean = false,
        noSpeechTimeoutMs: Long = 6000L,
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
                skipTapBlanking = skipTapBlanking,
                noSpeechTimeoutMs = noSpeechTimeoutMs,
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
        skipTapBlanking: Boolean = false,
        noSpeechTimeoutMs: Long = 5200L,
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
        val tapBlankingSamples = if (skipTapBlanking) 0 else (sampleRate * 200L / 1000L).toInt()
        var discardedWarmup = 0
        var noiseCalibSum = 0.0
        var noiseCalibCount = 0
        var noiseFloorRms = 0.006f
        var consecutiveVoicedChunks = 0
        var speechDetected = false
        var lastSpeechMs = System.currentTimeMillis()
        val startMs = System.currentTimeMillis()

        try {
            recorder.startRecording()
            while (offset < maxSamples && !stopRequested) {
                val toRead = minOf(chunk.size, maxSamples - offset)
                val read = recorder.read(chunk, 0, toRead)
                if (read <= 0) break

                // Compute chunk RMS & peak first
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

                // Discard the initial ~200ms after tapping the orb (screen tap thud) while sampling
                // the room's ambient noise floor (fan/AC/PC hum) on the trailing warmup chunks.
                if (discardedWarmup < tapBlankingSamples) {
                    discardedWarmup += read
                    if (discardedWarmup >= (sampleRate * 100L / 1000L) && rms < 0.05f) {
                        noiseCalibSum += rms
                        noiseCalibCount++
                        noiseFloorRms = (noiseCalibSum / noiseCalibCount).toFloat().coerceIn(0.003f, 0.025f)
                    }
                    _amplitude.value = 0.14f
                    continue
                }

                System.arraycopy(chunk, 0, collected, offset, read)
                offset += read

                // Visual amplitude normalized above ambient floor so the waveform dances crisply to speech
                val aboveFloor = (rms - noiseFloorRms * 0.65f).coerceAtLeast(0f)
                _amplitude.value = (0.12f + aboveFloor * 9.0f).coerceIn(0.10f, 1f)

                val now = System.currentTimeMillis()
                // Sensitive adaptive hysteresis: catches natural & softer mid-sentence syllables on no-AGC
                // VOICE_RECOGNITION mics without letting steady fan/AC hum hold VAD open forever.
                val speechStartRms = maxOf(0.012f, noiseFloorRms * 1.85f)
                val speechHoldRms = maxOf(0.0080f, noiseFloorRms * 1.28f)
                val chunkHasVoice = if (!speechDetected) {
                    rms >= speechStartRms || (peak > 800 && rms >= speechHoldRms)
                } else {
                    rms >= speechHoldRms || peak > 720
                }

                if (chunkHasVoice) {
                    consecutiveVoicedChunks++
                    if (consecutiveVoicedChunks >= 2 || speechDetected) {
                        speechDetected = true
                        lastSpeechMs = now
                    }
                } else {
                    consecutiveVoicedChunks = 0
                    // Slowly adapt noise floor downward if room gets quieter before speech begins
                    if (!speechDetected && rms < noiseFloorRms) {
                        noiseFloorRms = (noiseFloorRms * 0.85f + rms * 0.15f).coerceIn(0.003f, 0.025f)
                    }
                }

                if (useVadAutoStop) {
                    if (speechDetected && (now - lastSpeechMs >= silenceHoldMs) && (now - startMs >= 1100L)) {
                        break
                    }
                    if (!speechDetected && (now - startMs >= noSpeechTimeoutMs)) {
                        throw IllegalStateException("No speech detected. Say \"Hey FRIDAY\" or tap the mic and speak clearly.")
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
