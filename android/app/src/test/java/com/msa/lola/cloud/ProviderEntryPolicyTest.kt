package com.msa.lola.cloud
import org.junit.Assert.*
import org.junit.Test
class ProviderEntryPolicyTest {
    @Test fun rejectsLegacyProviderAndInsecureUrl() {
        assertFalse(ProviderEntryPolicy.allowed(" Minda ", "https://example.org/v1"))
        assertFalse(ProviderEntryPolicy.allowed("custom", "https://minda.cyberaman.my/v1"))
        assertFalse(ProviderEntryPolicy.allowed("custom", "http://example.org/v1"))
        assertFalse(ProviderEntryPolicy.allowed("custom", "https://user@example.org/v1"))
        assertTrue(ProviderEntryPolicy.allowed("custom", "https://example.org/v1"))
    }
}
