package dev.musaed.app

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import dev.musaed.app.data.ChatMessage
import dev.musaed.app.data.ChatStatus
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The live proof that a large file is worked on from the chat instead of being carried by it.
 *
 * A 6,000-row statement goes through the app's own ingestor, a real turn is typed into the real
 * composer and sent to the model, and the answer is waited for by watching the app's state. What is
 * asserted is not that the model said something plausible: it is that the file was described by a
 * tool (`profile_file` answered with the row count and the columns) and that a page of rows came
 * back from a range (`read_rows` answered with "next page: offset"), with no tool result anywhere
 * near the size of the file.
 *
 * It skips, not fails, when no key is handed to the runner, so an ordinary run of the gate stays
 * green: the workflow maps a repository secret to the `musaedApiKey` runner argument.
 */
class LiveLargeFileTest : AppUiTest() {

    private val apiKey: String? by lazy {
        InstrumentationRegistry.getArguments().getString("musaedApiKey")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private val arg = { name: String, fallback: String ->
        InstrumentationRegistry.getArguments().getString(name)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: fallback
    }

    private val baseUrl: String get() = arg("musaedBaseUrl", "https://integrate.api.nvidia.com/v1")
    private val model: String get() = arg("musaedModel", "nvidia/nemotron-3.5-lightning-30b-a3b")

    override val startRoute: String? get() = null
    override val manualClock: Boolean get() = true

    override fun onBeforeLaunch() {
        skipOnboarding()
    }

    private fun step(name: String) = Log.i("MusaedLarge", "step: $name")

    /** The same rows the JVM fixture uses, written on the device so the picker is not in the way. */
    private fun statementOnDevice(): String {
        val file = File(app.getExternalFilesDir(null) ?: app.filesDir, "statement-6000.csv")
        if (!file.isFile) {
            file.bufferedWriter(Charsets.UTF_8, 64 * 1024).use { writer ->
                writer.write(
                    "date,value_date,description,reference,debit,credit,balance,account,branch,currency,channel,notes\n"
                )
                var balance = 125_000.0
                for (index in 0 until 6_000) {
                    val day = 1 + (index % 28)
                    val month = 1 + (index % 12)
                    val date = String.format("%04d-%02d-%02d", 2026, month, day)
                    val debit = if (index % 3 == 0) 100.0 + (index % 900) else 0.0
                    val credit = if (index % 3 != 0) 250.0 + (index % 700) else 0.0
                    balance += credit - debit
                    writer.write(
                        "$date,$date,\"ATM withdrawal Riyadh\",REF%08d,\"%,.2f\",\"%,.2f\",\"%,.2f\",%d,BR1,SAR,ATM,\n"
                            .format(index, debit, credit, balance, 1001 + (index % 4))
                    )
                }
            }
        }
        val record = Graph.ingest.ingest(file.name, dev.musaed.app.data.scale.Limits.INTAKE_BYTES) {
            file.inputStream()
        }
        assertTrue("the statement has to be stored: ${record.failureReason}", record.isReady)
        return file.name
    }

    @Test
    fun aLargeFileIsProfiledAndPagedFromTheChat() {
        assumeTrue("no musaedApiKey was passed to the runner", apiKey != null)
        val key = apiKey!!

        // The key goes in through the same store the add-key screen writes to: the screen itself is
        // covered by KeysTest, and this test is about what a turn does with a file.
        Graph.settings.upsertKey(
            dev.musaed.app.data.ApiKey(
                label = "مفتاح التجربة",
                baseUrl = baseUrl,
                apiKey = key,
                model = model
            )
        )

        step("ingest the 6,000-row statement")
        val name = statementOnDevice()

        step("ask the chat to describe it")
        waitForText("إيه اللي في دماغك")
        typeIntoField(0, "اعمل profile للملف $name المرفق، وبعدين اقرا الصفوف من 2401.")
        tapDesc("إرسال")

        // The answer, waited for by watching the app stop streaming. Not a sleep.
        awaitTrue(240_000) {
            val messages = Graph.chat.messages.value
            messages.any { it.role == ChatMessage.Role.TOOL } &&
                messages.none { it.streaming } &&
                Graph.chat.status.value is ChatStatus.Idle
        }

        val toolResults = Graph.chat.messages.value
            .filter { it.role == ChatMessage.Role.TOOL }
            .map { it.content }
        step("tool results: ${toolResults.size}")

        val profile = toolResults.firstOrNull { it.startsWith("file:") }
        assertNotNull("profile_file has to be what describes the file, not the model", profile)
        assertTrue(
            "the profile has to count all 6,000 rows: ${profile!!.take(300)}",
            profile.contains("6,000")
        )
        assertTrue("the profile has to name the columns", profile.contains("account"))

        val page = toolResults.firstOrNull { it.contains("next page: offset") }
        assertNotNull("read_rows has to answer with a page and the offset after it", page)
        assertTrue(
            "a page is a page: ${page!!.length} characters",
            page.length < dev.musaed.app.data.scale.Limits.RESULT_CHARS
        )

        // The point of the whole change: nothing the size of the file went through the model.
        val largest = toolResults.maxOf { it.length }
        step("largest tool result: $largest characters")
        assertTrue(
            "a tool result carried $largest characters; the file is 6,000 rows and must not travel",
            largest < 25_000
        )

        val answer = Graph.chat.messages.value.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }
        assertNotNull("the model has to answer", answer)

        val shot = File(app.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        runCatching {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .uiAutomation.takeScreenshot()
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, File(shot, "large-file-turn.png").outputStream())
        }
    }
}
