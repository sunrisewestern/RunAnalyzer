package com.healthanalyzer.app.data

import com.google.gson.Gson
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What Health Connect has on a workout beyond its totals: the app that wrote it, its title and
 * notes, and the exercises with their sets. Stored as JSON in [OtherWorkoutEntity.detailsJson].
 *
 * Strength apps (e.g. Lift Tracker) write each exercise and its sets into the session's notes as
 * text, e.g. "Chest Press (Machine): 40.8 kg × 10, 64.6 kg × 8". Health Connect has no field for
 * the weight of a set, so [exercises] is parsed from those notes ([StrengthNotes]). When the notes
 * list none, it is built from the session's segments (exercise type and repetitions, no weight).
 */
data class WorkoutDetails(
    /** Health Connect record id of the session the detail was read from. */
    val recordId: String? = null,
    /** Package of the app that wrote the session to Health Connect. */
    val appId: String? = null,
    /** That app's name as the phone shows it, e.g. "Lift Tracker"; null when it can't be looked up. */
    val appName: String? = null,
    /** Health Connect's exercise type in the app's names, e.g. STRENGTH_TRAINING (see HealthConnectMapping.typeName). */
    val exerciseType: String? = null,
    val title: String? = null,
    /** The session's notes exactly as the app wrote them. */
    val notes: String? = null,
    /** Exercises with their sets, oldest first. */
    val exercises: List<WorkoutExercise>? = null,
    /** Lines of [notes] that are not exercises or sets (a comment, a routine name). */
    val noteLines: List<String>? = null,
    /** Number of laps in the session (e.g. swim lengths); null when none. */
    val laps: Int? = null,
) {
    val exerciseList: List<WorkoutExercise> get() = exercises.orEmpty()
    val setCount: Int get() = exerciseList.sumOf { it.setList.size }

    /** The app's name, else its package. */
    val appLabel: String? get() = appName?.takeIf { it.isNotBlank() } ?: appId?.takeIf { it.isNotBlank() }

    fun encode(): String = GSON.toJson(this)

    companion object {
        private val GSON = Gson()

        fun decode(json: String?): WorkoutDetails? =
            json?.takeIf { it.isNotBlank() }?.let { runCatching { GSON.fromJson(it, WorkoutDetails::class.java) }.getOrNull() }

        /** Types too vague to describe a workout; a more specific one from Health Connect is shown instead. */
        val VAGUE_TYPES = setOf("OTHER", "UNDEFINED", "OTHER_WORKOUT")
    }
}

data class WorkoutExercise(val name: String, val sets: List<WorkoutSet>? = null) {
    val setList: List<WorkoutSet> get() = sets.orEmpty()
}

/**
 * One set. [weightKg] is negative for an assisted set. [text] is the set as written, kept for
 * what the parser can't read (it then has no numbers).
 */
data class WorkoutSet(
    val weightKg: Float? = null,
    val reps: Int? = null,
    val durationSec: Int? = null,
    val text: String? = null,
) {
    val parsed: Boolean get() = weightKg != null || reps != null || durationSec != null

    /** "40.8 kg × 10", "× 12", "60 s", or the text as written. */
    fun label(): String = when {
        weightKg != null && reps != null -> "${kg(weightKg)} × $reps"
        weightKg != null && durationSec != null -> "${kg(weightKg)} × ${duration(durationSec)}"
        weightKg != null -> kg(weightKg)
        reps != null -> "× $reps"
        durationSec != null -> duration(durationSec)
        else -> text.orEmpty()
    }

    companion object {
        /** Up to one decimal, always with a dot (a comma would read as the next set). */
        fun kg(value: Float): String {
            val rounded = (value * 10).roundToInt() / 10f
            val number = if (abs(rounded - rounded.roundToInt()) < 0.05f) rounded.roundToInt().toString() else String.format(Locale.ROOT, "%.1f", rounded)
            return "$number kg"
        }

        fun duration(sec: Int): String = when {
            sec < 60 -> "$sec s"
            sec % 60 == 0 -> "${sec / 60} min"
            else -> String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60)
        }
    }
}

