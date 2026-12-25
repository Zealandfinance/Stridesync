package nz.stridesync.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import nz.stridesync.core.database.dao.ActivityDao
import nz.stridesync.core.database.dao.AthleteAndSyncDao
import nz.stridesync.core.database.dao.PlanningAndEventsDao
import nz.stridesync.core.database.dao.TestsAndRecordsDao
import nz.stridesync.core.database.dao.WellnessAndLoadDao
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.ActivityQuarterEntity
import nz.stridesync.core.database.entity.ActivityStreamBlobEntity
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.DailyLoadSeriesEntity
import nz.stridesync.core.database.entity.DailyWellnessEntity
import nz.stridesync.core.database.entity.FitnessTestResultEntity
import nz.stridesync.core.database.entity.HrZoneHistoryEntity
import nz.stridesync.core.database.entity.InsightFlashcardEntity
import nz.stridesync.core.database.entity.PersonalRecordEntity
import nz.stridesync.core.database.entity.PlannedWorkoutEntity
import nz.stridesync.core.database.entity.RaceEventEntity
import nz.stridesync.core.database.entity.SportMultiplierEntity
import nz.stridesync.core.database.entity.SyncStateEntity
import nz.stridesync.core.database.entity.TestScheduleEntity
import nz.stridesync.core.database.entity.TrainingPlanEntity

@Database(
    entities = [
        AthleteProfileEntity::class,
        HrZoneHistoryEntity::class,
        SportMultiplierEntity::class,
        ActivityEntity::class,
        ActivityQuarterEntity::class,
        ActivityStreamBlobEntity::class,
        DailyWellnessEntity::class,
        DailyLoadSeriesEntity::class,
        TrainingPlanEntity::class,
        PlannedWorkoutEntity::class,
        InsightFlashcardEntity::class,
        SyncStateEntity::class,
        RaceEventEntity::class,
        FitnessTestResultEntity::class,
        PersonalRecordEntity::class,
        TestScheduleEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(DbTypeConverters::class)
abstract class StrideSyncDatabase : RoomDatabase() {

    abstract fun athleteAndSyncDao(): AthleteAndSyncDao
    abstract fun activityDao(): ActivityDao
    abstract fun wellnessAndLoadDao(): WellnessAndLoadDao
    abstract fun planningAndEventsDao(): PlanningAndEventsDao
    abstract fun testsAndRecordsDao(): TestsAndRecordsDao

    companion object {
        const val DATABASE_NAME = "stridesync.db"

        fun create(context: Context): StrideSyncDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                StrideSyncDatabase::class.java,
                DATABASE_NAME,
            )
                .addCallback(SeedCallback())
                .build()
        }

        fun createInMemory(context: Context): StrideSyncDatabase {
            return Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                StrideSyncDatabase::class.java,
            )
                .allowMainThreadQueries()
                .addCallback(SeedCallback())
                .build()
        }

        private class SeedCallback : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                SportMultiplierSeeds.seedSynchronously(db)
            }
        }
    }
}
