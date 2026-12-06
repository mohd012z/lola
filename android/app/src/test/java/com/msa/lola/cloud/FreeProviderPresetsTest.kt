package com.msa.lola.cloud

import org.junit.Assert.*
import org.junit.Test

class FreeProviderPresetsTest {
    @Test fun exactPresets() {
        assertEquals(3, FreeProviderPresets.all.size)
        FreeProviderPresets.all.forEach { p ->
            assertTrue(FreeProviderPresets.matches(p.id, p.baseUrl, p.model))
            assertFalse(FreeProviderPresets.matches(p.id, "https://example.org/v1", p.model))
            assertFalse(FreeProviderPresets.matches(p.id, p.baseUrl, "paid-model"))
        }
    }
    @Test fun customProvidersPreserved() {
        assertTrue(FreeProviderPresets.matches("custom", "https://example.org/v1", "model"))
    }
}
