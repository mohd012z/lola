package com.msa.lola.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ProviderConfigRepositoryTest {
    private fun repo(): ProviderConfigRepository {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        return ProviderConfigRepository(ctx)
    }

    @Test fun saveThenGet_roundTrip() = runBlocking {
        val r = repo()
        r.save(ProviderConfig("openai", "https://api.openai.com/v1", "gpt-4o-mini", enabled = true))
        val got = r.get("openai")
        assertNotNull(got)
        assertEquals("https://api.openai.com/v1", got!!.baseUrl)
        assertEquals("gpt-4o-mini", got.model)
        assertTrue(got.enabled)
        r.remove("openai")
    }

    @Test fun enabledConfigs_filtersDisabled() = runBlocking {
        val r = repo()
        r.save(ProviderConfig("on", "https://a.example/v1", "m1", enabled = true))
        r.save(ProviderConfig("off", "https://b.example/v1", "m2", enabled = false))
        val enabled = r.enabledConfigs()
        assertEquals(1, enabled.size)
        assertEquals("on", enabled[0].id)
        // Self-clean: the DataStore is process-shared across test methods.
        r.remove("on"); r.remove("off")
    }

    @Test fun remove_clearsConfig() = runBlocking {
        val r = repo()
        r.save(ProviderConfig("openai", "https://api.openai.com/v1", "gpt-4o-mini", enabled = true))
        r.remove("openai")
        assertNull(r.get("openai"))
        assertTrue(r.ids.first().isEmpty())
    }

    @Test fun priority_roundTripsAndOrdersEnabledConfigs() = runBlocking {
        val r = repo()
        val ids = listOf("openai", "groq", "minda", "zz")
        // Save in NON-priority order (alphabetical-ish): the order must come
        // from the explicit priority, not the insertion/store order.
        r.save(ProviderConfig("openai", "https://api.openai.com/v1", "gpt-4o-mini", enabled = true, priority = 2))
        r.save(ProviderConfig("groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", enabled = true, priority = 3))
        r.save(ProviderConfig("minda", "https://minda.cyberaman.my/v1", "llm_model_fp8", enabled = true, priority = 1))
        val enabled = r.enabledConfigs()
        assertEquals(listOf("minda", "openai", "groq"), enabled.map { it.id })
        // Round-trip: the priority is persisted, not lost.
        assertEquals(2, r.get("openai")!!.priority)
        // Default (no explicit priority) sorts AFTER prioritized ones.
        r.save(ProviderConfig("zz", "https://zz.example/v1", "m", enabled = true))
        assertEquals(listOf("minda", "openai", "groq", "zz"), r.enabledConfigs().map { it.id })
        assertEquals(100, r.get("zz")!!.priority)
        // Self-clean: the DataStore is process-shared across test methods
        // (Robolectric) — a leftover provider leaks into sibling tests.
        ids.forEach { r.remove(it) }
        assertTrue(r.ids.first().isEmpty())
    }

    @Test fun priority_removedOnDelete() = runBlocking {
        val r = repo()
        r.save(ProviderConfig("openai", "https://api.openai.com/v1", "gpt-4o-mini", enabled = true, priority = 1))
        r.remove("openai")
        assertNull(r.get("openai"))
    }

    @Test fun token_isNeverStoredInDataStore() = runBlocking {
        // The two-store split invariant: ProviderConfig carries NO token field,
        // and no provider.* key may hold an api key. We write a config and assert
        // the persisted DataStore blob contains the base URL/model but no "apiKey".
        val r = repo()
        r.save(ProviderConfig("openai", "https://api.openai.com/v1", "gpt-4o-mini", enabled = true))
        // Read the raw DataStore file directly (proves token is not smuggled in).
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dsFile = File(ctx.filesDir, "datastore/provider_config.preferences_pb")
        if (dsFile.exists()) {
            val raw = dsFile.readText(Charsets.ISO_8859_1)
            assertTrue("base URL is persisted", raw.contains("https://api.openai.com/v1"))
            assertTrue("model is persisted", raw.contains("gpt-4o-mini"))
            assertTrue("token/apiKey must NOT be in DataStore", !raw.contains("apiKey") && !raw.contains("api_key"))
        }
        // And the type itself has no token member.
        val fields = ProviderConfig::class.java.declaredFields.map { it.name }
        assertTrue("ProviderConfig must not declare a token/apiKey field",
            fields.none { it.equals("apiKey", true) || it.equals("token", true) })
        r.remove("openai")
    }
}