package com.healthanalyzer.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.healthanalyzer.app.ai.PlanProgress
import com.healthanalyzer.app.ai.PlanWorkoutEntity
import com.healthanalyzer.app.ai.WorkoutType
import com.healthanalyzer.app.data.RunEntity
import com.healthanalyzer.app.ui.AiViewModel
import com.healthanalyzer.app.ui.MovePlanWorkoutDialog
import com.healthanalyzer.app.ui.PlanDaySection
import com.healthanalyzer.app.ui.PlanWorkoutDialog
import com.healthanalyzer.app.ui.theme.HealthAnalyzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

/**
 * The Plan screen's day card when the athlete runs on another day than planned, and the dialogs
 * that edit, add and move planned workouts. Fake data only.
 */
@RunWith(AndroidJUnit4::class)
class PlanDaySectionTest {
    @get:Rule
    val rule = createComposeRule()

    /** Monday 7 Dec 2026 … Sunday 13 Dec. */
    private val monday = LocalDate.of(2026, 12, 7)
    private val tuesday = monday.plusDays(1)
    private val wednesday = monday.plusDays(2)
    private val saturday = monday.plusDays(5)

    private val easyMonday = PlanWorkoutEntity(id = 1, date = monday.toString(), type = "EASY", title = "Easy 6 km", distanceKm = 6f)
    private val tempoMonday = PlanWorkoutEntity(id = 2, date = monday.toString(), type = "TEMPO", title = "Tempo 5 km", distanceKm = 5f)
    private val longSaturday = PlanWorkoutEntity(id = 3, date = saturday.toString(), type = "LONG", title = "Long 14 km", distanceKm = 14f)
    private val intervalsWednesday = PlanWorkoutEntity(id = 4, date = wednesday.toString(), type = "INTERVALS", title = "Intervals 6×800 m")

