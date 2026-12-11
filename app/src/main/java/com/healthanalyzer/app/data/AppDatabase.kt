package com.healthanalyzer.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface RunDao {
    @Query("SELECT * FROM runs ORDER BY startEpochMs DESC")
    fun observeRuns(): Flow<List<RunEntity>>

    @Query("SELECT * FROM runs WHERE id = :id")
    suspend fun getRun(id: String): RunEntity?

    @Query("SELECT * FROM run_details WHERE runId = :id")
    suspend fun getDetail(id: String): RunDetailEntity?

    @Query("SELECT * FROM runs WHERE startEpochMs >= :sinceEpochMs ORDER BY startEpochMs")
    suspend fun runsSince(sinceEpochMs: Long): List<RunEntity>

    @Query("SELECT * FROM runs ORDER BY startEpochMs DESC LIMIT 1")
    suspend fun latestRun(): RunEntity?

    @Query("SELECT COUNT(*) FROM runs")
    suspend fun runCount(): Int

    @Query("SELECT MAX(maxHeartRate) FROM runs")
    suspend fun highestHeartRate(): Float?

    @Query("SELECT MAX(startEpochMs) FROM runs WHERE source IS NULL OR source = 'SAMSUNG'")
    suspend fun latestStart(): Long?

    @Query("SELECT * FROM runs WHERE startEpochMs BETWEEN :fromMs AND :toMs")
    suspend fun runsStartingBetween(fromMs: Long, toMs: Long): List<RunEntity>

    @Query("SELECT * FROM runs WHERE id IN (:ids)")
    suspend fun runsByIds(ids: List<String>): List<RunEntity>

    @Query("SELECT * FROM runs ORDER BY id LIMIT :limit OFFSET :offset")
    suspend fun runsPage(limit: Int, offset: Int): List<RunEntity>

    @Query("SELECT * FROM run_details ORDER BY runId LIMIT :limit OFFSET :offset")
    suspend fun detailsPage(limit: Int, offset: Int): List<RunDetailEntity>

    @Query("SELECT MAX(startEpochMs) FROM runs WHERE source = 'GARMIN_FIT'")
    suspend fun latestGarminStart(): Long?

    @Query("SELECT sourceDetail FROM runs WHERE source = 'GARMIN_FIT' AND sourceDetail IS NOT NULL")
    suspend fun garminSourceDetails(): List<String>

    @Query("DELETE FROM runs WHERE id IN (:ids)")
    suspend fun deleteRuns(ids: List<String>)

    @Query("DELETE FROM run_details WHERE runId IN (:ids)")
    suspend fun deleteDetails(ids: List<String>)

    @Query("DELETE FROM runs")
    suspend fun deleteAllRuns()

    @Query("DELETE FROM run_details")
    suspend fun deleteAllDetails()

    @Upsert
    suspend fun upsertRuns(runs: List<RunEntity>)

    @Upsert
    suspend fun upsertDetails(details: List<RunDetailEntity>)

    // ---- Recovery and non-running workouts ----

    /** [from] and [to] are ISO dates, inclusive. */
    @Query("SELECT * FROM daily_recovery WHERE date >= :from AND date <= :to ORDER BY date")
    suspend fun recoveryBetween(from: String, to: String): List<DailyRecoveryEntity>

    @Query("SELECT MAX(date) FROM daily_recovery")
    suspend fun latestRecoveryDate(): String?

    @Upsert
    suspend fun upsertRecovery(days: List<DailyRecoveryEntity>)

    @Query("DELETE FROM daily_recovery")
    suspend fun deleteAllRecovery()

    @Query("SELECT * FROM other_workouts WHERE startEpochMs >= :sinceEpochMs ORDER BY startEpochMs")
    suspend fun otherWorkoutsSince(sinceEpochMs: Long): List<OtherWorkoutEntity>

    @Query("SELECT * FROM other_workouts WHERE startEpochMs BETWEEN :fromMs AND :toMs")
    suspend fun otherWorkoutsStartingBetween(fromMs: Long, toMs: Long): List<OtherWorkoutEntity>

    /** Workouts read from Health Connect (their ids start with "hc:"). */
    @Query("SELECT * FROM other_workouts WHERE id LIKE 'hc:%'")
    suspend fun healthConnectWorkouts(): List<OtherWorkoutEntity>

    @Query("DELETE FROM other_workouts WHERE id IN (:ids)")
    suspend fun deleteOtherWorkouts(ids: List<String>)

    /** Workouts starting in [fromMs]..[toMs] with Health Connect detail (title, notes, exercises) attached. */
    @Query("SELECT * FROM other_workouts WHERE detailsJson IS NOT NULL AND startEpochMs BETWEEN :fromMs AND :toMs")
    suspend fun otherWorkoutsWithDetailsBetween(fromMs: Long, toMs: Long): List<OtherWorkoutEntity>

    @Query("SELECT * FROM other_workouts WHERE id = :id")
    suspend fun otherWorkout(id: String): OtherWorkoutEntity?

    /** Removes [deleteIds] and stores [workouts] together, so a failure between them loses nothing. */
    @Transaction
    suspend fun replaceOtherWorkouts(deleteIds: List<String>, workouts: List<OtherWorkoutEntity>) {
        deleteIds.chunked(500).forEach { deleteOtherWorkouts(it) }
        workouts.chunked(200).forEach { upsertOtherWorkouts(it) }
    }

    @Query("SELECT * FROM other_workouts WHERE durationSec >= :minDurationSec ORDER BY startEpochMs")
    fun observeOtherWorkouts(minDurationSec: Long): Flow<List<OtherWorkoutEntity>>

    @Query("SELECT * FROM other_workouts ORDER BY id LIMIT :limit OFFSET :offset")
    suspend fun otherWorkoutsPage(limit: Int, offset: Int): List<OtherWorkoutEntity>

    @Upsert
    suspend fun upsertOtherWorkouts(workouts: List<OtherWorkoutEntity>)

    // ---- Chest-strap heart rate ----

    @Query("SELECT * FROM runs WHERE startEpochMs < :toMs AND endEpochMs > :fromMs")
    suspend fun runsOverlapping(fromMs: Long, toMs: Long): List<RunEntity>

    @Query("SELECT * FROM strap_recordings WHERE startEpochMs < :toMs AND endEpochMs > :fromMs ORDER BY startEpochMs")
    suspend fun strapRecordingsOverlapping(fromMs: Long, toMs: Long): List<StrapRecordingEntity>

    @Query("SELECT * FROM strap_recordings WHERE id = :id")
    suspend fun strapRecording(id: String): StrapRecordingEntity?

    @Query("SELECT * FROM strap_recordings ORDER BY startEpochMs DESC LIMIT 1")
    fun observeLatestStrapRecording(): Flow<StrapRecordingEntity?>

    @Query("SELECT * FROM strap_recordings ORDER BY id LIMIT :limit OFFSET :offset")
    suspend fun strapRecordingsPage(limit: Int, offset: Int): List<StrapRecordingEntity>

    @Upsert
    suspend fun upsertStrapRecordings(recordings: List<StrapRecordingEntity>)

    /** A run and its samples together, so heart rate in the list and in the samples never disagree. */
    @Transaction
    suspend fun upsertRunWithDetail(run: RunEntity, detail: RunDetailEntity) {
        upsertRuns(listOf(run))
        upsertDetails(listOf(detail))
    }

    @Query("DELETE FROM other_workouts")
    suspend fun deleteAllOtherWorkouts()
}

