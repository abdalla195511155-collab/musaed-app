package dev.musaed.app

import dev.musaed.app.data.DEFAULT_SYSTEM_PROMPT
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the prompt tells the model its tools are for.
 *
 * A live reconciliation ran as thirty-seven run_python calls and produced no workbook, because the
 * prompt said the attached files were there for run_python and nothing said what the other tools
 * were for. The biggest tool wins unless the prompt says otherwise.
 */
class PromptToolChoiceTest {

    @Test
    fun the_prompt_names_the_tools_that_build_the_deliverable() {
        assertTrue(
            "the prompt has to name reconcile_files",
            DEFAULT_SYSTEM_PROMPT.contains("reconcile_files")
        )
        assertTrue(
            "the prompt has to name write_file with the xlsx format",
            DEFAULT_SYSTEM_PROMPT.contains("write_file") && DEFAULT_SYSTEM_PROMPT.contains("xlsx")
        )
    }

    @Test
    fun run_python_is_scoped_to_exploration() {
        assertTrue(
            "run_python has to be described as looking at a file, not building the file",
            DEFAULT_SYSTEM_PROMPT.contains("run_python is for looking at a file")
        )
        assertTrue(
            "and it has to say what goes wrong when it is used to build one",
            DEFAULT_SYSTEM_PROMPT.contains("figures as text")
        )
    }
}
