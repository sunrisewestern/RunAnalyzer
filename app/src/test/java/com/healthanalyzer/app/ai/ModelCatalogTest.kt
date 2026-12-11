package com.healthanalyzer.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogTest {
    private fun provider(protocol: Protocol, url: String, model: String = "", key: String = "") =
        AiProviderEntity(id = 7, name = "P", protocol = protocol, baseUrl = url, encryptedKey = key, model = model)

    @Test
    fun builtIn_hasProviderModel_overrides_andPresetDefault_withoutDuplicates() {
        val gemini = provider(Protocol.GEMINI, "https://generativelanguage.googleapis.com/", model = "gemini-2.5-pro")
        assertEquals(
            listOf("gemini-2.5-pro", "gemini-x", "gemini-2.5-flash"),
            ModelCatalog.builtIn(gemini, listOf(" gemini-x ", "gemini-2.5-pro", "")),
        )
    }

    @Test
    fun builtIn_isEmpty_forUnknownServerWithoutModel() {
        assertTrue(ModelCatalog.builtIn(provider(Protocol.OPENAI, "https://example.test/v1")).isEmpty())
    }

    @Test
    fun missingKey_onlyWhenTheProviderNeedsOne() {
        assertTrue(ModelCatalog.missingKey(provider(Protocol.OPENAI, "https://api.openai.com/v1")))
        assertFalse(ModelCatalog.missingKey(provider(Protocol.OPENAI, "https://api.openai.com/v1", key = "enc")))
        // LAN servers and unknown OpenAI-compatible servers are tried without a key.
        assertFalse(ModelCatalog.missingKey(provider(Protocol.OPENAI, "http://192.168.1.10:11434/v1")))
        assertFalse(ModelCatalog.missingKey(provider(Protocol.OPENAI, "https://my-server.test/v1")))
        assertTrue(ModelCatalog.missingKey(provider(Protocol.ANTHROPIC, "https://proxy.test")))
        assertFalse(ModelCatalog.missingKey(provider(Protocol.CHATGPT, CodexAuth.BASE_URL)))
    }

    @Test
    fun presetFor_matchesProtocolAndUrl() {
        assertEquals("DeepSeek", ModelCatalog.presetFor(provider(Protocol.OPENAI, "https://api.deepseek.com/v1/"))?.name)
        assertNull(ModelCatalog.presetFor(provider(Protocol.GEMINI, "https://api.deepseek.com/v1")))
    }

    @Test
    fun encodeDecode_roundTrips_andDropsBlanksAndDuplicates() {
        val list = listOf("a", "b/c", "d:1")
        assertEquals(list, ModelCatalog.decode(ModelCatalog.encode(list)))
        assertEquals(listOf("a", "b"), ModelCatalog.decode("a\n\n b \na\n"))
        assertTrue(ModelCatalog.decode(null).isEmpty())
    }

    @Test
    fun origin_changesWithUrlOrProtocol_notTrailingSlash() {
        val a = provider(Protocol.OPENAI, "https://x.test/v1")
        assertEquals(ModelCatalog.origin(a), ModelCatalog.origin(a.copy(baseUrl = "https://x.test/v1/")))
        assertNotEquals(ModelCatalog.origin(a), ModelCatalog.origin(a.copy(baseUrl = "https://y.test/v1")))
        assertNotEquals(ModelCatalog.origin(a), ModelCatalog.origin(a.copy(protocol = Protocol.ANTHROPIC)))
    }
}
