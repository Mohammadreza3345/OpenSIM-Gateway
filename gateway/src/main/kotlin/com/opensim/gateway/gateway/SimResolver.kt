package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.models.SimInfo
import kotlinx.serialization.json.JsonObject

/**
 * Which SIM a request should use.
 *
 * `{"sim":{"subscription_id":3}}` or `{"sim":{"slot":1}}`. A requested SIM that
 * is not present is an explicit 409 `sim_unavailable` — never a silent fallback
 * to another SIM, because that would send a message from the wrong number.
 */
data class ResolvedSim(val value: Int?, val error: ApiError? = null)

object SimResolver {

    fun resolve(json: JsonObject, sims: List<SimInfo>): ResolvedSim {
        val sim = json.obj("sim") ?: return ResolvedSim(null)
        val subscriptionId = sim.int("subscription_id")
        if (subscriptionId != null) {
            val exists = sims.any { it.subscriptionId == subscriptionId }
            return if (exists) {
                ResolvedSim(subscriptionId)
            } else {
                ResolvedSim(
                    null,
                    ApiError(
                        code = "sim_unavailable",
                        message = "The requested SIM is not active.",
                        httpStatus = 409,
                    ),
                )
            }
        }
        val slot = sim.int("slot") ?: return ResolvedSim(null)
        val match = sims.firstOrNull { it.slotIndex == slot }
            ?: return ResolvedSim(
                null,
                ApiError(
                    code = "sim_unavailable",
                    message = "No SIM is present in slot $slot.",
                    httpStatus = 409,
                ),
            )
        return ResolvedSim(match.subscriptionId)
    }

    /** The default SIM for SMS, mirroring what the platform would choose. */
    fun defaultForSms(sims: List<SimInfo>): SimInfo? =
        sims.firstOrNull { it.isDefaultForSms } ?: sims.firstOrNull()
}
