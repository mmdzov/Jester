package dev.jester.app

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Adding your own OpenAI-compatible provider from Settings → Providers. A class of its own, because
 * under Robolectric Compose redraws after a tap only in the first test of a process (see Screen).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CustomProviderFormTest {
    companion object { @JvmStatic @org.junit.BeforeClass fun keystore() = FakeKeyStore.install() }

    @Test fun yourOwnProviderCanBeAddedFromProviders() {
        val s = Screen(draws = true) { SettingsScreen(start = "providers") {} }
        s.sees("Your own provider")
        s.tap("Add your own provider")
        s.sees("Add a custom OpenAI-compatible provider")
        s.sees("Name")
        s.sees("Base URL")
        s.sees("API key (optional)")
        s.sees("Save provider")
        s.picture("custom-provider-form")
    }
}
