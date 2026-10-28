package com.lola.aigentic

/**
 * Pure policy layer for a future hybrid inference adapter.
 *
 * Cloud is never selected without an explicitly enabled provider.
 * A missing or disabled session-bound provider cannot be replaced silently.
 * Local inference is selectable only when a runtime is actually available.
 */
internal object HybridInferencePolicy {
    enum class Mode { OFFLINE, CLOUD, HYBRID }
    enum class Route { LOCAL, CLOUD, UNAVAILABLE }
    data class Decision(val route: Route, val reason: String)

    fun choose(
        mode: Mode,
        localOnly: Boolean,
        localAvailable: Boolean,
        cloudProvider: Provider?,
        cloudConsent: Boolean,
        preferLocal: Boolean = true
    ): Decision {
        if (localOnly || mode == Mode.OFFLINE) {
            return if (localAvailable) Decision(Route.LOCAL, "local-only")
            else Decision(Route.UNAVAILABLE, "local runtime unavailable")
        }
        val cloudAllowed = cloudConsent && cloudProvider?.enabled == true
        if (mode == Mode.CLOUD) {
            return if (cloudAllowed) Decision(Route.CLOUD, "authorized cloud provider")
            else Decision(Route.UNAVAILABLE, "cloud provider not authorized")
        }
        if (preferLocal && localAvailable) return Decision(Route.LOCAL, "local preferred")
        if (cloudAllowed) return Decision(Route.CLOUD, "authorized hybrid cloud")
        if (localAvailable) return Decision(Route.LOCAL, "cloud unavailable; local available")
        return Decision(Route.UNAVAILABLE, "no authorized inference engine")
    }
}
