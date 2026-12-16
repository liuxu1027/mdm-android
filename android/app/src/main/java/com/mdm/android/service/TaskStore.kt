package com.mdm.android.service

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.SystemClock
import uniffi.mdm_android.DownloadKind
import uniffi.mdm_android.DownloadState
import uniffi.mdm_android.DownloadTask
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 任务列表持久化：把任务记录存进应用私有目录的 SQLite 库，
 * 退出、重启、进程被杀后重进，列表还在（和 1DM 一样）。
 * 恢复的任务一律是“已暂停”，由用户点“继续”再下。
 */
class TaskStore(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    private val appContext = context.applicationContext

    // 所有写操作串在一根单线程上，避免并发写乱序。
    private val writer = Executors.newSingleThreadExecutor()
    private val writeLock = Any()
    private val throttleLock = Any()
    private val createdAtById = ConcurrentHashMap<String, Long>()

    @Volatile
    private var lastSavedAtMs = 0L

    @Volatile
    private var lastSignature: String? = null

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE $TABLE (" +
                "id TEXT PRIMARY KEY, " +
                "title TEXT NOT NULL, " +
                "source_url TEXT NOT NULL, " +
                "save_path TEXT NOT NULL, " +
                "kind TEXT NOT NULL, " +
                "state TEXT NOT NULL, " +
                "total_bytes INTEGER NOT NULL, " +
                "downloaded_bytes INTEGER NOT NULL, " +
                "error_message TEXT, " +
                "selected_files TEXT, " +
                "created_at INTEGER NOT NULL DEFAULT 0)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE $TABLE ADD COLUMN created_at INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE $TABLE ADD COLUMN selected_files TEXT")
        }
    }

    /** 读出全部已保存的任务记录（启动恢复用）。 */
    fun loadAll(): List<DownloadTask> {
        val out = mutableListOf<DownloadTask>()
        val db = readableDatabase
        val c = db.query(TABLE, null, null, null, null, null, null)
        c.use {
            val iId = it.getColumnIndexOrThrow("id")
            val iTitle = it.getColumnIndexOrThrow("title")
            val iUrl = it.getColumnIndexOrThrow("source_url")
            val iPath = it.getColumnIndexOrThrow("save_path")
            val iKind = it.getColumnIndexOrThrow("kind")
            val iState = it.getColumnIndexOrThrow("state")
            val iTotal = it.getColumnIndexOrThrow("total_bytes")
            val iDone = it.getColumnIndexOrThrow("downloaded_bytes")
            val iErr = it.getColumnIndexOrThrow("error_message")
            val iSelected = it.getColumnIndexOrThrow("selected_files")
            val iCreatedAt = it.getColumnIndexOrThrow("created_at")
            while (it.moveToNext()) {
                createdAtById[it.getString(iId)] = it.getLong(iCreatedAt)
                val kind = kindFromString(it.getString(iKind)) ?: continue
                val state = stateFromString(it.getString(iState))
                // 选中文件索引逗号分隔存着；空或缺失 = 全下（老库行没有这列值）。
                val selectedFiles = it.getString(iSelected)
                    ?.split(",")
                    ?.mapNotNull { s -> s.trim().toUIntOrNull() }
                    ?.takeIf { list -> list.isNotEmpty() }
                out.add(
                    DownloadTask(
                        id = it.getString(iId),
                        title = it.getString(iTitle),
                        sourceUrl = it.getString(iUrl),
                        savePath = it.getString(iPath),
                        kind = kind,
                        state = state,
                        totalBytes = it.getLong(iTotal).toULong(),
                        downloadedBytes = it.getLong(iDone).toULong(),
                        speedBytesPerSec = 0u,
                        uploadSpeedBytesPerSec = 0u,
                        activeConnections = 0u,
                        // 分片数是运行时数据，不进库：恢复时先 0，继续下载后由引擎再报。
                        completedSegments = 0u,
                        totalSegments = 0u,
                        selectedFiles = selectedFiles,
                        errorMessage = it.getString(iErr)
                    )
                )
            }
        }
        return out
    }

    @Synchronized
    fun creationTimes(): Map<String, Long> = createdAtById.toMap()

    fun noteTaskCreated(id: String, createdAt: Long = System.currentTimeMillis()) {
        createdAtById[id] = createdAt
    }

    /**
     * 任务快照落盘：任务增减、状态变化时立刻写（同步，调用方是引擎回调线程）；
     * 只有进度数字变化时节流到 2 秒写一次（异步）。
     */
    fun saveThrottled(tasks: List<DownloadTask>) {
        DownloadTaskTiming.recordTaskStates(appContext, tasks)
        // 签名里要带上所有“只变它自己、不变状态/标题/路径”的字段，
        // 否则这类变化不会触发即时落盘，要等 2 秒进度节流才写。
        // error_message：失败原因文本变了（比如失败后被清掉）也要立刻写库。
        // source_url：“更新链接”只改地址，状态也变，但地址本身也要进签名。
        // selectedFiles：磁力选中列表变了也要立刻写库（虽然一般是建任务时就定好）。
        val snapshot = tasks.toList()
        val sig = snapshot.sortedBy { it.id }
            .joinToString("|") { "${it.id}:${it.state.name}:${it.title}:${it.savePath}:${it.errorMessage}:${it.sourceUrl}:${it.selectedFiles?.joinToString(",").orEmpty()}" }
        val now = SystemClock.elapsedRealtime()
        val shouldSyncSave: Boolean
        synchronized(throttleLock) {
            if (sig != lastSignature) {
                lastSignature = sig
                lastSavedAtMs = now
                shouldSyncSave = true
            } else if (now - lastSavedAtMs >= PROGRESS_SAVE_INTERVAL_MS) {
                lastSavedAtMs = now
                shouldSyncSave = false
            } else {
                return
            }
        }
        if (shouldSyncSave) {
            saveAllInternal(snapshot)
        } else if (!writer.isShutdown) {
            writer.execute { saveAllInternal(snapshot) }
        }
    }

    /** 退出/销毁前立刻落盘（同步写，保证数据进了库才走）。 */
    fun saveNow(tasks: List<DownloadTask>) {
        DownloadTaskTiming.recordTaskStates(appContext, tasks)
        val snapshot = tasks.toList()
        synchronized(throttleLock) {
            lastSavedAtMs = SystemClock.elapsedRealtime()
            lastSignature = snapshot.sortedBy { it.id }
                .joinToString("|") { "${it.id}:${it.state.name}:${it.title}:${it.savePath}:${it.errorMessage}:${it.sourceUrl}:${it.selectedFiles?.joinToString(",").orEmpty()}" }
        }
        saveAllInternal(snapshot)
    }

    private fun saveAllInternal(tasks: List<DownloadTask>) {
        synchronized(writeLock) {
            val db = writableDatabase
            db.beginTransaction()
            try {
                for (t in tasks) {
                    val v = ContentValues().apply {
                        put("id", t.id)
                        put("title", t.title)
                        put("source_url", t.sourceUrl)
                        put("save_path", t.savePath)
                        put("kind", t.kind.name)
                        put("state", t.state.name)
                        put("total_bytes", t.totalBytes.toLong())
                        put("downloaded_bytes", t.downloadedBytes.toLong())
                        put("error_message", t.errorMessage)
                        put("selected_files", t.selectedFiles?.joinToString(",") { it.toString() })
                        put("created_at", createdAtById.computeIfAbsent(t.id) { System.currentTimeMillis() })
                    }
                    db.insertWithOnConflict(TABLE, null, v, SQLiteDatabase.CONFLICT_REPLACE)
                }
                if (tasks.isEmpty()) {
                    db.delete(TABLE, null, null)
                } else {
                    val keepIds = tasks.mapTo(HashSet(tasks.size)) { it.id }
                    val toDelete = mutableListOf<String>()
                    db.rawQuery("SELECT id FROM $TABLE", null).use { c ->
                        while (c.moveToNext()) {
                            val existingId = c.getString(0)
                            if (existingId !in keepIds) toDelete.add(existingId)
                        }
                    }
                    toDelete.chunked(500).forEach { batch ->
                        val placeholders = batch.joinToString(",") { "?" }
                        db.delete(TABLE, "id IN ($placeholders)", batch.toTypedArray())
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            val retainedIds = tasks.mapTo(mutableSetOf()) { it.id }
            createdAtById.keys.removeIf { it !in retainedIds }
        }
    }

    private fun kindFromString(s: String?): DownloadKind? =
        DownloadKind.values().firstOrNull { it.name == s }

    private fun stateFromString(s: String?): DownloadState =
        when (val parsed = DownloadState.values().firstOrNull { it.name == s }) {
            DownloadState.DOWNLOADING, DownloadState.QUEUED, null -> DownloadState.PAUSED
            else -> parsed
        }

    override fun close() {
        writer.shutdown()
        super.close()
    }

    companion object {
        private const val DB_NAME = "mdm_tasks.db"
        private const val DB_VERSION = 3
        private const val TABLE = "tasks"
        private const val PROGRESS_SAVE_INTERVAL_MS = 2000L
    }
}
