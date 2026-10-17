package com.lola.aigentic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ProviderEditPolicyTest {
    private fun original() = Provider(
        id = "existing-provider",
        name = "OpenAI",
        baseUrl = "https://api.openai.com",
        apiKey = "sk-original-secret",
        model = "gpt-40-mini",
        enabled = true,
        format = "openai",
    )

    @Test
    fun `editing model with blank key retains existing secret and identity`() {
        val previous = original()
        val edited = ProviderEditPolicy.merge(
            previous,
            previous.copy(id = "should-not-change", model = "gpt-4o-mini", apiKey = ""),
        )
        assertEquals(previous.id, edited.id)
        assertEquals(previous.apiKey, edited.apiKey)
        assertEquals("gpt-4o-mini", edited.model)
        assertTrue(edited.enabled)
    }

    @Test
    fun `editing key explicitly replaces secret and selected format is stored`() {
        val previous = original()
        val edited = ProviderEditPolicy.merge(
            previous,
            previous.copy(apiKey = "sk-replacement", format = "huggingface"),
        )
        assertEquals("sk-replacement", edited.apiKey)
        assertEquals("huggingface", edited.format)
    }

    @Test
    fun `blank format on edit preserves provider type`() {
        val previous = original().copy(format = "github")
        val edited = ProviderEditPolicy.merge(previous, previous.copy(format = "", apiKey = ""))
        assertEquals("github", edited.format)
        assertEquals(previous.apiKey, edited.apiKey)
    }

    @Test
    fun `new local server allows blank key and defaults to openai format`() {
        val newProvider = original().copy(id = "local", apiKey = "", format = "")
        val prepared = ProviderEditPolicy.merge(null, newProvider)
        assertEquals("local", prepared.id)
        assertEquals("", prepared.apiKey)
        assertEquals("openai", prepared.format)
    }

    @Test
    fun `editing a disabled provider preserves disabled state`() {
        val previous = original().copy(enabled = false)
        val edited = ProviderEditPolicy.merge(previous, previous.copy(apiKey = "", model = "new-model"))
        assertFalse(edited.enabled)
        assertEquals("new-model", edited.model)
    }

    @Test
    fun `provider edit survives store reload without dropping key`() {
        val root = Files.createTempDirectory("lola-provider-edit-test").toFile()
        try {
            val store = ProviderStore(root)
            val previous = store.save(original())
            val updated = ProviderEditPolicy.merge(
                previous,
                previous.copy(apiKey = "", model = "gpt-4o-mini"),
            )
            store.save(updated)
            val reloaded = ProviderStore(root).get(previous.id)
            assertEquals("sk-original-secret", reloaded?.apiKey)
            assertEquals("gpt-4o-mini", reloaded?.model)
            assertEquals("openai", reloaded?.format)
            assertEquals(previous.id, reloaded?.id)
        } finally {
            root.deleteRecursively()
        }
    }
    @Test
    fun `disabled provider stays inactive and retains the secret after reload`() {
        val root = Files.createTempDirectory("lola-provider-disable-test").toFile()
        try {
            val store = ProviderStore(root)
            val existing = original()
            store.save(existing)
            assertEquals(existing.id, store.active?.id)
            store.save(existing.copy(enabled = false))
            val after = ProviderStore(root)
            assertEquals(null, after.active)
            assertEquals(existing.apiKey, after.get(existing.id)?.apiKey)
            assertFalse(after.get(existing.id)?.enabled ?: true)
            after.save(existing.copy(enabled = true))
            assertEquals(existing.id, ProviderStore(root).active?.id)
        } finally {
            root.deleteRecursively()
        }
    }

}