/**
 * How Health Connect detail joins the other workouts stored. A workout that Samsung Health also
 * has is stored once, from Samsung Health (it has the heart rate); the detail of its Health
 * Connect copy is attached to that row instead of being stored as a second workout.
 */
object OtherWorkoutDetails {

    fun of(row: OtherWorkoutEntity): WorkoutDetails? = WorkoutDetails.decode(row.detailsJson)

    /** The type to show: Health Connect's when the row's own is only "other". */
    fun shownType(row: OtherWorkoutEntity, details: WorkoutDetails? = of(row)): String {
        val specific = details?.exerciseType?.takeIf { it !in WorkoutDetails.VAGUE_TYPES }
        return if (row.exerciseType in WorkoutDetails.VAGUE_TYPES && specific != null) specific else row.exerciseType
    }

    fun shownTitle(row: OtherWorkoutEntity, details: WorkoutDetails? = of(row)): String? =
        row.title?.trim()?.takeIf { it.isNotEmpty() } ?: details?.title?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Whether [row] is training the athlete logged: its Health Connect copy has notes or exercises.
     * Sessions without either are mostly activity the watch detected on its own, not workouts.
     */
    fun isLogged(row: OtherWorkoutEntity, details: WorkoutDetails? = of(row)): Boolean =
        details != null && (!details.notes.isNullOrBlank() || details.exerciseList.isNotEmpty())

    /** [rows] without the sessions that aren't [isLogged]. */
    fun loggedOnly(rows: List<OtherWorkoutEntity>): List<OtherWorkoutEntity> = rows.filter { isLogged(it) }

    /** Whether [details] say more about [row] than the row itself does. */
    fun addsTo(details: WorkoutDetails, row: OtherWorkoutEntity): Boolean =
        details.exerciseList.isNotEmpty() || !details.notes.isNullOrBlank() || (details.laps ?: 0) > 0 ||
            (!details.title.isNullOrBlank() && row.title.isNullOrBlank()) ||
            shownType(row, details) != row.exerciseType

    /**
     * How much [details] tell: weighted sets 4, exercises 3, notes 2, title or laps 1, else 0.
     * Notes outrank a bare title: without them a session isn't [isLogged] and drops out of the plan.
     */
    fun richness(details: WorkoutDetails?): Int = when {
        details == null -> 0
        details.exerciseList.any { e -> e.setList.any { it.weightKg != null } } -> 4
        details.exerciseList.isNotEmpty() -> 3
        !details.notes.isNullOrBlank() -> 2
        !details.title.isNullOrBlank() || (details.laps ?: 0) > 0 -> 1
        else -> 0
    }

    /** [details] with the app name already stored on [row] when it can't be looked up now (app removed). */
    fun withKnownAppName(details: WorkoutDetails, row: OtherWorkoutEntity?): WorkoutDetails {
        if (details.appName != null) return details
        val stored = row?.let { of(it) }?.takeIf { it.appId == details.appId } ?: return details
        return details.copy(appName = stored.appName)
    }

    /**
     * [row] with [details] attached, or null when nothing changes: they add nothing, are already
     * there, or come from another session that tells less than (or as much as) the one attached.
     */
    fun attach(row: OtherWorkoutEntity, details: WorkoutDetails): OtherWorkoutEntity? {
        if (!addsTo(details, row)) return null
        val existing = of(row)
        val incoming = withKnownAppName(details, row)
        if (existing != null && existing.recordId != incoming.recordId && richness(incoming) <= richness(existing)) return null
        val json = incoming.encode()
        return if (json == row.detailsJson) null else row.copy(detailsJson = json)
    }

    /**
     * Whether two recordings are one workout: they start within [windowMs] and overlap for at
     * least half of the longer one (so a 5-minute walk just before a gym session is not it).
     */
    fun sameWorkout(startA: Long, endA: Long, startB: Long, endB: Long, windowMs: Long): Boolean {
        if (abs(startA - startB) > windowMs) return false
        val overlap = minOf(endA, endB) - maxOf(startA, startB)
        val longer = maxOf(endA - startA, endB - startB, 1L)
        return overlap * 2 >= longer
    }

