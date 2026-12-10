package com.friday.assistant.feature.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectionStateMachineTest {

    @Test
    fun `state machine enforces foreground-before-active and single-use consent tokens`() {
        val sm = ProjectionStateMachine()

        // Cannot activate without entering STARTING_FOREGROUND first
        val badActivate = sm.onForegroundAndProjectionActive("tok-1")
        assertTrue(badActivate.isFailure)
        assertEquals(ProjectionLifecycleState.ERROR, sm.status.value.state)

        // Valid lifecycle: consent -> starting foreground -> active -> frame -> stopped
        sm.onConsentRequested()
        assertEquals(ProjectionLifecycleState.REQUESTING_CONSENT, sm.status.value.state)

        assertTrue(sm.tryStartWithConsent("tok-1").isSuccess)
        assertEquals(ProjectionLifecycleState.STARTING_FOREGROUND, sm.status.value.state)

        assertTrue(sm.onForegroundAndProjectionActive("tok-1").isSuccess)
        assertEquals(ProjectionLifecycleState.ACTIVE, sm.status.value.state)

        sm.onFrameCaptured()
        assertEquals(1, sm.status.value.framesCaptured)

        sm.onStopped("Stopped cleanly")
        assertEquals(ProjectionLifecycleState.IDLE, sm.status.value.state)

        // Reusing tok-1 MUST fail (Android 14+ single-use MediaProjection consent invariant)
        val reuseAttempt = sm.tryStartWithConsent("tok-1")
        assertTrue(reuseAttempt.isFailure)
        assertEquals(ProjectionLifecycleState.ERROR, sm.status.value.state)
        assertTrue(sm.status.value.lastError.orEmpty().contains("already consumed"))
    }
}
