package com.msa.lola.resource

import org.junit.Assert.*
import org.junit.Test

class ResourceGovernorTest {
    private fun normal(
        ram: Int = 2048,
        battery: Int = 80,
        charging: Boolean = false,
        thermal: ThermalPressure = ThermalPressure.NONE,
        memory: MemoryPressure = MemoryPressure.NORMAL,
        network: Boolean = true,
        lifecycle: AppLifecycle = AppLifecycle.FOREGROUND,
    ) = ResourceSnapshot(ram, battery, charging, thermal, memory, network, lifecycle)

    @Test fun criticalThermalPausesLocalInference() {
        val d = ResourceGovernor().decide(normal(thermal = ThermalPressure.CRITICAL))
        assertFalse(d.allowLocalInference)
        assertTrue(d.unloadInactiveModels)
        assertTrue(d.reasons.contains("CRITICAL_THERMAL_PRESSURE"))
    }

    @Test fun backgroundPausesHeavyInference() {
        val d = ResourceGovernor().decide(normal(lifecycle = AppLifecycle.BACKGROUND))
        assertFalse(d.allowLocalInference)
        assertTrue(d.reasons.contains("BACKGROUND_HEAVY_WORK_PAUSED"))
    }

    @Test fun offlineForcesLocalRouting() {
        val d = ResourceGovernor().decide(normal(network = false))
        assertTrue(d.forceLocalRouting)
        assertTrue(d.reasons.contains("OFFLINE_FORCE_LOCAL"))
    }

    @Test fun autoReducesLoadUnderPressure() {
        val d = ResourceGovernor().decide(normal(ram = 512, battery = 10, thermal = ThermalPressure.MODERATE, memory = MemoryPressure.LOW))
        assertTrue(d.allowLocalInference)
        assertTrue(d.maxThreads <= 2)
        assertTrue(d.maxContextTokens <= 1024)
        assertTrue(d.maxNewTokens <= 64)
    }

    @Test fun autoAllowsPerformanceOnlyInHealthyChargingState() {
        val d = ResourceGovernor().decide(normal(ram = 4096, battery = 80, charging = true))
        assertEquals(6, d.maxThreads)
        assertEquals(4096, d.maxContextTokens)
        assertEquals(256, d.maxNewTokens)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidBatteryState() {
        ResourceGovernor().decide(normal(battery = 101))
    }
}