    private fun run(day: LocalDate, km: Double) = RunEntity(
        id = "run-$day", dataPointUid = "u", exerciseType = "RUNNING",
        startEpochMs = day.atTime(7, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        endEpochMs = day.atTime(7, 40).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        zoneOffsetSec = null, title = null, durationSec = 40 * 60L, distanceM = (km * 1000).toFloat(), calories = 400f,
        meanHeartRate = 140f, maxHeartRate = 160f, minHeartRate = null, meanSpeed = null, maxSpeed = null,
        meanCadence = 165f, maxCadence = null, altitudeGain = 20f, altitudeLoss = null, maxAltitude = null,
        minAltitude = null, meanPower = null, maxPower = null, vo2Max = null, stepCount = null,
        sampleCount = 100, routePointCount = 0, sourceAppId = null, sourceDeviceId = null, updatedEpochMs = null,
    )

    @Test fun movedSessionShowsWhenItWasDoneAndMissedOneSaysSo() {
        val progress = PlanProgress.compute(listOf(easyMonday, tempoMonday), setOf(tuesday), emptySet(), today = wednesday)
        val edited = mutableListOf<Long>()
        val moved = mutableListOf<Long>()
        val removed = mutableListOf<Long>()
        rule.setContent {
            HealthAnalyzerTheme {
                PlanDaySection(
                    day = monday, today = wednesday, hasPlan = true,
                    planned = listOf(easyMonday, tempoMonday), statuses = progress.byId,
                    runs = emptyList(), others = emptyList(), countedFor = emptyList(), choices = emptyList(),
                    onEdit = { edited += it.id }, onMove = { moved += it.id }, onDelete = { removed += it.id },
                    onMoveHere = {}, onAdd = {},
                )
            }
        }
        rule.onNodeWithTag("plan_status_1").assertTextContains("Done Tue")
        rule.onNodeWithTag("plan_status_2").assertTextContains("Missed")
        rule.onNodeWithTag("plan_edit_1").performClick()
        rule.onNodeWithTag("plan_move_2").performClick()
        rule.onNodeWithTag("plan_remove_2").performClick()
        assertEquals(listOf(1L), edited)
        assertEquals(listOf(2L), moved)
        assertEquals(listOf(2L), removed)
        // A past day: nothing to add.
        rule.onNodeWithTag("plan_add_workout").assertDoesNotExist()
    }

    @Test fun runDayNamesTheSessionItStoodIn() {
        rule.setContent {
            HealthAnalyzerTheme {
                PlanDaySection(
                    day = tuesday, today = tuesday, hasPlan = true, planned = emptyList(), statuses = emptyMap(),
                    runs = listOf(run(tuesday, 6.1)), others = emptyList(),
                    countedFor = listOf(easyMonday), choices = emptyList(),
                    onEdit = {}, onMove = {}, onDelete = {}, onMoveHere = {}, onAdd = {},
                )
            }
        }
        rule.onNodeWithText("Ran 6.10 km in 40:00").assertIsDisplayed()
        rule.onNodeWithTag("plan_counted_for_1").assertTextContains("Counts for Easy 6 km, planned Mon 7 Dec")
    }

    @Test fun whileANewPlanIsWrittenNothingCanBeChanged() {
        rule.setContent {
            HealthAnalyzerTheme {
                PlanDaySection(
                    day = saturday, today = monday, hasPlan = true, planned = listOf(longSaturday), statuses = emptyMap(),
                    runs = emptyList(), others = emptyList(), countedFor = emptyList(), choices = listOf(easyMonday),
                    onEdit = {}, onMove = {}, onDelete = {}, onMoveHere = {}, onAdd = {}, editable = false,
                )
            }
        }
        rule.onNodeWithText("Long 14 km").assertIsDisplayed()
        rule.onNodeWithTag("plan_edit_3").assertDoesNotExist()
        rule.onNodeWithTag("plan_move_3").assertDoesNotExist()
        rule.onNodeWithTag("plan_remove_3").assertDoesNotExist()
        rule.onNodeWithTag("plan_move_here_1").assertDoesNotExist()
        rule.onNodeWithTag("plan_add_workout").assertDoesNotExist()
    }

    @Test fun unplannedRunOffersToMoveANearbySessionHere() {
        val movedHere = mutableListOf<PlanWorkoutEntity>()
        val added = mutableListOf<Unit>()
        rule.setContent {
            HealthAnalyzerTheme {
                PlanDaySection(
                    day = saturday.minusDays(1), today = saturday.minusDays(1), hasPlan = true, planned = emptyList(), statuses = emptyMap(),
                    runs = listOf(run(saturday.minusDays(1), 14.2)), others = emptyList(),
                    countedFor = emptyList(), choices = listOf(longSaturday),
                    onEdit = {}, onMove = {}, onDelete = {}, onMoveHere = { movedHere += it }, onAdd = { added += Unit },
                )
            }
        }
        rule.onNodeWithText("Was this one of your planned sessions? Tap one to move it to this day.").assertIsDisplayed()
        rule.onNodeWithTag("plan_move_here_3").assertTextContains("Long 14 km · Sat 12 Dec").performClick()
        assertEquals(listOf(longSaturday), movedHere)
        rule.onNodeWithTag("plan_add_workout").performClick()
        assertEquals(1, added.size)
    }

    @Test fun moveDialogSwapsWithTheSessionOnTheChosenDay() {
        var result: Pair<LocalDate, Boolean>? = null
        val planByDate = listOf(easyMonday, intervalsWednesday, longSaturday).groupBy { it.date }
        rule.setContent {
            HealthAnalyzerTheme {
                MovePlanWorkoutDialog(
                    workout = easyMonday, today = monday, planByDate = planByDate,
                    onMove = { to, swap -> result = to to swap }, onDismiss = {},
                )
            }
        }
        rule.onNodeWithTag("move_confirm").assertIsNotEnabled()
        rule.onNodeWithTag("move_day_$wednesday").performClick()
        rule.onNodeWithTag("move_swap").assertTextContains("Swap: move Intervals 6×800 m to Mon 7 Dec")
        rule.onNodeWithTag("move_confirm").performClick()
        assertEquals(wednesday to true, result)
    }

    @Test fun moveDialogToAFreeDayDoesNotSwap() {
        var result: Pair<LocalDate, Boolean>? = null
        rule.setContent {
            HealthAnalyzerTheme {
                MovePlanWorkoutDialog(
                    workout = easyMonday, today = monday, planByDate = mapOf(easyMonday.date to listOf(easyMonday)),
                    onMove = { to, swap -> result = to to swap }, onDismiss = {},
                )
            }
        }
        // The second row is next week.
        rule.onNodeWithTag("move_day_${monday.plusDays(8)}").performClick()
        rule.onNodeWithTag("move_swap").assertDoesNotExist()
        rule.onNodeWithTag("move_confirm").performClick()
        assertEquals(monday.plusDays(8) to false, result)
    }

    @Test fun editDialogSavesTheChangedWorkout() {
        var saved: PlanWorkoutEntity? = null
        rule.setContent {
            HealthAnalyzerTheme {
                PlanWorkoutDialog(initial = easyMonday, onSave = { saved = it }, onDismiss = {})
            }
        }
        rule.onNodeWithTag("plan_edit_title").performTextClearance()
        rule.onNodeWithTag("plan_edit_title").performTextInput("Easy 8 km")
        rule.onNodeWithTag("plan_edit_distance").performTextClearance()
        rule.onNodeWithTag("plan_edit_distance").performTextInput("8,5")
        rule.onNodeWithTag("plan_edit_save").performClick()
        assertEquals(easyMonday.copy(title = "Easy 8 km", distanceKm = 8.5f), saved)
    }

    @Test fun editWithAiFillsInTheFieldsAndSavesOnlyOnSave() {
        var ai by mutableStateOf(AiViewModel.WorkoutEditState())
        var asked: Pair<PlanWorkoutEntity, String>? = null
        var saved: PlanWorkoutEntity? = null
        rule.setContent {
            HealthAnalyzerTheme {
                PlanWorkoutDialog(
                    initial = easyMonday, onSave = { saved = it }, onDismiss = {}, ai = ai,
                    onAskAi = { _, draft, request -> asked = draft to request; ai = AiViewModel.WorkoutEditState(running = true) },
                )
            }
        }
        // The request goes out with what is in the fields, saved or not.
        rule.onNodeWithTag("plan_edit_title").performTextClearance()
        rule.onNodeWithTag("plan_edit_title").performTextInput("Easy run")
        rule.onNodeWithTag("plan_edit_ai").performClick()
        rule.onNodeWithTag("plan_edit_ai_send").assertIsNotEnabled()
        rule.onNodeWithTag("plan_edit_ai_request").performTextInput("Make it a tempo run")
        rule.onNodeWithTag("plan_edit_ai_send").performClick()
        assertEquals(easyMonday.copy(title = "Easy run") to "Make it a tempo run", asked)
        rule.onNodeWithTag("plan_edit_save").assertIsNotEnabled()

        val changed = easyMonday.copy(type = "TEMPO", title = "Tempo 5 km", distanceKm = 5f, durationMin = 30, target = "HR 160", notes = "Steady")
        ai = AiViewModel.WorkoutEditState(result = AiViewModel.WorkoutEditResult(changed, "Now a tempo run.", atMs = 1))
        rule.onNodeWithTag("plan_edit_title").assertTextContains("Tempo 5 km")
        assertEquals(null, saved)
        rule.onNodeWithTag("plan_edit_save").performClick()
        assertEquals(changed, saved)
    }

    @Test fun editDialogRefusesADistanceTooLargeToStore() {
        rule.setContent {
            HealthAnalyzerTheme {
                PlanWorkoutDialog(initial = easyMonday, onSave = {}, onDismiss = {})
            }
        }
        rule.onNodeWithTag("plan_edit_distance").performTextClearance()
        rule.onNodeWithTag("plan_edit_distance").performTextInput("1".repeat(45))
        rule.onNodeWithTag("plan_edit_save").assertIsNotEnabled()
    }

    @Test fun addDialogFallsBackToTheTypeAsTitle() {
        var saved: PlanWorkoutEntity? = null
        val blank = PlanWorkoutEntity(date = tuesday.toString(), type = WorkoutType.EASY.name, title = "")
        rule.setContent {
            HealthAnalyzerTheme {
                PlanWorkoutDialog(initial = blank, onSave = { saved = it }, onDismiss = {})
            }
        }
        rule.onNodeWithText("Add a workout").assertIsDisplayed()
        rule.onNodeWithTag("plan_edit_duration").performTextInput("45")
        rule.onNodeWithTag("plan_edit_save").performClick()
        assertEquals(blank.copy(title = "Easy run", durationMin = 45), saved)
    }
}
