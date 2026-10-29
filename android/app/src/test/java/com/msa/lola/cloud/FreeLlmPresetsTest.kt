package com.msa.lola.cloud

import org.junit.Assert.*
import org.junit.Test

/**
 * P49 — free-tier preset table (freellmapi study 2026-10-28). The presets are
 * the ONE-TAP prefills for the settings screen (Minda pattern) and the seed
 * for in-app quota pacing. These are DATA invariants: the base URLs must be
 * HTTPS + the documented free endpoints, the model ids must be the catalog's
 * verified free models, and [FreeLlmPresets.quotaFor] must resolve a pacing
 * pair for every non-Minda preset (so a saved free tier is paced, not just
 * firehosed at the server).
 */
class FreeLlmPresetsTest {

    @Test fun everyPresetIsHttpsAndWellFormed() {
        FreeLlmPresets.ALL.forEach { p ->
            assertTrue("base URL must be https ($p)", p.baseUrl.startsWith("https://"))
            assertNotNull(p.baseUrl.trim('/').takeIf { it.isNotEmpty() })
            assertTrue("model must not be blank ($p)", p.model.isNotBlank())
            assertTrue("rpm must be positive ($p)", p.rpm > 0)
            assertTrue("tpm must be positive ($p)", p.tpm > 0)
            assertTrue("id must be blank-free ($p)", p.id.isNotBlank())
        }
    }

    @Test fun knownFreeEndpointsArePinned() {
        // The catalog (open-free-llm-api/awesome-freellm-apis) verified 2026-10-28.
        val byId = FreeLlmPresets.ALL.associateBy { it.id }
        assertEquals("https://api.groq.com/openai/v1", byId["groq"]?.baseUrl)
        assertEquals("https://api.cerebras.ai/v1", byId["cerebras"]?.baseUrl)
        assertEquals("https://api.mistral.ai/v1", byId["mistral"]?.baseUrl)
        assertEquals("https://openrouter.ai/api/v1", byId["openrouter"]?.baseUrl)
        assertEquals("https://integrate.api.nvidia.com/v1", byId["nvidia_nim"]?.baseUrl)
    }

    @Test fun mindaPresetMatchesDefaults() {
        val minda = FreeLlmPresets.MINDA
        assertEquals(MindaProviderDefaults.ID, minda.id)
        assertEquals(MindaProviderDefaults.BASE_URL, minda.baseUrl)
        assertEquals(MindaProviderDefaults.MODEL, minda.model)
        // The team endpoint is primary and NOT a free-tier preset to pace.
        assertTrue(minda.rpm > 0)
    }

    @Test fun openRouterFreeModelCarriesFreeSuffix() {
        // OpenRouter free models carry the `:free` tag — a paid id would bill.
        val or = FreeLlmPresets.ALL.first { it.id == "openrouter" }
        assertTrue("expected a :free OpenRouter model, got ${or.model}", or.model.endsWith(":free"))
    }

    @Test fun quotaForResolvesEveryNonMindaPreset() {
        FreeLlmPresets.ALL.filter { it.id != MindaProviderDefaults.ID }.forEach { p ->
            val q = FreeLlmPresets.quotaFor(p.id)
            assertNotNull("no pacing for free tier ${p.id}", q)
            assertEquals(p.rpm, q!!.first)
            assertEquals(p.tpm, q.second)
        }
    }

    @Test fun quotaForIsNullForUnknownId() {
        assertNull(FreeLlmPresets.quotaFor("not-a-preset"))
    }
}
