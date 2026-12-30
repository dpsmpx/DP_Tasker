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
import com.dpsmpx.dptasker.model.Schedule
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
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    val plan: String? = null,
    val completionId: String? = null,
    @ColumnInfo(defaultValue = "''") val revision: String = "",
)

/** Отметка «сделано» своей задачи (D-033): когда, мс UTC. */
@Entity(tableName = "task_mark", indices = [Index("taskId")])
data class TaskMarkEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val at: Long,
    val seconds: Long? = null,
    val planned: Int? = null,
    val title: String? = null,
    val day: String? = null,
    val byDay: String? = null,
)

data class PlanTaskRevision(val id: String, val revision: String)

@Dao
interface TaskDao {
    @Query("SELECT * FROM timer WHERE id = 1")
    fun timer(): Flow<TimerEntity?>
    @Query("SELECT * FROM timer WHERE id = 1")
    suspend fun activeTimer(): TimerEntity?
    @Upsert suspend fun setTimer(timer: TimerEntity)
    @Query("DELETE FROM timer WHERE taskId = :task")
    suspend fun clearTimer(task: String)

    @Query("SELECT * FROM day_plan WHERE day BETWEEN :first AND :last ORDER BY day")
    fun observePlans(first: Long, last: Long): Flow<List<SavedDay>>

    @Query("SELECT day FROM day_plan WHERE day BETWEEN :first AND :last ORDER BY day")
    fun plannedDays(first: Long, last: Long): Flow<List<Long>>

    @Query("SELECT * FROM day_plan WHERE day BETWEEN :first AND :last ORDER BY day")
    suspend fun plans(first: Long, last: Long): List<SavedDay>

    @Query("SELECT * FROM day_plan WHERE day >= :first ORDER BY day LIMIT :limit")
    suspend fun planPage(first: Long, limit: Int): List<SavedDay>

    @Upsert
    suspend fun setPlan(plan: SavedDay)

    @Query("DELETE FROM day_plan WHERE day = :day")
    suspend fun clearPlan(day: Long)

    @Query("SELECT id, revision FROM task WHERE id IN (:ids) AND archived = 0 AND done = 0 AND plan IS NOT NULL")
    suspend fun planTaskRevisions(ids: List<String>): List<PlanTaskRevision>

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

@Database(entities = [TaskEntity::class, TaskMarkEntity::class, GoalEntity::class, GoalLinkEntity::class, MeterEntity::class, MeterLink::class, TimerEntity::class, SavedDay::class], version = 5, exportSchema = false)
abstract class TaskDatabase : RoomDatabase() {
    abstract fun dao(): TaskDao
    abstract fun goals(): GoalDao

    companion object {
        /** Room copies the legacy file on its IO thread, then applies the normal migrations. */
        fun open(context: Context): TaskDatabase {
            check(context.getSystemService(android.os.UserManager::class.java).isUserUnlocked)
            val builder = Room.databaseBuilder(context, TaskDatabase::class.java, "private-tasker.db")
                .addMigrations(ADD_GOAL_NUMBERS, ADD_PLANNING, ADD_TASK_IDENTITY, INDEX_PLANS_BY_DATE)
            val device = context.createDeviceProtectedStorageContext()
            val oldName = "tasker.db"
            val old = device.getDatabasePath(oldName)
            if (old.exists()) {
                builder.createFromInputStream {
                    // This is the only opener of the legacy DB. Include transactions still in
                    // its WAL. Never use Android's default delete-on-corruption handler here.
                    android.database.sqlite.SQLiteDatabase.openDatabase(
                        old.absolutePath, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE,
                        android.database.DatabaseErrorHandler { /* retain original for recovery */ },
                    ).use { db ->
                        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use {
                            check(it.moveToFirst() && it.getInt(0) == 0) { "Не удалось перенести журнал базы" }
                        }
                    }
                    check(java.io.File(old.path + "-wal").length() == 0L)
                    old.inputStream()
                }
                builder.addCallback(object : RoomDatabase.Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        // An interrupted copy or a failed migration leaves the source in place.
                        db.query("PRAGMA quick_check").use {
                            check(it.moveToFirst() && it.getString(0) == "ok")
                        }
                        device.deleteDatabase(oldName)
                    }
                })
            }
            return builder.build()
        }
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
    @ColumnInfo(defaultValue = "0") val daily: Boolean = false,
)

@Entity(tableName = "goal_link", primaryKeys = ["taskId", "goalId"])
data class GoalLinkEntity(val taskId: String, val goalId: String)

@Dao
interface GoalDao {
    @Query("UPDATE goal SET progress = min(2147483647, max(0, progress + :delta)) WHERE id = :id AND daily = 0 AND target > 0")
    suspend fun adjustProgress(id: String, delta: Int)


    @Query("DELETE FROM goal_link WHERE taskId = :task AND goalId = :goal")
    suspend fun unlinkPair(task: String, goal: String)

