package com.dpsmpx.dptasker.data

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.migration.Migration
import androidx.room.ColumnInfo
import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.dpsmpx.dptasker.model.TaskLevel
import com.dpsmpx.dptasker.model.TaskRepeat
import kotlinx.coroutines.flow.Flow

/**
 * Свои задачи (D-032). [date] — день срока «2026-10-31», null — без срока; [minute] —
 * минута суток срока, null — без времени; [repeat] — `TaskRepeat.code`. [inCalendar]
 * и [eventId] — свои у телефона: флажок «В календарь» и событие в календаре телефона.
 */
@Entity(tableName = "task")
data class TaskEntity(
    @PrimaryKey val id: String,
    val title: String,
    val note: String,
    val date: String?,
    val minute: Int?,
    val reminder: Int?,
    val repeat: String,
    val done: Boolean,
    val doneAt: Long?,
    val createdAt: Long,
    val inCalendar: Boolean,
    val eventId: Long?,
    /** 0.20.0 (D-033): постоянная, подзадача, сложность и срочность (`TaskLevel`), тихое напоминание. */
    val permanent: Boolean = false,
    val parentId: String? = null,
    val difficulty: String = "NONE",
    val urgency: String = "NONE",
    val remindLate: Boolean = false,
    val remindAfterDays: Int? = null,
    /** Своё у телефона: для какой отметки уже было тихое напоминание. */
    val nudged: Long? = null,
)

/** Отметка «сделано» своей задачи (D-033): когда, мс UTC. */
@Entity(tableName = "task_mark", indices = [Index("taskId")])
data class TaskMarkEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val at: Long,
)

@Dao
interface TaskDao {
    @Query("SELECT * FROM task ORDER BY createdAt")
    fun tasks(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM task ORDER BY createdAt")
    suspend fun allTasks(): List<TaskEntity>

    @Query("SELECT * FROM task WHERE id = :id")
    suspend fun task(id: String): TaskEntity?

    @Upsert
    suspend fun upsertTask(task: TaskEntity)

    @Query("DELETE FROM task WHERE id = :id")
    suspend fun deleteTask(id: String)

    @Query("SELECT * FROM task_mark ORDER BY at")
    fun marks(): Flow<List<TaskMarkEntity>>

    @Query("SELECT * FROM task_mark ORDER BY at")
    suspend fun allMarks(): List<TaskMarkEntity>

    @Query("SELECT * FROM task_mark WHERE taskId = :taskId ORDER BY at")
    suspend fun marksOf(taskId: String): List<TaskMarkEntity>

    @Query("SELECT * FROM task_mark WHERE id = :id")
    suspend fun mark(id: String): TaskMarkEntity?

    @Upsert
    suspend fun upsertMark(mark: TaskMarkEntity)

    @Query("DELETE FROM task_mark WHERE id = :id")
    suspend fun deleteMark(id: String)
@Query("DELETE FROM task_mark WHERE taskId = :taskId")
    suspend fun deleteMarksOf(taskId: String)
}

@Database(entities = [TaskEntity::class, TaskMarkEntity::class, GoalEntity::class, GoalLinkEntity::class], version = 2, exportSchema = false)
abstract class TaskDatabase : RoomDatabase() {
    abstract fun dao(): TaskDao
    abstract fun goals(): GoalDao

    companion object {
        /**
         * Хранилище устройства: напоминания ставятся и до первой разблокировки.
         * Без fallbackToDestructiveMigration: при повышении версии нужны явные Migration,
         * иначе Room упадёт при старте вместо молчаливого удаления всех задач и целей.
         */
        fun open(context: Context): TaskDatabase =
            Room.databaseBuilder(
                context.createDeviceProtectedStorageContext(),
                TaskDatabase::class.java,
                "tasker.db",
            ).addMigrations(ADD_GOAL_NUMBERS).build()
    }
}

/** Цель; [deadline] — день (epochDay). */
@Entity(tableName = "goal")
data class GoalEntity(
    @PrimaryKey val id: String,
    val title: String,
    val deadline: Long?,
    val createdAt: Long,
    /** Числовая цель («12 книг»); 0 — без числа. */
    @ColumnInfo(defaultValue = "0") val target: Int = 0,
    @ColumnInfo(defaultValue = "0") val progress: Int = 0,
)

/** Задача относится не больше чем к одной цели. */
@Entity(tableName = "goal_link")
data class GoalLinkEntity(@PrimaryKey val taskId: String, val goalId: String)

@Dao
interface GoalDao {
    @Query("SELECT * FROM goal ORDER BY createdAt")
    fun goals(): Flow<List<GoalEntity>>

    @Query("SELECT * FROM goal ORDER BY createdAt")
    suspend fun allGoals(): List<GoalEntity>

    @Query("SELECT * FROM goal_link")
    fun links(): Flow<List<GoalLinkEntity>>

    @Query("SELECT * FROM goal_link")
    suspend fun allLinks(): List<GoalLinkEntity>

    @Upsert
    suspend fun save(goal: GoalEntity)

    @Upsert
    suspend fun link(link: GoalLinkEntity)

    @Query("DELETE FROM goal_link WHERE taskId = :taskId")
    suspend fun unlink(taskId: String)

    @Query("DELETE FROM goal_link WHERE goalId = :id")
    suspend fun unlinkGoal(id: String)

    @Query("DELETE FROM goal WHERE id = :id")
    suspend fun delete(id: String)
}

private val ADD_GOAL_NUMBERS = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `goal` ADD COLUMN `target` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `goal` ADD COLUMN `progress` INTEGER NOT NULL DEFAULT 0")
    }
}
