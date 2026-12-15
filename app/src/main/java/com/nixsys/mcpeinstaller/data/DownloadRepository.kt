package com.nixsys.mcpeinstaller.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Persistent single-device queue and download history. */
data class DownloadRecord(
    val id: Long,
    val channel: ReleaseChannel,
    val version: String,
    val variant: Int,
    val status: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val apkPath: String?,
    val error: String?,
    val createdAt: Long,
    val updatedAt: Long
) {
    val displayVersion: String get() = "${channel.label} $version · v$variant"
}

object DownloadRepository {
    const val QUEUED = "queued"
    const val DOWNLOADING = "downloading"
    const val PAUSED = "paused"
    const val COMPLETED = "completed"
    const val FAILED = "failed"
    const val CANCELLED = "cancelled"
    const val INSTALLER_OPENED = "installer_opened"

    private const val DB_NAME = "mcpe_installer.db"
    private const val DB_VERSION = 1
    private const val TABLE = "download_records"

    private class Helper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE $TABLE (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    channel TEXT NOT NULL,
                    version TEXT NOT NULL,
                    variant INTEGER NOT NULL,
                    status TEXT NOT NULL,
                    downloaded_bytes INTEGER NOT NULL DEFAULT 0,
                    total_bytes INTEGER NOT NULL DEFAULT 0,
                    apk_path TEXT,
                    error TEXT,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                )""".trimIndent()
            )
            db.execSQL("CREATE INDEX idx_download_status_created ON $TABLE(status, created_at)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // Versioned migrations belong here. Never discard the user's history implicitly.
        }
    }

    @Volatile
    private var helper: Helper? = null

    private fun db(context: Context): SQLiteDatabase {
        val instance = helper ?: synchronized(this) {
            helper ?: Helper(context.applicationContext).also { helper = it }
        }
        return instance.writableDatabase
    }

    @Synchronized
    fun enqueue(context: Context, query: ParsedQuery, variant: Int): Long {
        require(variant in 1..9)
        val database = db(context)
        val existing = database.query(
            TABLE,
            arrayOf("id"),
            "channel=? AND version=? AND variant=? AND status IN (?,?)",
            arrayOf(query.channel.prefix, query.version, variant.toString(), QUEUED, DOWNLOADING),
            null, null, "created_at ASC", "1"
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
        if (existing != null) return existing

        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("channel", query.channel.prefix)
            put("version", query.version)
            put("variant", variant)
            put("status", QUEUED)
            put("created_at", now)
            put("updated_at", now)
        }
        return database.insertOrThrow(TABLE, null, values)
    }

    @Synchronized
    fun nextQueued(context: Context): DownloadRecord? {
        return db(context).query(
            TABLE, null, "status=?", arrayOf(QUEUED), null, null, "created_at ASC, id ASC", "1"
        ).use { cursor -> if (cursor.moveToFirst()) cursor.toRecord() else null }
    }

    @Synchronized
    fun getAll(context: Context, limit: Int = 100): List<DownloadRecord> {
        return db(context).query(
            TABLE, null, null, null, null, null, "created_at DESC, id DESC", limit.coerceIn(1, 500).toString()
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.toRecord()) }
        }
    }

    @Synchronized
    fun updateStatus(
        context: Context,
        id: Long,
        status: String,
        error: String? = null,
        apkPath: String? = null
    ) {
        val values = ContentValues().apply {
            put("status", status)
            put("error", error)
            if (apkPath != null) put("apk_path", apkPath)
            put("updated_at", System.currentTimeMillis())
        }
        db(context).update(TABLE, values, "id=?", arrayOf(id.toString()))
    }

    @Synchronized
    fun updateProgress(context: Context, id: Long, downloaded: Long, total: Long) {
        val values = ContentValues().apply {
            put("downloaded_bytes", downloaded.coerceAtLeast(0L))
            put("total_bytes", total.coerceAtLeast(0L))
            put("updated_at", System.currentTimeMillis())
        }
        db(context).update(TABLE, values, "id=?", arrayOf(id.toString()))
    }

    @Synchronized
    fun requeue(context: Context, id: Long): Boolean {
        val record = getById(context, id) ?: return false
        if (record.status !in setOf(PAUSED, FAILED, CANCELLED)) return false
        val values = ContentValues().apply {
            put("status", QUEUED)
            putNull("error")
            put("updated_at", System.currentTimeMillis())
        }
        return db(context).update(TABLE, values, "id=?", arrayOf(id.toString())) > 0
    }

    @Synchronized
    fun remove(context: Context, id: Long): Boolean {
        return db(context).delete(TABLE, "id=? AND status<>?", arrayOf(id.toString(), DOWNLOADING)) > 0
    }

    @Synchronized
    fun clearFinished(context: Context): Int {
        return db(context).delete(
            TABLE,
            "status IN (?,?,?,?)",
            arrayOf(COMPLETED, FAILED, CANCELLED, INSTALLER_OPENED)
        )
    }

    @Synchronized
    fun recoverInterrupted(context: Context) {
        val values = ContentValues().apply {
            put("status", PAUSED)
            put("error", "El proceso se interrumpió. Puedes reanudar la descarga.")
            put("updated_at", System.currentTimeMillis())
        }
        db(context).update(TABLE, values, "status=?", arrayOf(DOWNLOADING))
    }

    @Synchronized
    fun queuedCount(context: Context): Int {
        return db(context).rawQuery("SELECT COUNT(*) FROM $TABLE WHERE status=?", arrayOf(QUEUED)).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
    }

    private fun getById(context: Context, id: Long): DownloadRecord? {
        return db(context).query(TABLE, null, "id=?", arrayOf(id.toString()), null, null, null, "1")
            .use { cursor -> if (cursor.moveToFirst()) cursor.toRecord() else null }
    }

    private fun android.database.Cursor.toRecord(): DownloadRecord {
        val prefix = getString(getColumnIndexOrThrow("channel"))
        return DownloadRecord(
            id = getLong(getColumnIndexOrThrow("id")),
            channel = if (prefix == "b") ReleaseChannel.BETA else ReleaseChannel.RELEASE,
            version = getString(getColumnIndexOrThrow("version")),
            variant = getInt(getColumnIndexOrThrow("variant")),
            status = getString(getColumnIndexOrThrow("status")),
            downloadedBytes = getLong(getColumnIndexOrThrow("downloaded_bytes")),
            totalBytes = getLong(getColumnIndexOrThrow("total_bytes")),
            apkPath = getString(getColumnIndexOrThrow("apk_path")),
            error = getString(getColumnIndexOrThrow("error")),
            createdAt = getLong(getColumnIndexOrThrow("created_at")),
            updatedAt = getLong(getColumnIndexOrThrow("updated_at"))
        )
    }
}