    @Query("SELECT * FROM meter ORDER BY title")
    fun meters(): Flow<List<MeterEntity>>
    @Query("SELECT * FROM meter")
    suspend fun allMeters(): List<MeterEntity>
    @Upsert suspend fun saveMeter(m: MeterEntity)
    @Query("DELETE FROM meter WHERE id = :id")
    suspend fun deleteMeter(id: String)
    @Query("SELECT * FROM meter_link")
    fun meterLinks(): Flow<List<MeterLink>>
    @Query("SELECT * FROM meter_link")
    suspend fun allMeterLinks(): List<MeterLink>
    @Query("DELETE FROM meter_link WHERE taskId = :id")
    suspend fun unlinkMeters(id: String)
    @Query("DELETE FROM meter_link WHERE meterId = :id")
    suspend fun clearMeter(id: String)
    @Upsert suspend fun connect(link: MeterLink)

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

    @Query("UPDATE goal SET title = :title, deadline = :deadline, target = :target, daily = :daily, progress = COALESCE(:progress, progress) WHERE id = :id")
    suspend fun edit(id: String, title: String, deadline: Long?, target: Int, daily: Boolean, progress: Int?): Int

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

@Entity(tableName = "meter")
data class MeterEntity(
    @PrimaryKey val id: String, val title: String, val base: Int, val min: Int, val max: Int,
    val low: Int, val high: Int, val day: Long,
) {
    fun model(ids: List<String>) = com.dpsmpx.dptasker.model.Meter(id,title,base,min,max,low,high,day,ids)
}

@Entity(tableName = "meter_link", primaryKeys = ["taskId", "meterId"])
data class MeterLink(val taskId: String, val meterId: String)

@Entity(tableName = "timer")
data class TimerEntity(
    val taskId: String, val elapsed: Long, val start: Long?, val boot: Int,
    val byDay: String? = null,
    @PrimaryKey val id: Int = 1,
) {
    fun millis(now: Long, currentBoot: Int): Long =
        elapsed + if (boot == currentBoot && start != null) (now - start).coerceAtLeast(0L) else 0L
}

@Entity(tableName = "day_plan")
data class SavedDay(@PrimaryKey val day: Long, val value: String) {
    fun schedule(): Schedule = Schedule.decode(value).also { check(it.date.toEpochDay() == day) }
}

private val ADD_PLANNING = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE task ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE task ADD COLUMN plan TEXT")
        db.execSQL("ALTER TABLE task_mark ADD COLUMN seconds INTEGER")
        db.execSQL("ALTER TABLE task_mark ADD COLUMN planned INTEGER")
        db.execSQL("ALTER TABLE task_mark ADD COLUMN title TEXT")
        db.execSQL("ALTER TABLE task_mark ADD COLUMN day TEXT")
        db.execSQL("ALTER TABLE task_mark ADD COLUMN byDay TEXT")
        db.execSQL("ALTER TABLE goal ADD COLUMN daily INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE goal_link RENAME TO old_goal_link")
        db.execSQL("CREATE TABLE goal_link (taskId TEXT NOT NULL, goalId TEXT NOT NULL, PRIMARY KEY(taskId, goalId))")
        db.execSQL("INSERT INTO goal_link SELECT taskId,goalId FROM old_goal_link")
        db.execSQL("DROP TABLE old_goal_link")
        db.execSQL("CREATE TABLE meter (id TEXT NOT NULL PRIMARY KEY,title TEXT NOT NULL,base INTEGER NOT NULL,min INTEGER NOT NULL,max INTEGER NOT NULL,low INTEGER NOT NULL,high INTEGER NOT NULL,day INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE meter_link (taskId TEXT NOT NULL,meterId TEXT NOT NULL,PRIMARY KEY(taskId,meterId))")
        db.execSQL("CREATE TABLE timer (id INTEGER NOT NULL PRIMARY KEY,taskId TEXT NOT NULL,elapsed INTEGER NOT NULL,start INTEGER,boot INTEGER NOT NULL,byDay TEXT)")
        db.execSQL("CREATE TABLE day_plan (id INTEGER NOT NULL PRIMARY KEY,value TEXT NOT NULL)")
    }
}

private val ADD_TASK_IDENTITY = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE task ADD COLUMN completionId TEXT")
        db.execSQL("ALTER TABLE task ADD COLUMN revision TEXT NOT NULL DEFAULT ''")
        // A missing or ambiguous match must never authorize deletion of history.
        db.execSQL("UPDATE task SET completionId = (SELECT CASE WHEN COUNT(*) = 1 THEN MIN(id) END FROM task_mark WHERE taskId = task.id AND at = task.doneAt) WHERE done = 1")
    }
}

private val INDEX_PLANS_BY_DATE = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE day_plan RENAME TO single_day_plan")
        db.execSQL("CREATE TABLE day_plan (day INTEGER NOT NULL PRIMARY KEY, value TEXT NOT NULL)")
        // The old key was always 1. Read the actual local date without requiring SQLite JSON1.
        db.query("SELECT value FROM single_day_plan").use { cursor ->
            while (cursor.moveToNext()) {
                val value = cursor.getString(0)
                val day = Schedule.decode(value).date.toEpochDay()
                db.execSQL("INSERT INTO day_plan(day, value) VALUES(?, ?)", arrayOf(day, value))
            }
        }
        db.execSQL("DROP TABLE single_day_plan")
    }
}
