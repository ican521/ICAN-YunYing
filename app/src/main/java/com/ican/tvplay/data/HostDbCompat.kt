package com.ican.tvplay.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * 宿主库兼容层。
 *
 * 背景：橘猫这类 Guard 壳的 spider jar 会直接打开宿主 App 的 `databases/tv`，
 * 执行 `SELECT url FROM Config WHERE type = 0 ORDER BY time DESC LIMIT 1` 读取
 * 用户当前的「点播配置地址」。峰米（fongmi）这张表由 Room 自动生成；本 App 没有，
 * jar 拿到 `no such table: Config` 后会走到「提示网盘扫码登录」的兜底分支，
 * 表现就是进播放页时闪一下「选择任意网盘扫码登录」的弹窗。
 *
 * 这里按峰米同款表结构维护这份最小副本：
 * - type = 0 点播配置地址
 * - type = 1 直播配置地址
 *
 * 只有值和库里不一致时才写，避免每次启动都改库。异常只记日志，不影响启动。
 */
object HostDbCompat {

    private const val TAG = "HostDbCompat"

    /** jar 硬编码读取的库名，必须与 fongmi 的 Room 库名一致 */
    private const val DB_NAME = "tv"
    private const val TABLE = "Config"

    private const val TYPE_VOD = 0
    private const val TYPE_LIVE = 1

    private const val SQL_CREATE_TABLE = "CREATE TABLE IF NOT EXISTS `Config` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`type` INTEGER NOT NULL, " +
        "`time` INTEGER NOT NULL, " +
        "`url` TEXT, " +
        "`json` TEXT, " +
        "`name` TEXT, " +
        "`logo` TEXT, " +
        "`home` TEXT, " +
        "`parse` TEXT)"

    private const val SQL_CREATE_INDEX =
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_Config_url_type` ON `Config` (`url`, `type`)"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 同步写入（启动时用）：必须在 jar 第一次读库之前完成，
     * 否则 jar 会在自己进程里缓存「读不到配置」的结论，之后每次进播放页都走扫码兜底分支。
     * 一次性的几毫秒开销，只在 onCreate 调用。
     */
    fun syncNow(context: Context, configUrl: String) {
        if (configUrl.isBlank()) return
        runCatching { sync(context.applicationContext ?: context, configUrl) }
            .onFailure { Log.w(TAG, "syncNow fail: $configUrl", it) }
    }

    /** 异步同步当前配置地址到宿主库，配置为空时跳过 */
    fun syncAsync(context: Context, configUrl: String) {
        if (configUrl.isBlank()) return
        val appContext = context.applicationContext ?: context
        scope.launch {
            runCatching { sync(appContext, configUrl) }
                .onFailure { Log.w(TAG, "sync fail: $configUrl", it) }
        }
    }

    private fun sync(context: Context, configUrl: String) {
        val dbFile: File = context.getDatabasePath(DB_NAME)
        dbFile.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(SQL_CREATE_TABLE)
            db.execSQL(SQL_CREATE_INDEX)
            listOf(TYPE_VOD, TYPE_LIVE).forEach { type ->
                if (currentUrl(db, type) == configUrl) return@forEach
                val values = ContentValues().apply {
                    put("type", type)
                    put("time", System.currentTimeMillis())
                    put("url", configUrl)
                }
                db.insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_REPLACE)
                Log.d(TAG, "Config type=$type -> $configUrl")
            }
        }
    }

    private fun currentUrl(db: SQLiteDatabase, type: Int): String? =
        db.rawQuery(
            "SELECT url FROM $TABLE WHERE type = ? ORDER BY time DESC LIMIT 1",
            arrayOf(type.toString()),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
}