@Database(
    entities = [
        RunEntity::class, RunDetailEntity::class, DailyRecoveryEntity::class, OtherWorkoutEntity::class,
        StrapRecordingEntity::class,
    ],
    version = 7,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun runDao(): RunDao

    companion object {
        /** v2: data source + Garmin running dynamics. Existing rows are Samsung runs. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "source TEXT", "sourceDetail TEXT", "groundContactMs REAL", "verticalOscillationMm REAL",
                    "verticalRatioPct REAL", "stepLengthMm REAL", "groundContactBalancePct REAL",
                    "aerobicTrainingEffect REAL", "anaerobicTrainingEffect REAL",
                ).forEach { db.execSQL("ALTER TABLE runs ADD COLUMN $it") }
            }
        }

        /** v3: running dynamics and sweat loss from the Samsung Health data export. */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf("flightTimeMs REAL", "asymmetryPct REAL", "regularityPct REAL", "stiffnessKnM REAL", "sweatLossMl REAL")
                    .forEach { db.execSQL("ALTER TABLE runs ADD COLUMN $it") }
            }
        }

        /** v4: daily recovery (sleep, energy score, resting HR) and non-running workouts. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `daily_recovery` (`date` TEXT NOT NULL, `sleepScore` INTEGER, `sleepMinutes` INTEGER, " +
                        "`deepMinutes` INTEGER, `remMinutes` INTEGER, `awakeMinutes` INTEGER, `bedtimeEpochMs` INTEGER, " +
                        "`wakeEpochMs` INTEGER, `energyScore` REAL, `restingHr` INTEGER, PRIMARY KEY(`date`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `other_workouts` (`id` TEXT NOT NULL, `exerciseType` TEXT NOT NULL, `title` TEXT, " +
                        "`startEpochMs` INTEGER NOT NULL, `endEpochMs` INTEGER NOT NULL, `zoneOffsetSec` INTEGER, " +
                        "`durationSec` INTEGER NOT NULL, `distanceM` REAL, `calories` REAL, `meanHeartRate` REAL, " +
                        "`maxHeartRate` REAL, `altitudeGain` REAL, `sourceAppId` TEXT, `hrSeconds` TEXT, PRIMARY KEY(`id`))",
                )
            }
        }

        /** v5: chest-strap (Polar H10) recordings, and which strap a run's heart rate came from. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE runs ADD COLUMN heartRateSource TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `strap_recordings` (`id` TEXT NOT NULL, `deviceId` TEXT NOT NULL, " +
                        "`deviceName` TEXT NOT NULL, `startEpochMs` INTEGER NOT NULL, `endEpochMs` INTEGER NOT NULL, " +
                        "`intervalSec` INTEGER NOT NULL, `bpmCsv` TEXT NOT NULL, `importedEpochMs` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE strap_recordings ADD COLUMN phoneCopy INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE strap_recordings ADD COLUMN rrMsCsv TEXT")
            }
        }

        /** v7: Health Connect detail of other workouts (title, notes, exercises with sets). */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE other_workouts ADD COLUMN detailsJson TEXT")
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "health_analyzer.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .build()
    }
}
