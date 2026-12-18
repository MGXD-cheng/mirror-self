package com.mgxd.mirror.data.db.dao

import android.content.ContentValues
import android.database.sqlite.SQLiteOpenHelper
import com.mgxd.mirror.data.db.entity.ChatSummaryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 滚动摘要 DAO（v2.1）。
 * 摘要按消息区间分块，注入上下文时只取最近若干块。
 */
class ChatSummaryDao(private val helper: SQLiteOpenHelper) {

    suspend fun insert(summary: ChatSummaryEntity): Long = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("fromMsgId", summary.fromMsgId)
            put("toMsgId", summary.toMsgId)
            put("fromTs", summary.fromTs)
            put("toTs", summary.toTs)
            put("content", summary.content)
            put("msgCount", summary.msgCount)
            put("createdAt", summary.createdAt)
        }
        helper.writableDatabase.insert("chat_summary", null, values)
    }

    /** 最近 limit 条摘要（按时间正序返回，便于直接拼接） */
    suspend fun getRecent(limit: Int = 3): List<ChatSummaryEntity> = withContext(Dispatchers.IO) {
        val list = mutableListOf<ChatSummaryEntity>()
        helper.readableDatabase.query(
            "chat_summary", null, null, null, null, null, "toTs DESC", limit.toString()
        ).use { c ->
            while (c.moveToNext()) list.add(c.toSummary())
        }
        list.reversed()
    }

    /** 最近一条摘要（没有返回 null） */
    suspend fun getLatest(): ChatSummaryEntity? = withContext(Dispatchers.IO) {
        helper.readableDatabase.query(
            "chat_summary", null, null, null, null, null, "toTs DESC", "1"
        ).use { c -> if (c.moveToNext()) c.toSummary() else null }
    }

    suspend fun count(): Int = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM chat_summary", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        helper.writableDatabase.delete("chat_summary", null, null)
    }

    private fun android.database.Cursor.toSummary(): ChatSummaryEntity = ChatSummaryEntity(
        id = getLong(getColumnIndexOrThrow("id")),
        fromMsgId = getLongOr("fromMsgId", 0L),
        toMsgId = getLongOr("toMsgId", 0L),
        fromTs = getLongOr("fromTs", 0L),
        toTs = getLongOr("toTs", 0L),
        content = getStringOr("content"),
        msgCount = getIntOr("msgCount", 0),
        createdAt = getLongOr("createdAt", 0L)
    )

    private fun android.database.Cursor.getStringOr(column: String, default: String = ""): String {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getString(idx) else default
    }

    private fun android.database.Cursor.getIntOr(column: String, default: Int): Int {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getInt(idx) else default
    }

    private fun android.database.Cursor.getLongOr(column: String, default: Long): Long {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getLong(idx) else default
    }
}