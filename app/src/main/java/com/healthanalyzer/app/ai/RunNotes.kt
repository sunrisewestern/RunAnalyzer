package com.healthanalyzer.app.ai

import android.content.Context

/**
 * What the athlete typed for one run before analyzing it (weather, clothing, shoes, how they
 * felt, fueling, other workouts). Kept per run id, so a later analysis of the same run sends it
 * again. Stored in SharedPreferences and included in the data backup.
 */
object RunNotes {
    const val PREFS = "run_notes"

    /** Header that marks the notes in the prompt as the athlete's own words, not measured data. */
    const val HEADER = "Athlete's notes for this run (typed by the athlete, not measured by a device)"

    fun get(context: Context, runId: String): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(runId, null).orEmpty()

    /** Every run's notes, keyed by run id. */
    fun all(context: Context): Map<String, String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all
            .mapNotNull { (key, value) -> (value as? String)?.let { key to it } }
            .toMap()

    /** One run's notes, as a line of the data backup. */
    data class Entry(val runId: String, val text: String)

    fun entries(context: Context): List<Entry> = all(context).map { (runId, text) -> Entry(runId, text) }

    /** Replaces every run's notes with [entries] (a data backup being restored). */
    fun replaceAll(context: Context, entries: List<Entry>) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear()
        entries.filter { it.text.isNotBlank() }.forEach { edit.putString(it.runId, it.text) }
        edit.commit()
    }

    /** Saves [text] for [runId]; blank text removes the entry. */
    fun set(context: Context, runId: String, text: String) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (text.isBlank()) edit.remove(runId) else edit.putString(runId, text)
        edit.apply()
    }

    /** The notes as a labelled prompt section, or null when there are none. */
    fun promptText(notes: String?): String? {
        val text = notes?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return "$HEADER:\n$text"
    }
}
