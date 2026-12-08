package com.lola.aigentic
import org.junit.Test
import org.junit.Assert.*
class AgentRoutingPolicyTest {
    @Test fun exhaustiveRouting() {
        var n = 0
        for (offline in listOf(false,true)) for (agent in listOf(false,true))
            for (work in listOf(false,true)) for (provider in listOf(false,true))
                for (model in listOf(false,true)) {
                    val effective = AgentRoutingPolicy.allowProvider(offline,agent,work) && provider
                    val local = AgentRoutingPolicy.localRoute(offline,work,effective,model)
                    assertTrue(!effective || (!offline && !agent && !work))
                    assertTrue(!effective || !local)
                    assertTrue(!offline || local)
                    assertTrue(!work || local)
                    assertTrue(!agent || !effective)
                    assertTrue(!agent || !model || local)
                    n++
                }
        assertEquals(32,n)
    }
}
