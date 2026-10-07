package com.msa.lola.engine

import com.msa.lola.resource.ResourceDecision
import com.msa.lola.resource.ResourceSnapshot
import com.msa.lola.resource.ThermalPressure

enum class UserExecutionMode { AUTO, OFFLINE, DEEP }
enum class ExecutionRoute { LOCAL, CLOUD, HYBRID }

data class NetworkQuality(
    val validated: Boolean,
    val metered: Boolean,
    val downstreamKbps: Int = 0,
)

data class ExecutionPlan(
    val route: ExecutionRoute,
    val routingMode: RoutingMode,
    val reason: String,
    val contextBudget: Int,
)

class AdaptiveExecutionController {
    fun plan(
        mode: UserExecutionMode,
        snapshot: ResourceSnapshot,
        resources: ResourceDecision,
        network: NetworkQuality,
        complex: Boolean = false,
    ): ExecutionPlan {
        val cloudReady = snapshot.networkAvailable && network.validated
        if (mode == UserExecutionMode.OFFLINE || !cloudReady) {
            return ExecutionPlan(ExecutionRoute.LOCAL, RoutingMode.LOCAL_ONLY,
                if (mode == UserExecutionMode.OFFLINE) "USER_OFFLINE" else "NO_VALIDATED_NETWORK",
                resources.maxContextTokens)
        }
        if (!resources.allowLocalInference ||
            snapshot.thermal >= ThermalPressure.SEVERE) {
            return ExecutionPlan(ExecutionRoute.CLOUD, RoutingMode.AUTO,
                "DEVICE_PRESSURE_PREFERS_CLOUD", resources.maxContextTokens)
        }
        if (mode == UserExecutionMode.DEEP || complex) {
            return ExecutionPlan(ExecutionRoute.HYBRID, RoutingMode.HYBRID,
                if (mode == UserExecutionMode.DEEP) "USER_DEEP" else "COMPLEX_REQUEST",
                resources.maxContextTokens)
        }
        if (network.metered && network.downstreamKbps in 1 until 2_000) {
            return ExecutionPlan(ExecutionRoute.LOCAL, RoutingMode.LOCAL_ONLY,
                "METERED_LOW_BANDWIDTH", resources.maxContextTokens)
        }
        return ExecutionPlan(ExecutionRoute.LOCAL, RoutingMode.AUTO,
            "LOCAL_FIRST", resources.maxContextTokens)
    }
}
