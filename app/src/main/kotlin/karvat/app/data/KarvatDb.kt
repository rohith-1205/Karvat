package karvat.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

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
        const val SCHEMA_VERSION = 1
        private const val DB_NAME = "karvat.db"

        @Volatile
        private var instance: KarvatDb? = null

        fun getInstance(context: Context): KarvatDb =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    KarvatDb::class.java,
                    DB_NAME
                ).build().also { instance = it }
            }
    }
}
