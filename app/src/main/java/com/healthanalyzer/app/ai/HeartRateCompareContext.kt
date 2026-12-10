package com.healthanalyzer.app.ai

import android.content.Context
import com.healthanalyzer.app.data.HeartRateComparison
import com.healthanalyzer.app.data.RunDetail
import com.healthanalyzer.app.data.RunEntity
import com.healthanalyzer.app.data.SOURCE_GARMIN_FIT
import com.healthanalyzer.app.data.SOURCE_HEALTH_CONNECT

/**
 * For runs whose heart rate came from a chest strap: both devices' heart rate as context for an
 * analysis, so the AI can compare them. Off unless switched on on the Analyze tab.
 */
object HeartRateCompareContext {
    private const val PREFS = "ai_settings"
    private const val KEY = "compareStrapWatchHr"

    fun useInAnalyses(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setUseInAnalyses(context: Context, use: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, use).apply()

    /** Whether [run] has a strap's heart rate to compare with the watch's. */
    fun applies(run: RunEntity?): Boolean = run?.heartRateSource != null

    /** The comparison text for [detail], or null when it has too few readings from both devices. */
    fun text(detail: RunDetail): String? {
        val strap = detail.run.heartRateSource ?: return null
        return HeartRateComparison.of(detail.samples, detail.run.startEpochMs)?.promptText(strap, watchName(detail.run))
    }

    /** What recorded the run, in plain words. */
    fun watchName(run: RunEntity): String = when (run.sourceOrDefault) {
        SOURCE_GARMIN_FIT -> "the Garmin watch"
        SOURCE_HEALTH_CONNECT -> "the watch"
        else -> "the Samsung watch"
    }
}
