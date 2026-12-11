package com.healthanalyzer.app

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.healthanalyzer.app.ai.RunNotes
import com.healthanalyzer.app.ui.RunNotesField
import com.healthanalyzer.app.ui.theme.HealthAnalyzerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RunNotesFieldTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun showsHintAndSavedNotes() {
        rule.setContent {
            HealthAnalyzerTheme {
                RunNotesField(runId = "run-a", saved = "Hot, 28 °C. Old Pegasus.", onChange = {})
            }
        }
        rule.onNodeWithText("Notes for this run (optional)").assertIsDisplayed()
        rule.onNodeWithText("Sent to the AI as your own notes", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("run_notes_field").assertTextContains("Hot, 28 °C. Old Pegasus.", substring = true)
    }

    @Test
    fun typingReportsTextThatReachesThePrompt() {
        var latest: String? = null
        rule.setContent {
            HealthAnalyzerTheme { RunNotesField(runId = "run-a", saved = "", onChange = { latest = it }) }
        }
        rule.onNodeWithTag("run_notes_field").performTextInput("Gel at km 8, felt flat")
        assertEquals("Gel at km 8, felt flat", latest)
        assertEquals("${RunNotes.HEADER}:\nGel at km 8, felt flat", RunNotes.promptText(latest))

        rule.onNodeWithTag("run_notes_field").performTextClearance()
        assertEquals("", latest)
        assertNull(RunNotes.promptText(latest))
    }

    @Test
    fun notesStayWithTheirRun() {
        // Stands in for the view model's notes per run id.
        val store = mutableStateMapOf("run-b" to "Treadmill, 1% incline")
        rule.setContent {
            HealthAnalyzerTheme {
                var runId by remember { mutableStateOf("run-a") }
                Column {
                    Button(onClick = { runId = if (runId == "run-a") "run-b" else "run-a" }) { Text("Switch run") }
                    RunNotesField(runId = runId, saved = store[runId].orEmpty(), onChange = { store[runId] = it })
                }
            }
        }
        rule.onNodeWithTag("run_notes_field").performTextInput("Windy, 6 °C")
        rule.onNodeWithText("Switch run").performClick()
        rule.onNodeWithTag("run_notes_field").assertTextContains("Treadmill, 1% incline", substring = true)
        rule.onNodeWithText("Switch run").performClick()
        // Back on the first run, a re-analysis keeps what was typed.
        rule.onNodeWithTag("run_notes_field").assertTextContains("Windy, 6 °C", substring = true)
        assertEquals("Windy, 6 °C", store["run-a"])
        assertEquals("Treadmill, 1% incline", store["run-b"])
    }
}
