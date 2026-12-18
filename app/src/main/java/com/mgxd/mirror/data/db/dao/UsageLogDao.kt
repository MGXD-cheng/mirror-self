package com.mgxd.mirror.data.db.dao

import android.content.ContentValues
import android.database.sqlite.SQLiteOpenHelper
import com.mgxd.mirror.data.db.entity.UsageLogEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 用量汇总（用于设置页统计） */
data class UsageTotals(
    val calls: Int = 0,
    val hitTokens: Long = 0,
    val missTokens: Long = 0,
    val outTokens: Long = 0,
    val searchCount: Long = 0,
    val cost: Double = 0.0
) {
    val promptTokens: Long get() = hitTokens + missTokens
    /** 缓存命中率（0-1）；无输入时返回 0 */
    val hitRate: Double get() = if (promptTokens <= 0) 0.0 else hitTokens.toDouble() / promptTokens
}

/**
 * AI 用量日志 DAO（v2.1）。
 * 记录每次调用的缓存命中 / 未命中 / 输出 tokens 与估算费用，设置页据此统计。
 */
class UsageLogDao(private val helper: SQLiteOpenHelper) {

    suspend fun insert(log: UsageLogEntity): Long = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("ts", log.ts)
            put("model", log.model)
            put("source", log.source)
            put("hitTokens", log.hitTokens)
            put("missTokens", log.missTokens)
            put("outTokens", log.outTokens)
            put("reasoningTokens", log.reasoningTokens)
            put("searchCount", log.searchCount)
            put("cost", log.cost)
        }
        helper.writableDatabase.insert("usage_log", null, values)
    }

    /** 汇总 [sinceTs]（含）之后的用量；sinceTs<=0 表示全部 */
    suspend fun totals(sinceTs: Long = 0L): UsageTotals = withContext(Dispatchers.IO) {
        var calls = 0
        var hit = 0L
        var miss = 0L
        var out = 0L
        var search = 0L
        var cost = 0.0
        val where = if (sinceTs > 0) "ts >= ?" else null
        val args = if (sinceTs > 0) arrayOf(sinceTs.toString()) else null
        helper.readableDatabase.rawQuery(
            "SELECT COUNT(*), IFNULL(SUM(hitTokens),0), IFNULL(SUM(missTokens),0), " +
                "IFNULL(SUM(outTokens),0), IFNULL(SUM(searchCount),0), IFNULL(SUM(cost),0) " +
                "FROM usage_log" + (where?.let { " WHERE $it" } ?: ""),
            args
        ).use { c ->
            if (c.moveToFirst()) {
                calls = c.getInt(0)
                hit = c.getLong(1)
                miss = c.getLong(2)
                out = c.getLong(3)
                search = c.getLong(4)
                cost = c.getDouble(5)
            }
        }
        UsageTotals(calls, hit, miss, out, search, cost)
    }

    /** 最近 N 条明细（倒序） */
    suspend fun recent(limit: Int = 50): List<UsageLogEntity> = withContext(Dispatchers.IO) {
        val list = mutableListOf<UsageLogEntity>()
        helper.readableDatabase.query(
            "usage_log", null, null, null, null, null, "ts DESC", limit.toString()
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    UsageLogEntity(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        ts = c.getLong(c.getColumnIndexOrThrow("ts")),
                        model = c.getString(c.getColumnIndexOrThrow("model")) ?: "",
                        source = c.getString(c.getColumnIndexOrThrow("source")) ?: "",
                        hitTokens = c.getInt(c.getColumnIndexOrThrow("hitTokens")),
                        missTokens = c.getInt(c.getColumnIndexOrThrow("missTokens")),
                        outTokens = c.getInt(c.getColumnIndexOrThrow("outTokens")),
                        reasoningTokens = c.getInt(c.getColumnIndexOrThrow("reasoningTokens")),
                        searchCount = c.getInt(c.getColumnIndexOrThrow("searchCount")),
                        cost = c.getDouble(c.getColumnIndexOrThrow("cost"))
                    )
                )
            }
        }
        list
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        helper.writableDatabase.delete("usage_log", null, null)
    }
}