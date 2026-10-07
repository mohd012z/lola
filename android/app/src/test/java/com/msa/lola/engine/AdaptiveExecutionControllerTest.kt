package com.msa.lola.engine

import com.msa.lola.resource.*
import org.junit.Assert.assertEquals
import org.junit.Test

class AdaptiveExecutionControllerTest {
    private val controller = AdaptiveExecutionController()
    private fun snapshot(network:Boolean=true, thermal:ThermalPressure=ThermalPressure.NONE)=
        ResourceSnapshot(2048,80,false,thermal,MemoryPressure.NORMAL,network,AppLifecycle.FOREGROUND)
    private fun decision(allow:Boolean=true)=
        ResourceDecision(allow,4,2048,128,false,false,emptyList())

    @Test fun offline_mode_never_uses_cloud() {
        val p=controller.plan(UserExecutionMode.OFFLINE,snapshot(),decision(),NetworkQuality(true,false,10000))
        assertEquals(ExecutionRoute.LOCAL,p.route)
        assertEquals(RoutingMode.LOCAL_ONLY,p.routingMode)
    }
    @Test fun unvalidated_network_never_uses_cloud() {
        val p=controller.plan(UserExecutionMode.AUTO,snapshot(),decision(),NetworkQuality(false,false,10000))
        assertEquals(ExecutionRoute.LOCAL,p.route)
        assertEquals("NO_VALIDATED_NETWORK",p.reason)
    }
    @Test fun severe_thermal_pressure_prefers_cloud() {
        val p=controller.plan(UserExecutionMode.AUTO,snapshot(thermal=ThermalPressure.SEVERE),decision(),NetworkQuality(true,false,10000))
        assertEquals(ExecutionRoute.CLOUD,p.route)
    }
    @Test fun deep_mode_uses_hybrid_when_resources_and_network_allow() {
        val p=controller.plan(UserExecutionMode.DEEP,snapshot(),decision(),NetworkQuality(true,false,10000))
        assertEquals(ExecutionRoute.HYBRID,p.route)
        assertEquals(RoutingMode.HYBRID,p.routingMode)
    }
    @Test fun slow_metered_network_stays_local() {
        val p=controller.plan(UserExecutionMode.AUTO,snapshot(),decision(),NetworkQuality(true,true,512))
        assertEquals(ExecutionRoute.LOCAL,p.route)
        assertEquals(RoutingMode.LOCAL_ONLY,p.routingMode)
    }
}
