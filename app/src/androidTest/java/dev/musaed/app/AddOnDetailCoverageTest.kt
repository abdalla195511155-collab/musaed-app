package dev.musaed.app

import dev.musaed.app.data.extensions.ComponentKind
import dev.musaed.app.data.extensions.ComponentRuntime
import dev.musaed.app.data.extensions.ExtensionSource
import dev.musaed.app.data.extensions.Hashing
import dev.musaed.app.data.extensions.InstallPlan
import dev.musaed.app.data.extensions.PlannedFile
import dev.musaed.app.data.extensions.PluginSkill
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises the composer AddOnDetail screen using only a local, synthetic plugin. */
class AddOnDetailCoverageTest : AppUiTest() {
    override val startRoute: String get() = "composer-addons"
    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
        Graph.extensions.install(
            InstallPlan(
                source = ExtensionSource("test-fixtures", "coverage-plugins", "main", "detail"),
                commit = "0123456789abcdef0123456789abcdef01234567",
                kind = ComponentKind.PLUGIN,
                runtime = ComponentRuntime.PROMPT,
                name = PLUGIN_NAME,
                description = OVERVIEW_TEXT,
                version = "1.0.0",
                componentId = "test-fixtures/coverage-plugins/detail",
                files = listOf(
                    PlannedFile(
                        path = SKILL_PATH,
                        bytes = FILE_BODY.toByteArray(Charsets.UTF_8).size.toLong(),
                        sha256 = Hashing.sha256(FILE_BODY),
                        text = FILE_BODY,
                        role = "skill"
                    )
                ),
                skills = listOf(
                    PluginSkill(
                        name = SKILL_NAME,
                        description = "A synthetic plugin skill for testing the detail screen",
                        folder = "detail/skills/coverage-check",
                        entryPath = SKILL_PATH
                    )
                )
            )
        )
    }

    private fun openDetail() {
        tapExact(PLUGIN_NAME)
        awaitTrue(15_000) { hasExactText("نظرة عامة") && hasExactText(OVERVIEW_TEXT) }
    }

    @Test
    fun overviewSkillExpandsCollapsesAndOpensItsInstalledFile() {
        openDetail()
        assertFalse(hasExactText("استخدمها في المحادثة"))

        tapExact(SKILL_NAME)
        awaitTrue(15_000) { hasExactText("استخدمها في المحادثة") && hasExactText(SKILL_PATH) }
        shoot("coverage-add-on-detail-expanded-skill")
        tapExact(SKILL_NAME)
        awaitTrue(15_000) { !hasExactText(SKILL_PATH) }

        tapExact(SKILL_NAME)
        tapExact(SKILL_PATH)
        awaitTrue(15_000) { hasExactText(FILE_BODY) && hasExactText("الكود") }
        assertFalse(hasExactText(OVERVIEW_TEXT))
        shoot("coverage-add-on-detail-linked-file")
    }

    @Test
    fun filesTabShowsStoredContentsAndTogglesCodeView() {
        openDetail()
        tapExact("الملفات · 1")
        awaitTrue(15_000) { hasExactText(SKILL_PATH) && hasExactText("ملف واحد") }
        assertFalse(hasExactText(FILE_BODY))

        tapExact(SKILL_PATH)
        awaitTrue(15_000) { hasExactText(FILE_BODY) }
        tapExact("الكود")
        awaitTrue(15_000) { hasExactText("معاينة") && hasExactText(FILE_BODY) }
        shoot("coverage-add-on-detail-code-view")
        tapExact("معاينة")
        awaitTrue(15_000) { hasExactText("الكود") && hasExactText(FILE_BODY) }
        tapExact(SKILL_PATH)
        awaitTrue(15_000) { !hasExactText(FILE_BODY) }

        tapExact("نظرة عامة")
        awaitTrue(15_000) { hasExactText(OVERVIEW_TEXT) }
        tapDescExact("رجوع")
        awaitTrue(15_000) { hasExactText(PLUGIN_NAME) && !hasExactText("نظرة عامة") }
        assertTrue(hasExactText(PLUGIN_NAME))
    }

    private companion object {
        const val PLUGIN_NAME = "coverage-detail"
        const val OVERVIEW_TEXT = "Synthetic add-on detail fixture"
        const val SKILL_NAME = "coverage-check"
        const val SKILL_PATH = "detail/skills/coverage-check/SKILL.md"
        const val FILE_BODY = "Synthetic local skill file body"
    }
}
