package com.dpsmpx.dptasker.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.UserManager
import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.dpsmpx.dptasker.data.TaskRepository
import com.dpsmpx.dptasker.model.AutoBackupFiles
import com.dpsmpx.dptasker.model.TaskBackup
import com.dpsmpx.dptasker.model.TaskBackupFormat
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Автокопия: файл экспорта в выбранную человеком папку, по одному на день. */
class AutoBackup(private val context: Context, private val repository: TaskRepository) {
    data class State(val folder: String? = null, val savedAt: Long? = null, val failed: Boolean = false)

    private val store = context.getSharedPreferences("autobackup", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(read())
    val state: StateFlow<State> = mutable
    private val mutex = Mutex()

    fun choose(folder: Uri) {
        release()
        runCatching { context.contentResolver.takePersistableUriPermission(folder, FLAGS) }
        store.edit().clear().putString("folder", folder.toString()).apply()
        mutable.value = read()
    }

    fun disable() {
        release()
        store.edit().clear().apply()
        mutable.value = read()
    }

    /**
     * Записать копию за сегодня. null — писать нечего или некуда: пустую базу не
     * пишем, чтобы не затереть хорошую копию.
     */
    suspend fun run(): Boolean? = mutex.withLock {
        val folder = mutable.value.folder?.toUri() ?: return@withLock null
        if (context.getSystemService(UserManager::class.java)?.isUserUnlocked == false) return@withLock null
        val ok = try {
            val backup = repository.exportAll()
            if (backup.tasks.isEmpty() && backup.goals.isEmpty() && backup.meters.isEmpty() &&
                backup.marks.isEmpty() && backup.schedules.isEmpty()
            ) return@withLock null
            write(folder, backup)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        // Пока писали, папку могли сменить или выключить копии.
        if (mutable.value.folder == folder.toString()) {
            val edit = store.edit().putBoolean("failed", !ok)
            if (ok) edit.putLong("savedAt", System.currentTimeMillis())
            edit.apply()
            mutable.value = read()
        }
        ok
    }

    private fun write(tree: Uri, backup: TaskBackup) {
        val resolver = context.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        fun document(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)

        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
        val files = requireNotNull(resolver.query(children, columns, null, null, null)).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) {
                    if (cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                    val name = cursor.getString(1) ?: continue
                    put(name, cursor.getString(0))
                }
            }
        }

        val prefix = if (context.packageName.endsWith(".debug")) "debug-" else ""
        // A provider need not offer atomic rename. Never truncate the known-good file.
        val generation = AutoBackupFiles.generation(LocalDate.now())
        val target = requireNotNull(
            DocumentsContract.createDocument(resolver, document(rootId), TaskBackupFormat.MIME, prefix + generation)
        )
        check(DocumentsContract.getDocumentId(target) !in files.values)
        try {
            TaskBackupFormat.writeVerified(
                backup,
                Instant.now(),
                { requireNotNull(resolver.openOutputStream(target, "wt")) },
                { requireNotNull(resolver.openInputStream(target)) },
            )
        } catch (failure: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, target) }
            throw failure
        }
        if (mutable.value.folder != tree.toString()) return
        val names = files.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
        for (old in AutoBackupFiles.stale(names + generation, verified = generation)) {
            val id = files[prefix + old] ?: continue
            runCatching { DocumentsContract.deleteDocument(resolver, document(id)) }
        }
    }

    private fun release() {
        val old = store.getString("folder", null) ?: return
        runCatching { context.contentResolver.releasePersistableUriPermission(old.toUri(), FLAGS) }
    }

    private fun read() = State(
        folder = store.getString("folder", null),
        savedAt = if (store.contains("savedAt")) store.getLong("savedAt", 0L) else null,
        failed = store.getBoolean("failed", false),
    )

    private companion object {
        const val FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
