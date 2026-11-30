package ua.kpi.tv32.reservecontrol.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        FacilityEntity::class, ReserveUnitEntity::class, OutageEventEntity::class, TelemetryEntity::class,
        AlertEntity::class, AttachmentEntity::class, ScheduleWindowEntity::class, WeatherHourEntity::class,
        AccountEntity::class, AuditEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class ReserveDatabase : RoomDatabase() {
    abstract fun siteDao(): SiteDao
    abstract fun journalDao(): JournalDao
    abstract fun telemetryDao(): TelemetryDao
    abstract fun alertDao(): AlertDao
    abstract fun attachmentDao(): AttachmentDao
    abstract fun planningDao(): PlanningDao
    abstract fun serverDao(): ServerDao

    companion object {
        const val NAME = "reserve.db"

        /** Версія 2: кеш прогнозу погоди та відповідальний, який підтвердив тривогу. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `weather_hours` (`time_ms` INTEGER NOT NULL, `temperature_c` REAL NOT NULL, " +
                        "`wind_ms` REAL NOT NULL, `fetched_at` INTEGER NOT NULL, PRIMARY KEY(`time_ms`))"
                )
                db.execSQL("ALTER TABLE `alerts` ADD COLUMN `handled_by` TEXT")
            }
        }

        fun create(context: Context): ReserveDatabase =
            Room.databaseBuilder(context.applicationContext, ReserveDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
