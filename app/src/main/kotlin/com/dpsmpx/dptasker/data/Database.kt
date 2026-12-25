package com.dpsmpx.dptasker.data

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

@Database(entities = [TaskEntity::class, TaskMarkEntity::class], version = 1, exportSchema = true)
abstract class TaskDatabase : RoomDatabase() {
    abstract fun dao(): TaskDao

    companion object {
        /** Хранилище устройства: напоминания ставятся и до первой разблокировки. */
        fun open(context: Context): TaskDatabase =
            Room.databaseBuilder(context.createDeviceProtectedStorageContext(), TaskDatabase::class.java, "dptasker.db").build()
    }
}