    fun sameWorkout(a: OtherWorkoutEntity, b: OtherWorkoutEntity, windowMs: Long): Boolean =
        sameWorkout(a.startEpochMs, a.endEpochMs, b.startEpochMs, b.endEpochMs, windowMs)

    /** The row that is the same workout as [startMs]..[endMs], the closest start first. */
    fun match(rows: List<OtherWorkoutEntity>, startMs: Long, endMs: Long, windowMs: Long): OtherWorkoutEntity? =
        rows.filter { sameWorkout(it.startEpochMs, it.endEpochMs, startMs, endMs, windowMs) }.minByOrNull { abs(it.startEpochMs - startMs) }

    /**
     * Rows read from Samsung Health have no detail of their own. Each keeps the detail already
     * stored on it ([stored], by id), or takes the richest of the Health Connect copies of the
     * same workout that it is about to replace.
     */
    fun keepDetails(
        incoming: List<OtherWorkoutEntity>,
        stored: Map<String, OtherWorkoutEntity>,
        healthConnectCopies: List<OtherWorkoutEntity>,
        windowMs: Long,
    ): List<OtherWorkoutEntity> {
        val copies = healthConnectCopies.mapNotNull { copy -> of(copy)?.let { copy to it } }
        return incoming.map { row ->
            if (row.detailsJson != null) return@map row
            stored[row.id]?.detailsJson?.let { return@map row.copy(detailsJson = it) }
            val best = copies
                .filter { (copy, details) -> sameWorkout(copy, row, windowMs) && addsTo(details, row) }
                .sortedBy { (copy, _) -> abs(copy.startEpochMs - row.startEpochMs) }
                .maxByOrNull { (_, details) -> richness(details) }
                ?: return@map row
            row.copy(detailsJson = best.first.detailsJson)
        }
    }
}

/** Formats [WorkoutDetails] for the screen and for the AI. */
object WorkoutDetailsText {

    /**
     * The sets of one exercise, runs of identical sets folded together:
     * "40.8 kg × 10, 3 sets of 64.6 kg × 8, 64.6 kg × 6".
     */
    fun compactSets(exercise: WorkoutExercise): String {
        val groups = mutableListOf<Pair<String, Int>>()
        exercise.setList.forEach { set ->
            val label = set.label()
            if (groups.isNotEmpty() && groups.last().first == label) {
                groups[groups.lastIndex] = label to groups.last().second + 1
            } else {
                groups += label to 1
            }
        }
        return groups.joinToString(", ") { (label, count) -> if (count > 1) "$count sets of $label" else label }
    }

    /** Every set as written on the screen: "40.8 kg × 10, 64.6 kg × 8, 64.6 kg × 8". */
    fun allSets(exercise: WorkoutExercise): String = exercise.setList.joinToString(", ") { it.label() }

    /** "Chest Press (Machine) 40.8 kg × 10, 3 sets of 64.6 kg × 8; Incline Bench Press (Dumbbell) …". */
    fun exercisesLine(details: WorkoutDetails): String =
        details.exerciseList.joinToString("; ") { e -> if (e.setList.isEmpty()) e.name else "${e.name} ${compactSets(e)}" }

    /** Exercise names only, for one-line summaries. */
    fun exerciseNames(details: WorkoutDetails): String = details.exerciseList.joinToString(", ") { it.name }

    /** The notes that aren't exercises, as one line, cut to [max] characters. */
    fun otherNotes(details: WorkoutDetails, max: Int = 240): String? =
        details.noteLines.orEmpty().joinToString(" / ").trim().takeIf { it.isNotEmpty() }
            ?.let { if (it.length > max) it.take(max - 1).trimEnd() + "…" else it }
}

/**
 * Reads exercises and sets from the free text a strength app writes into a session's notes.
 * Understands one exercise per line ("Chest Press (Machine): 40.8 kg × 10, 64.6 kg × 8") and an
 * exercise name followed by one set per line ("Set 1: 40 kg x 10"). Weights in lb become kg.
 * Lines that hold no sets are kept as [Parsed.otherLines]. Never throws.
 */
object StrengthNotes {

