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

    /**
     * run_python is named for two jobs now, not one.
     *
     * It used to be "for looking at a file ... and for nothing else", and the first task with no
     * purpose-built tool - a workbook whose cells have to be formulas - was then refused the only
     * tool that could have written it. The ceiling is stated instead of the ban: the structured
     * writer first, code for what it cannot draw. So the test asserts both halves, and the failure
     * mode that is still the reason to prefer the writer.
     */
    @Test
    fun run_python_is_named_for_exploration_and_for_the_workbook_only_it_can_draw() {
        assertTrue(
            "run_python has to be described as the way to look at a file whose shape is unknown",
            DEFAULT_SYSTEM_PROMPT.contains("look at a file")
        )
        assertTrue(
            "and as the way to build a workbook the structured writer cannot draw",
            DEFAULT_SYSTEM_PROMPT.contains("openpyxl")
        )
        assertTrue(
            "and it has to say what goes wrong when a figure is written as text",
            DEFAULT_SYSTEM_PROMPT.contains("stored as text cannot be summed")
        )
    }
}
