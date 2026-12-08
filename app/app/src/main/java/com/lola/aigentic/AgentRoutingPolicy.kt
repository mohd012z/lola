package com.lola.aigentic

/** A user-enabled cloud provider is not permission to send local work or agent observations. */
object AgentRoutingPolicy {
    fun allowProvider(offline: Boolean, agent: Boolean, workBound: Boolean): Boolean =
        !offline && !agent && !workBound

    fun localRoute(offline: Boolean, workBound: Boolean, providerAvailable: Boolean, modelSelected: Boolean): Boolean =
        offline || workBound || (!providerAvailable && modelSelected)
}