    data class Parsed(val exercises: List<WorkoutExercise>, val otherLines: List<String>)

    /** One comma-separated piece: its sets (several for "3 × 10 @ 40 kg"), and whether it says "set" plainly. */
    private class Piece(val sets: List<WorkoutSet>, val explicit: Boolean) {
        val parsed: Boolean get() = sets.any { it.parsed }
    }

    fun parse(notes: String?): Parsed {
        val exercises = mutableListOf<WorkoutExercise>()
        val other = mutableListOf<String>()
        // An exercise whose sets may follow on the next lines.
        var currentName: String? = null
        var currentSets = mutableListOf<WorkoutSet>()

        fun finish() {
            val name = currentName ?: return
            if (currentSets.isNotEmpty()) exercises += WorkoutExercise(name, currentSets.toList()) else other += name
            currentName = null
            currentSets = mutableListOf()
        }

        notes.orEmpty().lines().forEach { raw ->
            val line = raw.trim().removePrefix("•").removePrefix("·").trim().let { BULLET.replace(it, "") }.trim()
            if (line.isEmpty()) {
                finish()
                return@forEach
            }
            // "Set 2: 40 kg × 10", "2. 40 kg × 10" or a bare "40 kg × 10" under an exercise name.
            if (currentName != null) {
                val pieces = pieces(SET_PREFIX.matchEntire(line)?.groupValues?.get(1) ?: line)
                if (pieces.isNotEmpty() && pieces.all { it.parsed }) {
                    currentSets += pieces.flatMap { it.sets }
                    return@forEach
                }
            }
            // "Name: set, set, set", "Name - set, set", also numbered: "1. Name: set, set".
            val unnumbered = LIST_NUMBER.matchEntire(line)?.groupValues?.get(1)
            val named = unnumbered?.let { named(it) } ?: named(line)
            if (named != null) {
                finish()
                currentName = named.first
                currentSets = named.second.toMutableList()
                return@forEach
            }
            finish()
            val name = unnumbered ?: line
            if (isExerciseName(name) && pieces(name).none { it.parsed }) currentName = name else other += line
        }
        finish()
        return Parsed(exercises, other)
    }

    /**
     * Splits "Name: sets" at the first colon (or else " - ") after which sets can be read, so a
     * name may hold a colon or a dash and a set may be a time like "1:30".
     */
    private fun named(line: String): Pair<String, List<WorkoutSet>>? {
        val splits = COLON.findAll(line).map { it.range } + DASH.findAll(line).map { it.range }
        splits.forEach { range ->
            val name = line.substring(0, range.first).trim()
            val pieces = pieces(line.substring(range.last + 1))
            if (isExerciseName(name) && looksLikeSets(pieces)) return name to pieces.flatMap { it.sets }
        }
        return null
    }

    /**
     * Sets, not a remark: the first piece and at least half of them are sets, and they say so
     * (a weight, "×", "reps" or a time unit) or there are several. "RPE: 8" and "Started: 17:24" are not.
     */
    private fun looksLikeSets(pieces: List<Piece>): Boolean {
        val parsed = pieces.filter { it.parsed }
        return pieces.isNotEmpty() && pieces.first().parsed && parsed.size * 2 >= pieces.size &&
            (parsed.size >= 2 || parsed.any { it.explicit })
    }

    /** The sets in "40.8 kg × 10, 64.6 kg × 8"; "3 × 10 @ 40 kg" gives three sets. */
    fun sets(text: String): List<WorkoutSet> = pieces(text).flatMap { it.sets }

    private fun pieces(text: String): List<Piece> =
        SPLIT.split(text.trim()).map { it.trim() }.filter { it.isNotEmpty() }.map { piece(it) }

