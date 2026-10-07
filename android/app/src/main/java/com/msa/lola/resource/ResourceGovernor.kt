package com.msa.lola.resource

enum class ResourceProfile { ECO, BALANCED, PERFORMANCE, AUTO }
enum class ThermalPressure { NONE, LIGHT, MODERATE, SEVERE, CRITICAL }
enum class MemoryPressure { NORMAL, LOW, CRITICAL }
enum class AppLifecycle { FOREGROUND, BACKGROUND }

data class ResourceSnapshot(
    val availableRamMb: Int,
    val batteryPercent: Int,
    val charging: Boolean,
    val thermal: ThermalPressure,
    val memory: MemoryPressure,
    val networkAvailable: Boolean,
    val lifecycle: AppLifecycle,
)

data class ResourceDecision(
    val allowLocalInference: Boolean,
    val maxThreads: Int,
    val maxContextTokens: Int,
    val maxNewTokens: Int,
    val unloadInactiveModels: Boolean,
    val forceLocalRouting: Boolean,
    val reasons: List<String>,
)

class ResourceGovernor(private val profile: ResourceProfile = ResourceProfile.AUTO) {
    fun decide(snapshot: ResourceSnapshot): ResourceDecision {
        require(snapshot.availableRamMb >= 0)
        require(snapshot.batteryPercent in 0..100)

        val reasons = mutableListOf<String>()
        if (!snapshot.networkAvailable) reasons += "OFFLINE_FORCE_LOCAL"

        if (snapshot.lifecycle == AppLifecycle.BACKGROUND) {
            return ResourceDecision(false, 1, 512, 32, true, !snapshot.networkAvailable,
                reasons + "BACKGROUND_HEAVY_WORK_PAUSED")
        }
        if (snapshot.thermal == ThermalPressure.CRITICAL) {
            return ResourceDecision(false, 1, 512, 32, true, !snapshot.networkAvailable,
                reasons + "CRITICAL_THERMAL_PRESSURE")
        }
        if (snapshot.memory == MemoryPressure.CRITICAL || snapshot.availableRamMb < 256) {
            return ResourceDecision(false, 1, 512, 32, true, !snapshot.networkAvailable,
                reasons + "CRITICAL_MEMORY_PRESSURE")
        }

        val effective = when (profile) {
            ResourceProfile.AUTO -> when {
                snapshot.thermal >= ThermalPressure.SEVERE -> ResourceProfile.ECO
                snapshot.memory == MemoryPressure.LOW -> ResourceProfile.ECO
                !snapshot.charging && snapshot.batteryPercent < 20 -> ResourceProfile.ECO
                snapshot.charging && snapshot.batteryPercent >= 50 &&
                    snapshot.thermal == ThermalPressure.NONE &&
                    snapshot.memory == MemoryPressure.NORMAL -> ResourceProfile.PERFORMANCE
                else -> ResourceProfile.BALANCED
            }
            else -> profile
        }

        val base = when (effective) {
            ResourceProfile.ECO -> Triple(2, 1024, 64)
            ResourceProfile.BALANCED, ResourceProfile.AUTO -> Triple(4, 2048, 128)
            ResourceProfile.PERFORMANCE -> Triple(6, 4096, 256)
        }
        var threads = base.first
        var context = base.second
        var tokens = base.third

        if (snapshot.thermal >= ThermalPressure.MODERATE) {
            threads = minOf(threads, 2)
            tokens = minOf(tokens, 64)
            reasons += "THERMAL_LOAD_REDUCED"
        }
        if (snapshot.memory == MemoryPressure.LOW || snapshot.availableRamMb < 768) {
            context = minOf(context, 1024)
            tokens = minOf(tokens, 64)
            reasons += "MEMORY_LOAD_REDUCED"
        }
        if (!snapshot.charging && snapshot.batteryPercent < 15) {
            threads = minOf(threads, 1)
            tokens = minOf(tokens, 32)
            reasons += "LOW_BATTERY_LOAD_REDUCED"
        }

        return ResourceDecision(
            allowLocalInference = true,
            maxThreads = threads,
            maxContextTokens = context,
            maxNewTokens = tokens,
            unloadInactiveModels = snapshot.memory != MemoryPressure.NORMAL,
            forceLocalRouting = !snapshot.networkAvailable,
            reasons = reasons,
        )
    }
}
