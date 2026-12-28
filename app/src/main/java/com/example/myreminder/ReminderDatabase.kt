package com.example.myreminder

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Dao
interface ReminderDao {
    @Query("SELECT * FROM categories ORDER BY id ASC")
    fun getAllCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY id ASC")
    suspend fun getAllCategoriesSync(): List<CategoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategory(category: CategoryEntity): Long

    @Update
    suspend fun updateCategory(category: CategoryEntity)

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun deleteCategoryById(id: Long)

    @Query("UPDATE reminders SET categoryId = :toCategoryId WHERE categoryId = :fromCategoryId")
    suspend fun moveRemindersToCategory(fromCategoryId: Long, toCategoryId: Long)

    @Query("SELECT * FROM reminders WHERE isDeleted = 0 AND isCompleted = 0 ORDER BY CASE WHEN triggerTimeMillis IS NULL THEN 1 ELSE 0 END, triggerTimeMillis ASC, createdAtMillis DESC")
    fun getActiveReminders(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE isDeleted = 0 AND isCompleted = 1 ORDER BY completedAtMillis DESC, lastModifiedMillis DESC")
    fun getCompletedReminders(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE isDeleted = 1 ORDER BY deletedAtMillis DESC, lastModifiedMillis DESC")
    fun getDeletedReminders(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE isDeleted = 0 AND isCompleted = 0 ORDER BY CASE WHEN triggerTimeMillis IS NULL THEN 1 ELSE 0 END, triggerTimeMillis ASC, createdAtMillis DESC")
    suspend fun getActiveRemindersSync(): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE isDeleted = 0 AND isCompleted = 0 AND triggerTimeMillis IS NOT NULL ORDER BY triggerTimeMillis ASC")
    suspend fun getAllScheduledRemindersSync(): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE id = :id LIMIT 1")
    suspend fun getReminderById(id: Long): ReminderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReminder(reminder: ReminderEntity): Long

    @Update
    suspend fun updateReminder(reminder: ReminderEntity)

    @Delete
    suspend fun deleteReminder(reminder: ReminderEntity)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM reminders WHERE isDeleted = 1")
    suspend fun emptyRecycleBin()

    @Query("DELETE FROM reminders WHERE isDeleted = 0 AND isCompleted = 1")
    suspend fun deleteAllCompleted()

    @Query("DELETE FROM reminders WHERE isDeleted = 0 AND isCompleted = 1 AND completedAtMillis > 0 AND completedAtMillis < :cutoffMillis")
    suspend fun purgeOldCompletedReminders(cutoffMillis: Long)

    @Query("DELETE FROM reminders WHERE isDeleted = 1 AND deletedAtMillis > 0 AND deletedAtMillis < :cutoffMillis")
    suspend fun purgeOldDeletedReminders(cutoffMillis: Long)
}

@Database(
    entities = [ReminderEntity::class, CategoryEntity::class],
    version = 6,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class ReminderDatabase : RoomDatabase() {
    abstract fun reminderDao(): ReminderDao

    companion object {
        @Volatile
        private var INSTANCE: ReminderDatabase? = null

        private fun hasColumn(db: SupportSQLiteDatabase, table: String, column: String): Boolean {
            db.query("PRAGMA table_info($table)").use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIdx >= 0 && cursor.getString(nameIdx) == column) {
                        return true
                    }
                }
            }
            return false
        }

        /** Several heads-up alerts per reminder. Keeps any single heads-up already saved. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "reminders", "alertLeadsCsv")) {
                    db.execSQL("ALTER TABLE reminders ADD COLUMN alertLeadsCsv TEXT")
                }
                if (hasColumn(db, "reminders", "alertLeadMinutes")) {
                    db.execSQL("UPDATE reminders SET alertLeadsCsv = CAST(alertLeadMinutes AS TEXT) WHERE alertLeadMinutes IS NOT NULL AND (alertLeadsCsv IS NULL OR alertLeadsCsv = '')")
                }
            }
        }

        /** Adds the per-reminder heads-up time without touching any existing reminders. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "reminders", "alertLeadMinutes")) {
                    db.execSQL("ALTER TABLE reminders ADD COLUMN alertLeadMinutes INTEGER")
                }
            }
        }

        /** Adds the per-reminder "ring during Do Not Disturb" flag, keeping existing reminders. */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "reminders", "bypassDnd")) {
                    db.execSQL("ALTER TABLE reminders ADD COLUMN bypassDnd INTEGER NOT NULL DEFAULT 0")
                }
            }
        }

        fun getInstance(context: Context): ReminderDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    ReminderDatabase::class.java,
                    "my_reminder_db"
                )
                    .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .fallbackToDestructiveMigration()
                    .addCallback(object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            super.onCreate(db)
                            CoroutineScope(Dispatchers.IO).launch {
                                INSTANCE?.reminderDao()?.let { dao ->
                                    dao.insertCategory(CategoryEntity(id = 1L, name = "My reminders", colorHex = 0xFFFF9800, iconType = "BELL"))
                                    dao.insertCategory(CategoryEntity(id = 2L, name = "Personal", colorHex = 0xFF1976D2, iconType = "BELL"))
                                    dao.insertCategory(CategoryEntity(id = 3L, name = "Work", colorHex = 0xFF2E7D32, iconType = "CHECK"))
                                    dao.insertCategory(CategoryEntity(id = 4L, name = "Shopping", colorHex = 0xFF8E24AA, iconType = "CHECK"))
                                }
                            }
                        }
                    })
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
