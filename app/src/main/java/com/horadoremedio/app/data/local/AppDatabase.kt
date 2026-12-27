package com.horadoremedio.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        MedicationEntity::class,
        DoseLogEntity::class,
        PrnLogEntity::class,
        PausePeriodEntity::class,
        FamilyMemberEntity::class,
        PendingSyncOpEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun medicationDao(): MedicationDao
    abstract fun doseLogDao(): DoseLogDao
    abstract fun prnLogDao(): PrnLogDao
    abstract fun pausePeriodDao(): PausePeriodDao
    abstract fun familyMemberDao(): FamilyMemberDao
    abstract fun pendingSyncOpDao(): PendingSyncOpDao
}

object DatabaseProvider {
    const val CLOUD_DB_NAME = "hora_do_remedio.db"
    const val DEMO_DB_NAME = "demo_meds.db"

    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE family_members ADD COLUMN alertsMuted INTEGER NOT NULL DEFAULT 0")
        }
    }

    @Volatile
    private var cloudInstance: AppDatabase? = null

    @Volatile
    private var demoInstance: AppDatabase? = null

    fun getDatabase(context: Context, isDemo: Boolean): AppDatabase {
        return if (isDemo) {
            demoInstance ?: synchronized(this) {
                demoInstance ?: build(context.applicationContext, DEMO_DB_NAME).also { demoInstance = it }
            }
        } else {
            cloudInstance ?: synchronized(this) {
                cloudInstance ?: build(context.applicationContext, CLOUD_DB_NAME).also { cloudInstance = it }
            }
        }
    }

    fun inMemoryForTesting(context: Context): AppDatabase =
        Room.inMemoryDatabaseBuilder(context.applicationContext, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    private fun build(context: Context, name: String): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(MIGRATION_1_2)
            .fallbackToDestructiveMigration()
            .build()

    fun closeAll() {
        synchronized(this) {
            cloudInstance?.close()
            demoInstance?.close()
            cloudInstance = null
            demoInstance = null
        }
    }
}
