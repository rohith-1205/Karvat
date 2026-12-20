package karvat.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SessionEntity::class,
        CareEventEntity::class,
        AlertEntity::class,
        ObservationMinuteEntity::class,
        PerfSampleEntity::class
    ],
    version = KarvatDb.SCHEMA_VERSION,
    exportSchema = false
)
abstract class KarvatDb : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun careEventDao(): CareEventDao
    abstract fun alertDao(): AlertDao
    abstract fun observationMinuteDao(): ObservationMinuteDao
    abstract fun perfSampleDao(): PerfSampleDao

    companion object {
        const val SCHEMA_VERSION = 4
        private const val DB_NAME = "karvat.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE perf_sample ADD COLUMN isCharging INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE perf_sample ADD COLUMN thermalStatusName TEXT NOT NULL DEFAULT 'n/a'")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE care_event ADD COLUMN previousDurationMs INTEGER")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val defaultId = LEGACY_PATIENT_ID
                db.execSQL("ALTER TABLE care_event ADD COLUMN patientId TEXT NOT NULL DEFAULT '$defaultId'")
                db.execSQL("ALTER TABLE care_event ADD COLUMN caregiverName TEXT")
                db.execSQL("ALTER TABLE alert ADD COLUMN patientId TEXT NOT NULL DEFAULT '$defaultId'")
                db.execSQL("ALTER TABLE observation_minute ADD COLUMN patientId TEXT NOT NULL DEFAULT '$defaultId'")
                db.execSQL("ALTER TABLE perf_sample ADD COLUMN patientId TEXT NOT NULL DEFAULT '$defaultId'")
            }
        }

        @Volatile
        private var instance: KarvatDb? = null

        fun getInstance(context: Context): KarvatDb =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    KarvatDb::class.java,
                    DB_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { instance = it }
            }
    }
}
