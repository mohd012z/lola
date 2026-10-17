package com.msa.lola.cloud

import com.msa.lola.data.ProviderConfig
import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.ProviderHealth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Recheck #5 (Anam screenshot: "ServerFailure: provider error
 * (NetworkOnMainThreadException)"): the "Test connection" button launches on
 * the MAIN thread; the probe must move its own network round-trip off-main so
 * a real device doesn't throw NetworkOnMainThreadException. These tests call
 * probe.test() from a main-thread context (runBlocking on the test thread)
 * and assert the provider's generate() ran on a DIFFERENT thread.
 */
class ProviderProbeTest {

    private class FakeProvider(private val pid: String) : AIProvider {
        override val id: String get() = pid
        override val isLocal = false
        var generateThread: String? = null
        override suspend fun health(): ProviderHealth = ProviderHealth(true, "fake ready")
        override suspend fun generate(
            request: GenerateRequest,
            cancellation: Cancellation,
        ): GenerateResult {
            generateThread = Thread.currentThread().name
            return GenerateResult(text = "pong", provider = pid, local = false)
        }
    }

    private class FakeFactory(private val provider: AIProvider?) : ProviderFactory() {
        override fun create(config: ProviderConfig, token: String): AIProvider? = provider
    }

    @Test
    fun testRunsNetworkOffTheCallingThread() = runBlocking {
        val p = FakeProvider("openai")
        val probe = ProviderProbe(FakeFactory(p))
        val calling = Thread.currentThread().name
        val result = probe.test(
            ProviderConfig("openai", "https://api.openai.com/v1", "gpt-4o-mini", true),
            "sk-test",
        )
        assertTrue("probe must report success", result.startsWith("Reachable + authenticated"))
        assertTrue(
            "generate() must run off the calling (main) thread: calling=$calling actual=${p.generateThread}",
            p.generateThread != calling,
        )
    }

    @Test
    fun testSurfacesProviderFailureHonest() = runBlocking {
        val probe = ProviderProbe(FakeFactory(FailingProvider()))
        val result = probe.test(
            ProviderConfig("openai", "https://api.openai.com/v1", "gpt-4o-mini", true),
            "sk-test",
        )
        assertTrue("failure must be reported as a reachability probe error", result.startsWith("Reachability probe: "))
        assertTrue("underlying message preserved", result.contains("boom"))
    }

    @Test
    fun testNotInjectableWhenFactoryReturnsNull() = runBlocking {
        val probe = ProviderProbe(FakeFactory(null))
        val result = probe.test(
            ProviderConfig("openai", "https://api.openai.com/v1", "gpt-4o-mini", true),
            "sk-test",
        )
        assertEquals("Not injectable (must be enabled, non-blank token, https base URL).", result)
    }

    private class FailingProvider : AIProvider {
        override val id = "openai"
        override val isLocal = false
        override suspend fun health(): ProviderHealth = ProviderHealth(true, "fake ready")
        override suspend fun generate(
            request: GenerateRequest,
            cancellation: Cancellation,
        ): GenerateResult = throw RuntimeException("boom")
    }
}
