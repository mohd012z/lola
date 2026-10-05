package ai.lola.provider

enum class ProviderKind { LOCAL, EXTERNAL }
enum class RoutingMode { LOCAL_ONLY, AUTO, HYBRID, EXTERNAL_ONLY }
enum class RouteOutcome { SELECTED, UNAVAILABLE }

data class ProviderDescriptor(
    val id: String,
    val kind: ProviderKind,
    val healthy: Boolean,
    val capable: Boolean,
)

data class RoutingRequest(
    val mode: RoutingMode,
    val networkAvailable: Boolean,
    val externalEnabled: Boolean,
)

data class RouteDecision(
    val outcome: RouteOutcome,
    val providerId: String? = null,
    val external: Boolean = false,
    val reason: String,
)

class ProviderRouter {
    fun route(request: RoutingRequest, providers: List<ProviderDescriptor>): RouteDecision {
        val local = providers.firstOrNull {
            it.kind == ProviderKind.LOCAL && it.healthy && it.capable
        }
        val external = providers.firstOrNull {
            it.kind == ProviderKind.EXTERNAL && it.healthy && it.capable
        }

        if (request.mode == RoutingMode.LOCAL_ONLY || !request.networkAvailable) {
            return local?.selected("local policy")
                ?: unavailable(if (!request.networkAvailable) "offline and no local provider" else "local provider unavailable")
        }

        if (request.mode == RoutingMode.EXTERNAL_ONLY) {
            if (!request.externalEnabled) return unavailable("external routing disabled")
            return external?.selected("explicit external policy") ?: unavailable("external provider unavailable")
        }

        // AUTO and HYBRID are local-first. HYBRID may add specialist fan-out later,
        // but the first authoritative route remains LOLA/local when it is capable.
        if (local != null) return local.selected("healthy capable local provider preferred")

        if (!request.externalEnabled) return unavailable("external routing disabled")
        return external?.selected("local unavailable; external escalation enabled")
            ?: unavailable("no capable provider")
    }

    private fun ProviderDescriptor.selected(reason: String) = RouteDecision(
        outcome = RouteOutcome.SELECTED,
        providerId = id,
        external = kind == ProviderKind.EXTERNAL,
        reason = reason,
    )

    private fun unavailable(reason: String) = RouteDecision(
        outcome = RouteOutcome.UNAVAILABLE,
        providerId = null,
        external = false,
        reason = reason,
    )
}
