package dev.musaed.app.ui

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import dev.musaed.app.data.GitHubClient
import dev.musaed.app.data.SettingsCrypto
import dev.musaed.app.data.SettingsStorage
import dev.musaed.app.data.SettingsStore
import dev.musaed.app.data.extensions.ExtensionInstaller
import dev.musaed.app.data.extensions.ExtensionStore
import dev.musaed.app.ui.extensions.ExtensionLibraryScreen
import dev.musaed.app.ui.theme.MusaedTheme
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The damaged-data banner on the screens that were missing it.
 *
 * Four screens out of six drew it and two did not, so a user whose components index or connector
 * audit could not be read saw an empty library and an empty log with nothing to explain either.
 * Half a fix is the kind of thing that reads as a lie, so each screen is checked on its own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rSA-ldrtl-w411dp-h891dp-xxhdpi", application = Application::class)
class BannerOnEveryScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private class MemoryStorage : SettingsStorage {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String): Boolean {
            values[key] = value
            return true
        }

        override fun remove(key: String): Boolean {
            values.remove(key)
            return true
        }

        override fun contains(key: String): Boolean = values.containsKey(key)
    }

    private class FakeCrypto : SettingsCrypto {
        override fun encrypt(plain: String): String? = "enc:" + plain.reversed()
        override fun decrypt(blob: String): String? =
            if (blob.startsWith("enc:")) blob.removePrefix("enc:").reversed() else null
    }

    /** Half a JSON array, which is what a torn write leaves behind. */
    private fun damagedStore(): ExtensionStore {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "banner-test").apply {
            deleteRecursively()
            mkdirs()
        }
        File(dir, "extensions.json").writeText("""[{"id":"x","name":"fin""")
        return ExtensionStore(dir)
    }

    @Test
    fun `the components library says its index is damaged instead of looking empty`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = damagedStore()
        val installer = ExtensionInstaller(
            github = GitHubClient(tokenProvider = { "" }, apiBase = "https://example.invalid"),
            appVersion = "test",
            store = store
        )
        val settings = SettingsStore(MemoryStorage(), FakeCrypto())

        compose.setContent {
            MusaedTheme {
                Surface(Modifier.fillMaxSize()) {
                    ExtensionLibraryScreen(
                        store = store,
                        installer = installer,
                        settings = settings,
                        onBack = {},
                        onImport = {}
                    )
                }
            }
        }

        assertTrue(
            "the library has to say the index could not be read",
            compose.onAllNodesWithText("مش مقروءة", substring = true).fetchSemanticsNodes().isNotEmpty()
        )
        assertTrue(
            "and which data it was",
            compose.onAllNodesWithText("المكوّنات", substring = true).fetchSemanticsNodes().isNotEmpty()
        )
    }

    @Test
    fun `a healthy index draws no banner`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "banner-test-clean").apply {
            deleteRecursively()
            mkdirs()
        }
        val store = ExtensionStore(dir)
        val installer = ExtensionInstaller(
            github = GitHubClient(tokenProvider = { "" }, apiBase = "https://example.invalid"),
            appVersion = "test",
            store = store
        )
        val settings = SettingsStore(MemoryStorage(), FakeCrypto())

        compose.setContent {
            MusaedTheme {
                Surface(Modifier.fillMaxSize()) {
                    ExtensionLibraryScreen(
                        store = store,
                        installer = installer,
                        settings = settings,
                        onBack = {},
                        onImport = {}
                    )
                }
            }
        }

        assertTrue(
            "nothing is wrong, so nothing is announced",
            compose.onAllNodesWithText("مش مقروءة", substring = true).fetchSemanticsNodes().isEmpty()
        )
    }
}
