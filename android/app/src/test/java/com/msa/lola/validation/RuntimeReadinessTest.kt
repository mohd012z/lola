package com.msa.lola.validation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeReadinessTest {
    @Test fun apkBuildAloneIsNeverRuntimeGreen() {
        val result = RuntimeReadinessGate.evaluate(RuntimeProof(apkBuilt = true))
        assertEquals(ReadinessState.YELLOW, result.state)
        assertTrue(result.blockers.contains("APP_INSTALL_NOT_PROVEN"))
        assertTrue(result.blockers.contains("OFFLINE_INFERENCE_NOT_PROVEN"))
    }

    @Test fun missingNativeLlamaBlocksRuntimeGreen() {
        val result = RuntimeReadinessGate.evaluate(
            RuntimeProof(
                apkBuilt = true, appInstalled = true, appLaunched = true,
                ggufModelLoaded = true, offlineInferencePassed = true,
                resourceGovernorPassed = true, externalProviderPassed = true,
                failoverPassed = true, hybridValidationPassed = true,
                lifecycleRelaunchPassed = true,
            )
        )
        assertEquals(ReadinessState.YELLOW, result.state)
        assertEquals(listOf("NATIVE_LLAMA_NOT_PACKAGED"), result.blockers)
    }

    @Test fun allRuntimeProofsAreRequiredForGreen() {
        val result = RuntimeReadinessGate.evaluate(
            RuntimeProof(
                apkBuilt = true, appInstalled = true, appLaunched = true,
                nativeLlamaPackaged = true, ggufModelLoaded = true,
                offlineInferencePassed = true, resourceGovernorPassed = true,
                externalProviderPassed = true, failoverPassed = true,
                hybridValidationPassed = true, lifecycleRelaunchPassed = true,
            )
        )
        assertEquals(ReadinessState.GREEN, result.state)
        assertTrue(result.blockers.isEmpty())
    }
}
