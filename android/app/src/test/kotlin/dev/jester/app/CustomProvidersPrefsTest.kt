package dev.jester.app

import dev.jester.agent.CatList
import dev.jester.agent.CatModel
import dev.jester.agent.Slots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A provider you added yourself, on the phone: stored, reaching the agent, and forgotten cleanly. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1500dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CustomProvidersPrefsTest {
    companion object { @JvmStatic @org.junit.BeforeClass fun keystore() = FakeKeyStore.install() }

    private val app get() = RuntimeEnvironment.getApplication() as JesterApp

    @Test fun yourOwnProviderReachesTheAgentAndRemovalCleansEveryReference() {
        val prefs = app.prefs
        val keys = app.keys
        val provider = prefs.addCustomProvider("Token Harbor", "https://api.example.com/v1/", "fake-key-1234", keys)
        assertEquals("custom-token-harbor", provider.id)
        assertEquals("https://api.example.com/v1", provider.baseUrl)
        assertEquals("fake-key-1234", keys.get("JESTER_TOKEN_HARBOR_API_KEY"))
        assertFalse(prefs.customProviders().single().toMap().values.any { "fake-key" in it.toString() })   // never in plain settings

        val keyless = prefs.addCustomProvider("Free Server", "http://192.168.1.20:8080/v1", "", keys)
        prefs.localServer = "http://192.168.1.20:11434/v1"
        var cfg = prefs.agentConfig(keys)
        assertEquals(mapOf("label" to "Token Harbor", "kind" to "openai", "base_url" to "https://api.example.com/v1",
            "key_env" to "JESTER_TOKEN_HARBOR_API_KEY", "models" to emptyList<Any?>()), cfg.providers["custom-token-harbor"])
        assertNull(cfg.providers.getValue(keyless.id)["key_env"])
        assertTrue(Slots.keySaved(cfg, "${keyless.id}:local-chat"))          // no key needed, none asked for
        assertEquals("http://192.168.1.20:11434/v1", cfg.providers.getValue("ollama")["base_url"])   // merged, not replaced
        assertTrue(cfg.buildProvider(provider.id) is dev.jester.agent.OpenAICompatProvider)

        // Chosen everywhere it can be chosen.
        val ref = "${provider.id}:plain-1"
        val list = CatList(listOf(CatModel(provider.id, "plain-1", "Plain One", "Token Harbor", vision = true, json = true)))
        for (slot in listOf("planner", "clicker", "grounder", "stt"))
            prefs.choose(slot, listOf(ref, "openrouter:a/big"), list)
        prefs.favourites = setOf(ref, "openrouter:a/big")
        prefs.plannerChain = "$ref, openrouter:a/big"
        prefs.grounderChain = "$ref, openrouter:a/big"
        prefs.points = mapOf(ref to "norm1000")
        assertTrue(prefs.agentConfig(keys).modelInfo(provider.id, "plain-1").vision)

        // Renaming keeps the id, so the jobs keep their model; a blank key keeps the saved one.
        val renamed = prefs.updateCustomProvider(provider.id, "Harbor", "https://api.example.com/v2", null, keys)
        assertEquals(provider.id, renamed.id)
        assertEquals("fake-key-1234", keys.get(provider.keyEnv))
        cfg = prefs.agentConfig(keys)
        assertEquals("Harbor", cfg.providers.getValue(provider.id)["label"])
        assertEquals(ref, prefs.chainOf("planner").first())

        prefs.removeCustomProvider(provider.id, keys)
        assertEquals(listOf(keyless.id), prefs.customProviders().map { it.id })
        assertFalse(keys.has(provider.keyEnv))
        for (slot in listOf("planner", "clicker", "grounder", "stt"))
            assertEquals(slot, listOf("openrouter:a/big"), prefs.chainOf(slot))
        assertEquals(setOf("openrouter:a/big"), prefs.favourites)
        assertEquals("openrouter:a/big", prefs.plannerChain)
        assertEquals("openrouter:a/big", prefs.grounderChain)
        assertTrue(prefs.points.isEmpty())
        cfg = prefs.agentConfig(keys)
        assertFalse(provider.id in cfg.providers)
        assertFalse(cfg.modelInfo(provider.id, "plain-1").vision)   // what was remembered about its models went too
    }
}
