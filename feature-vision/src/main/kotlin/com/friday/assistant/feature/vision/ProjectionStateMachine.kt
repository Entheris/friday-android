package com.friday.assistant.feature.vision

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ProjectionLifecycleState {
    IDLE,
    REQUESTING_CONSENT,
    STARTING_FOREGROUND,
    ACTIVE,
    STOPPING,
    ERROR,
}

data class ProjectionStatus(
    val state: ProjectionLifecycleState = ProjectionLifecycleState.IDLE,
    val statusMessage: String = "Screen sharing is off",
    val lastError: String? = null,
    val framesCaptured: Int = 0,
    val activeSessionId: String? = null,
)

/**
 * Pure-Kotlin lifecycle state machine enforcing Android 14+ MediaProjection invariants:
 * 1) Explicit user consent required per session.
 * 2) Consent tokens are strictly single-use (never reused across restarts).
 * 3) Foreground service must enter [STARTING_FOREGROUND] BEFORE projection capture starts.
 * 4) Revocation or errors always transition cleanly back to [IDLE] or [ERROR] with cleanup.
 */
class ProjectionStateMachine {
    private val consumedConsentIds = LinkedHashSet<String>()
    private val _status = MutableStateFlow(ProjectionStatus())
    val status: StateFlow<ProjectionStatus> = _status.asStateFlow()

    @Synchronized
    fun onConsentRequested() {
        _status.value = ProjectionStatus(
            state = ProjectionLifecycleState.REQUESTING_CONSENT,
            statusMessage = "Waiting for Android screen-capture consent...",
        )
    }

    @Synchronized
    fun onConsentDenied() {
        _status.value = ProjectionStatus(
            state = ProjectionLifecycleState.IDLE,
            statusMessage = "Screen sharing cancelled (consent not granted).",
        )
    }

    @Synchronized
    fun tryStartWithConsent(consentTokenId: String): Result<Unit> {
        if (consentTokenId.isBlank()) {
            return fail("Missing consent token ID.")
        }
        if (consumedConsentIds.contains(consentTokenId)) {
            return fail("Consent token was already consumed. Android 14+ requires fresh user consent for each screen-share session.")
        }
        consumedConsentIds.add(consentTokenId)
        _status.value = ProjectionStatus(
            state = ProjectionLifecycleState.STARTING_FOREGROUND,
            statusMessage = "Starting foreground projection service...",
            activeSessionId = consentTokenId,
        )
        return Result.success(Unit)
    }

    @Synchronized
    fun onForegroundAndProjectionActive(sessionId: String): Result<Unit> {
        val current = _status.value
        if (current.state != ProjectionLifecycleState.STARTING_FOREGROUND) {
            return fail("Invalid transition: foreground service must be started before activating MediaProjection (was ${current.state}).")
        }
        _status.value = current.copy(
            state = ProjectionLifecycleState.ACTIVE,
            statusMessage = "Screen sharing active (live snapshot ready)",
            lastError = null,
            activeSessionId = sessionId,
        )
        return Result.success(Unit)
    }

    @Synchronized
    fun onFrameCaptured() {
        val current = _status.value
        if (current.state == ProjectionLifecycleState.ACTIVE) {
            _status.value = current.copy(framesCaptured = current.framesCaptured + 1)
        }
    }

    @Synchronized
    fun onStopping(reason: String = "Stopping screen sharing...") {
        _status.value = _status.value.copy(
            state = ProjectionLifecycleState.STOPPING,
            statusMessage = reason,
        )
    }

    @Synchronized
    fun onStopped(reason: String = "Screen sharing stopped") {
        _status.value = ProjectionStatus(
            state = ProjectionLifecycleState.IDLE,
            statusMessage = reason,
            lastError = null,
            framesCaptured = 0,
            activeSessionId = null,
        )
    }

    @Synchronized
    fun onError(errorMessage: String) {
        _status.value = ProjectionStatus(
            state = ProjectionLifecycleState.ERROR,
            statusMessage = "Screen sharing stopped due to an error",
            lastError = errorMessage,
            framesCaptured = 0,
            activeSessionId = null,
        )
    }

    private fun fail(reason: String): Result<Unit> {
        onError(reason)
        return Result.failure(IllegalStateException(reason))
    }
}