    private fun piece(text: String): Piece {
        val t = text.trim().removeSuffix(".").trim()
        // "60 kg × 10 (warm-up)", "100 kg × 5 @ RPE 8": the remark stays in the text only.
        val core = TRAILING_REMARK.replace(t, "").trim()
        fun one(set: WorkoutSet?, explicit: Boolean = true) = set?.let { Piece(listOf(it), explicit) }

        WEIGHT_REPS.matchEntire(core)?.let { m ->
            one(set(t, kg(m.groupValues[1], m.groupValues[2]), reps(m.groupValues[3])))?.let { return it }
        }
        REPS_WEIGHT.matchEntire(core)?.let { m ->
            one(set(t, kg(m.groupValues[2], m.groupValues[3]), reps(m.groupValues[1])))?.let { return it }
        }
        SETS_REPS_WEIGHT.matchEntire(core)?.let { m ->
            val count = count(m.groupValues[1])
            val one = set(t, kg(m.groupValues[3], m.groupValues[4]), reps(m.groupValues[2]))
            if (count != null && one != null) return Piece(List(count) { one }, explicit = true)
        }
        WEIGHT_DURATION.matchEntire(core)?.let { m ->
            val weight = kg(m.groupValues[1], m.groupValues[2])
            val seconds = seconds(m.groupValues[3], m.groupValues[4])
            if (weight != null && seconds != null) return Piece(listOf(WorkoutSet(weightKg = weight, durationSec = seconds, text = t)), explicit = true)
        }
        SETS_REPS.matchEntire(core)?.let { m ->
            // "3 × 10" is three sets of ten when it says "reps" or the first number is small; "40 × 10" stays text.
            val count = count(m.groupValues[1])?.takeIf { m.groupValues[3].isNotBlank() || it <= 10 }
            val reps = reps(m.groupValues[2])
            if (count != null && reps != null) return Piece(List(count) { WorkoutSet(reps = reps, text = t) }, explicit = true)
        }
        SETS_DURATION.matchEntire(core)?.let { m ->
            val count = count(m.groupValues[1])
            val seconds = if (m.groupValues[3].isNotEmpty()) seconds(m.groupValues[2], m.groupValues[3]) else clock(m.groupValues[2])
            if (count != null && seconds != null) return Piece(List(count) { WorkoutSet(durationSec = seconds, text = t) }, explicit = true)
        }
        REPS_ONLY.matchEntire(core)?.let { m ->
            // A bare number counts as reps under an exercise name, but alone it proves nothing.
            reps(m.groupValues[1])?.let { return Piece(listOf(WorkoutSet(reps = it, text = t)), explicit = core != m.groupValues[1]) }
        }
        DURATION.matchEntire(core)?.let { m -> one(seconds(m.groupValues[1], m.groupValues[2])?.let { WorkoutSet(durationSec = it, text = t) })?.let { return it } }
        CLOCK.matchEntire(core)?.let { one(clock(core)?.let { s -> WorkoutSet(durationSec = s, text = t) }, explicit = false)?.let { return it } }
        return Piece(listOf(WorkoutSet(text = t)), explicit = false)
    }

    private fun set(text: String, weightKg: Float?, reps: Int?): WorkoutSet? =
        if (weightKg == null || reps == null) null else WorkoutSet(weightKg = weightKg, reps = reps, text = text)

    private fun reps(number: String): Int? = number.toIntOrNull()?.takeIf { it in 0..MAX_REPS }

    private fun count(number: String): Int? = number.toIntOrNull()?.takeIf { it in 1..MAX_SETS }

    private fun kg(number: String, unit: String): Float? {
        val value = number.replace(',', '.').toFloatOrNull()?.takeIf { abs(it) <= MAX_KG } ?: return null
        return if (unit.lowercase().startsWith("lb")) value * LB_IN_KG else value
    }

    private fun seconds(number: String, unit: String): Int? {
        val value = number.replace(',', '.').toDoubleOrNull() ?: return null
        return (if (unit.lowercase().startsWith("m")) value * 60 else value).roundToInt().takeIf { it in 1..MAX_SECONDS }
    }

    private fun clock(text: String): Int? {
        val m = CLOCK.matchEntire(text) ?: return null
        return (m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()).takeIf { it in 1..MAX_SECONDS }
    }

    /** Lines like "Duration: 62 min" or "Rest: 90 s" describe the session, not an exercise. */
    private fun isExerciseName(name: String): Boolean {
        val n = name.trim().lowercase()
        return n.isNotEmpty() && n.length <= 80 && n.any { it.isLetter() } && n !in SUMMARY_NAMES && !SET_NAME.matches(n)
    }

