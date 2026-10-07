package com.msa.lola.validation

enum class ReadinessState { GREEN, YELLOW, RED }

data class RuntimeProof(
    val apkBuilt: Boolean = false,
    val appInstalled: Boolean = false,
    val appLaunched: Boolean = false,
    val nativeLlamaPackaged: Boolean = false,
    val ggufModelLoaded: Boolean = false,
    val offlineInferencePassed: Boolean = false,
    val resourceGovernorPassed: Boolean = false,
    val externalProviderPassed: Boolean = false,
    val failoverPassed: Boolean = false,
    val hybridValidationPassed: Boolean = false,
    val lifecycleRelaunchPassed: Boolean = false,
)

data class RuntimeReadiness(
    val state: ReadinessState,
    val blockers: List<String>,
)

object RuntimeReadinessGate {
    fun evaluate(proof: RuntimeProof): RuntimeReadiness {
        val blockers = buildList {
            if (!proof.apkBuilt) add("APK_BUILD_NOT_PROVEN")
            if (!proof.appInstalled) add("APP_INSTALL_NOT_PROVEN")
            if (!proof.appLaunched) add("APP_LAUNCH_NOT_PROVEN")
            if (!proof.nativeLlamaPackaged) add("NATIVE_LLAMA_NOT_PACKAGED")
            if (!proof.ggufModelLoaded) add("GGUF_LOAD_NOT_PROVEN")
            if (!proof.offlineInferencePassed) add("OFFLINE_INFERENCE_NOT_PROVEN")
            if (!proof.resourceGovernorPassed) add("RESOURCE_GOVERNOR_RUNTIME_NOT_PROVEN")
            if (!proof.externalProviderPassed) add("EXTERNAL_PROVIDER_RUNTIME_NOT_PROVEN")
            if (!proof.failoverPassed) add("FAILOVER_NOT_PROVEN")
            if (!proof.hybridValidationPassed) add("HYBRID_VALIDATION_NOT_PROVEN")
            if (!proof.lifecycleRelaunchPassed) add("LIFECYCLE_RELAUNCH_NOT_PROVEN")
        }
        val state = when {
            blockers.isEmpty() -> ReadinessState.GREEN
            proof.apkBuilt -> ReadinessState.YELLOW
            else -> ReadinessState.RED
        }
        return RuntimeReadiness(state, blockers)
    }
}
