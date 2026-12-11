package dev.musaed.app

import dev.musaed.app.ui.AppViewModels
import dev.musaed.app.ui.addons.AddOnsViewModel
import dev.musaed.app.ui.chat.ChatViewModel
import dev.musaed.app.ui.composer.ComposerAddOnsViewModel
import dev.musaed.app.ui.connectors.ConnectorViewModel
import dev.musaed.app.ui.files.FilesViewModel
import dev.musaed.app.ui.github.GitHubViewModel
import dev.musaed.app.ui.settings.SettingsViewModel
import dev.musaed.app.ui.skills.SkillsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppViewModelsTest {

    @Test
    fun everyScreenViewModelIsRegistered() {
        val expected = setOf(
            ChatViewModel::class.java,
            AddOnsViewModel::class.java,
            GitHubViewModel::class.java,
            SettingsViewModel::class.java,
            ConnectorViewModel::class.java,
            SkillsViewModel::class.java,
            FilesViewModel::class.java,
            ComposerAddOnsViewModel::class.java
        )
        assertEquals(expected, AppViewModels.supported)
    }

    @Test
    fun anUnregisteredViewModelSaysWhichOne() {
        val thrown = runCatching { AppViewModels.create(androidx.lifecycle.ViewModel::class.java) }
            .exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
        assertTrue(thrown!!.message!!.contains("androidx.lifecycle.ViewModel"))
    }
}
