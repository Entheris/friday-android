package com.friday.assistant.core.tools

import com.friday.assistant.core.common.CapabilityKey
import com.friday.assistant.core.common.DeviceCapabilities
import java.util.UUID

enum class ToolRiskLevel {
    /** Pure read/compute, no side effects, no external network. */
    READ_ONLY,

    /** Benign on-device action (timer, note, memory save, torch). */
    LOCAL_ACTION,

    /** External HTTPS call; requires the user to opt in to that integration. */
    EXTERNAL_NETWORK,

    /** Consequential action (communication draft, memory wipe, screen capture, custom webhook POST). */
    CONSEQUENTIAL_CONFIRM,
}

data class ConfirmationRequest(
    val id: String = UUID.randomUUID().toString(),
    val toolName: String,
    val title: String,
    val humanSummary: String,
    val riskLevel: ToolRiskLevel,
    val arguments: Map<String, String>,
)

sealed class PolicyDecision {
    data object Allowed : PolicyDecision()
    data class NeedsConfirmation(val request: ConfirmationRequest) : PolicyDecision()
    data class Blocked(val reason: String) : PolicyDecision()
}

data class PolicyContext(
    val optInFlags: Map<String, Boolean>,
    val capabilities: DeviceCapabilities,
    val approvedConfirmationId: String? = null,
    val approvedToolName: String? = null,
)

class SecurityPolicy {
    fun evaluate(
        spec: ToolSpec,
        arguments: Map<String, String>,
        context: PolicyContext,
    ): PolicyDecision {
        spec.requiredCapability?.let { cap ->
            if (!context.capabilities.isAvailable(cap)) {
                return PolicyDecision.Blocked(context.capabilities.unavailableReason(cap))
            }
        }

        spec.optInKey?.let { optInKey ->
            if (context.optInFlags[optInKey] != true) {
                return PolicyDecision.Blocked(
                    "Integration '$optInKey' is currently disabled. Opt in under Tools or Settings to allow '${spec.name}'.",
                )
            }
        }

        val needsConfirm = spec.riskLevel == ToolRiskLevel.CONSEQUENTIAL_CONFIRM ||
            (spec.requiresExplicitConfirmationIf != null && spec.requiresExplicitConfirmationIf.invoke(arguments))

        if (needsConfirm) {
            val isAlreadyApproved = !context.approvedConfirmationId.isNullOrBlank() &&
                context.approvedToolName == spec.name
            if (!isAlreadyApproved) {
                return PolicyDecision.NeedsConfirmation(
                    ConfirmationRequest(
                        toolName = spec.name,
                        title = "Confirm ${spec.displayName}",
                        humanSummary = spec.confirmationSummaryBuilder(arguments),
                        riskLevel = spec.riskLevel,
                        arguments = arguments,
                    ),
                )
            }
        }

        return PolicyDecision.Allowed
    }
}
