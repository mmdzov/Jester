package dev.jester.agent

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Your own OpenAI-compatible provider: its name, its id, where its key lives, and which addresses are allowed. */
class CustomProvidersTest {
    @Test fun namesBecomeIdsAndKeyNames() {
        assertEquals("custom-token-harbor", CustomProviders.newId("  Token   Harbor ", emptySet()))
        assertEquals("JESTER_TOKEN_HARBOR_API_KEY", CustomProviders.keyEnv("custom-token-harbor"))
        assertEquals("custom-my-server-2", CustomProviders.newId("My Server 2!", emptySet()))
        assertEquals("Token Harbor", CustomProviders.cleanName("  Token\n  Harbor  "))
        assertFailsWith<IllegalArgumentException> { CustomProviders.newId("   ", emptySet()) }
        assertFailsWith<IllegalArgumentException> { CustomProviders.newId("Token Harbor", setOf("custom-token-harbor")) }
    }

    @Test fun aNameWithoutLatinLettersStillGetsAnId() {
        val one = CustomProviders.newId("توکن هاربر", emptySet())
        val other = CustomProviders.newId("سرور من", emptySet())
        assertTrue(CustomProviders.isCustom(one), one)
        assertEquals(one, CustomProviders.newId("توکن هاربر", emptySet()))   // the same name, the same id
        assertFalse(one == other, "$one vs $other")
        assertTrue(CustomProviders.keyEnv(one).matches(Regex("JESTER_[A-Z0-9_]+_API_KEY")), CustomProviders.keyEnv(one))
    }

    @Test fun addressesAreTidiedAndChecked() {
        assertEquals("https://api.example.com/v1", CustomProviders.checkUrl(" https://api.example.com/v1/ "))
        assertEquals("https://api.example.com/v1", CustomProviders.checkUrl("https://api.example.com/v1/chat/completions"))
        assertEquals("https://api.example.com/v1", CustomProviders.checkUrl("https://api.example.com/v1/chat/completions/"))
        assertEquals("https://api.example.com:8443/v1", CustomProviders.checkUrl("HTTPS://API.Example.com:8443/v1"))
        for (bad in listOf("", "api.example.com/v1", "ftp://api.example.com/v1", "https:///v1",
            "https://user:pass@api.example.com/v1", "https://api.example.com/v1?key=1", "https://api.example.com/v1#x",
            "https://api.example.com:99999/v1", "https://api example.com/v1",
            "https://evil.example/\${OPENROUTER_API_KEY}/v1", "https://api.example.com/v1/\$x"))
            assertFailsWith<IllegalArgumentException>(bad) { CustomProviders.checkUrl(bad) }
    }

    @Test fun plainHttpOnlyWhereTheKeyStaysHome() {
        for (ok in listOf("http://localhost:11434/v1", "http://127.0.0.1:8080/v1", "http://192.168.1.20:11434/v1",
            "http://10.0.0.5/v1", "http://172.16.0.5/v1", "http://172.31.255.1/v1", "http://myserver:11434/v1",
            "http://server.local:11434/v1", "http://[::1]:8080/v1", "http://[fd00::5]/v1", "http://[fe80::5]/v1"))
            assertEquals(ok, CustomProviders.checkUrl(ok), ok)
        for (bad in listOf("http://api.example.com/v1", "http://8.8.8.8/v1", "http://172.32.0.5/v1",
            "http://[2606:4700::6810:85e5]/v1"))
            assertFailsWith<IllegalArgumentException>(bad) { CustomProviders.checkUrl(bad) }
    }

    @Test fun whatIsStoredAndWhatTheAgentSees() {
        val withKey = CustomProvider("custom-token-harbor", "Token Harbor", "https://api.example.com/v1", hasKey = true)
        assertEquals(mapOf("label" to "Token Harbor", "kind" to "openai", "base_url" to "https://api.example.com/v1",
            "key_env" to "JESTER_TOKEN_HARBOR_API_KEY"), withKey.configMap())
        assertEquals(withKey, CustomProvider.fromMap(withKey.toMap()))
        assertFalse(withKey.toMap().values.any { it.toString().contains("secret") })

        val keyless = withKey.copy(hasKey = false)
        assertEquals(setOf("label", "kind", "base_url"), keyless.configMap().keys)   // no key_env: none is asked for
        assertEquals(keyless, CustomProvider.fromMap(keyless.toMap()))

        assertNull(CustomProvider.fromMap(mapOf("id" to "openrouter", "label" to "X", "base_url" to "https://x.example/v1")))
        assertNull(CustomProvider.fromMap(mapOf("id" to "custom-x", "label" to "X", "base_url" to "http://api.example.com/v1")))
        assertNull(CustomProvider.fromMap(emptyMap()))
    }

    @Test fun labelsAreShownNotIds() {
        val p = mapOf("label" to "Token Harbor", "kind" to "openai", "base_url" to "https://api.example.com/v1")
        assertEquals("Token Harbor", KeyCheck.name("custom-token-harbor", p))
        assertEquals("Token Harbor", KeyCheck.name("custom-token-harbor"))   // even before its entry is at hand
        assertEquals("OpenRouter", KeyCheck.name("openrouter", p))
    }
}