    private const val LB_IN_KG = 0.45359237f
    private const val MAX_REPS = 1000
    private const val MAX_SETS = 20
    private const val MAX_KG = 1000f
    private const val MAX_SECONDS = 6 * 3600
    private const val NUM = """([+-]?\d+(?:[.,]\d+)?)"""
    private const val UNIT = """(kg|kgs|lb|lbs)"""
    private const val TIMES = """\s*[×xX*]\s*"""
    private const val REPS = """(\d+)(?:\s*reps?)?"""
    private const val TIME_UNIT = """(s|sec|secs|seconds|min|mins|minutes)"""

    private val IGNORE = setOf(RegexOption.IGNORE_CASE)
    private val BULLET = Regex("""^[-*–—]\s+""")
    /** Sets are separated by ", " or ";" (a comma inside a number like "40,8" is not a separator). */
    private val SPLIT = Regex(""",\s+|;\s*""")
    private val COLON = Regex(""":\s*""")
    private val DASH = Regex("""\s[-–—]\s+""")
    /** "Set 2: …", "2. …", "2) …", "Set 2 - …"; the space after the mark keeps "40.8 kg" from matching. */
    private val SET_PREFIX = Regex("""^(?:set\s*)?\d+\s*[:.)\-–]\s+(.+)$""", IGNORE)
    /** "1. Bench Press: …" in a numbered list. */
    private val LIST_NUMBER = Regex("""^\d+[.)]\s+(.+)$""")
    private val SET_NAME = Regex("""^(?:set|round)\s*\d+$""")
    private val TRAILING_REMARK = Regex("""\s*(?:\([^)]*\)|\[[^\]]*]|@?\s*rpe\s*\d+(?:[.,]\d+)?)$""", IGNORE)
    private val WEIGHT_REPS = Regex("""^$NUM\s*$UNIT$TIMES$REPS$""", IGNORE)
    private val REPS_WEIGHT = Regex("""^(\d+)(?:\s*reps?)?\s*(?:[×xX*@]|at)\s*$NUM\s*$UNIT$""", IGNORE)
    private val SETS_REPS_WEIGHT = Regex("""^(\d+)$TIMES(\d+)\s*(?:@|at)\s*$NUM\s*$UNIT$""", IGNORE)
    private val WEIGHT_DURATION = Regex("""^$NUM\s*$UNIT$TIMES(\d+(?:[.,]\d+)?)\s*$TIME_UNIT$""", IGNORE)
    private val SETS_REPS = Regex("""^(\d+)$TIMES(\d+)(\s*reps?)?$""", IGNORE)
    private val SETS_DURATION = Regex("""^(\d+)$TIMES(\d{1,2}:\d{2}|\d+(?:[.,]\d+)?)\s*$TIME_UNIT?$""", IGNORE)
    private val REPS_ONLY = Regex("""^(?:(?:bw|bodyweight|body weight)\s*)?(?:[×xX*]\s*)?(\d+)(?:\s*reps?)?$""", IGNORE)
    private val DURATION = Regex("""^(\d+(?:[.,]\d+)?)\s*$TIME_UNIT$""", IGNORE)
    private val CLOCK = Regex("""^(\d{1,2}):(\d{2})$""")
    private val SUMMARY_NAMES = setOf(
        "duration", "time", "total time", "total duration", "elapsed", "elapsed time", "rest", "volume",
        "total volume", "calories", "kcal", "notes", "note", "date", "workout", "routine", "heart rate",
        "avg heart rate", "average heart rate", "max heart rate", "sets", "total sets", "reps", "total reps",
        "rpe", "hr", "avg hr", "average hr", "max hr", "difficulty", "effort", "intensity", "week", "day",
        "start", "started", "end", "ended", "finished", "score", "weight", "body weight", "bodyweight",
        "distance", "pace", "steps", "energy", "goal", "mood", "sleep", "program", "plan", "split",
        "comment", "comments", "total", "total weight", "load", "total load", "location", "gym", "pr", "prs",
    )
}
