package com.mgxd.mirror.data.db.dao

import android.content.ContentValues
import android.database.sqlite.SQLiteOpenHelper
import com.mgxd.mirror.data.db.entity.ChatMessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 聊天消息 DAO（手写 SQL）。
 *
 * 设计原则：**聊天记录全量保留，永不裁剪**。
 * 界面性能由分页解决（每页 50 条，按需向前加载），而不是靠删数据。
 */
class ChatMessageDao(private val helper: SQLiteOpenHelper) {

    suspend fun insert(message: ChatMessageEntity): Long = withContext(Dispatchers.IO) {
        helper.writableDatabase.insert("chat_message", null, message.toValues())
    }

    /** 最近 limit 条（升序返回，便于直接渲染）。不含访客对话 */
    suspend fun getRecent(limit: Int): List<ChatMessageEntity> = withContext(Dispatchers.IO) {
        val list = mutableListOf<ChatMessageEntity>()
        helper.readableDatabase.query(
            "chat_message", null, "sender NOT IN ('guest','guest_mirror')", null, null, null,
            "timestamp DESC", limit.toString()
        ).use { c ->
            while (c.moveToNext()) list.add(c.toMessage())
        }
        list.reversed()
    }

    /**
     * 分页：取 timestamp 严格早于 [beforeTs] 的最近 [limit] 条（升序返回）。
     * 用于聊天页上滑加载更早的记录。
     */
    suspend fun getPageBefore(beforeTs: Long, limit: Int): List<ChatMessageEntity> = withContext(Dispatchers.IO) {
        val list = mutableListOf<ChatMessageEntity>()
        helper.readableDatabase.query(
            "chat_message", null,
            "timestamp < ? AND sender NOT IN ('guest','guest_mirror')",
            arrayOf(beforeTs.toString()),
            null, null, "timestamp DESC", limit.toString()
        ).use { c ->
            while (c.moveToNext()) list.add(c.toMessage())
        }
        list.reversed()
    }

    /** 访客对话（id 大于 [afterId]），供局域网共享页面轮询 */
    suspend fun getGuestSince(afterId: Long, limit: Int = 30): List<ChatMessageEntity> = withContext(Dispatchers.IO) {
        val list = mutableListOf<ChatMessageEntity>()
        helper.readableDatabase.query(
            "chat_message", null,
            "id > ? AND sender IN ('guest','guest_mirror')",
            arrayOf(afterId.toString()),
            null, null, "id ASC", limit.toString()
        ).use { c ->
            while (c.moveToNext()) list.add(c.toMessage())
        }
        list
    }

    /** 全部访客对话（供设置页查看局域网共享记录） */
    suspend fun getAllGuest(): List<ChatMessageEntity> = withContext(Dispatchers.IO) {
        val list = mutableListOf<ChatMessageEntity>()
        helper.readableDatabase.query(
            "chat_message", null,
            "sender IN ('guest','guest_mirror')", null, null, null, "timestamp ASC"
        ).use { c ->
            while (c.moveToNext()) list.add(c.toMessage())
        }
        list
    }

    /** 清空访客对话 */
    suspend fun deleteAllGuest(): Int = withContext(Dispatchers.IO) {
        helper.writableDatabase.delete("chat_message", "sender IN ('guest','guest_mirror')", null)
    }

    /** 全部消息（升序），用于导出 */
    suspend fun getAll(): List<ChatMessageEntity> = withContext(Dispatchers.IO) {
        val list = mutableListOf<ChatMessageEntity>()
        helper.readableDatabase.query(
            "chat_message", null, null, null, null, null, "timestamp ASC"
        ).use { c ->
            while (c.moveToNext()) list.add(c.toMessage())
        }
        list
    }

    /** 某个时间点之后的用户消息（用于生成日记/摘要） */
    suspend fun getSince(fromTs: Long, sender: String? = null): List<ChatMessageEntity> = withContext(Dispatchers.IO) {
        val list = mutableListOf<ChatMessageEntity>()
        val selection: String
        val args: Array<String>
        if (sender == null) {
            selection = "timestamp >= ?"
            args = arrayOf(fromTs.toString())
        } else {
            selection = "timestamp >= ? AND sender = ?"
            args = arrayOf(fromTs.toString(), sender)
        }
        helper.readableDatabase.query(
            "chat_message", null, selection, args, null, null, "timestamp ASC"
        ).use { c ->
            while (c.moveToNext()) list.add(c.toMessage())
        }
        list
    }

    /** 更新发送状态（sent / failed） */
    suspend fun markStatus(id: Long, status: String) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply { put("status", status) }
        helper.writableDatabase.update("chat_message", values, "id = ?", arrayOf(id.toString()))
    }

    /** 保存某条消息的联网引用来源（JSON 数组，v2.1） */
    suspend fun updateSources(id: Long, sourcesJson: String) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply { put("sourcesJson", sourcesJson) }
        helper.writableDatabase.update("chat_message", values, "id = ?", arrayOf(id.toString()))
    }

    /**
     * 取某个时间区间内的消息（升序），供滚动摘要使用。
     * 只取本人与镜像的对话，不含访客。
     */
    suspend fun getRangeAsc(fromTs: Long, toTs: Long, limit: Int = 200): List<ChatMessageEntity> =
        withContext(Dispatchers.IO) {
            val list = mutableListOf<ChatMessageEntity>()
            helper.readableDatabase.query(
                "chat_message", null,
                "timestamp >= ? AND timestamp < ? AND sender NOT IN ('guest','guest_mirror')",
                arrayOf(fromTs.toString(), toTs.toString()),
                null, null, "timestamp ASC", limit.toString()
            ).use { c ->
                while (c.moveToNext()) list.add(c.toMessage())
            }
            list
        }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        helper.writableDatabase.delete("chat_message", "id = ?", arrayOf(id.toString()))
    }

    suspend fun deleteAll() = withContext(Dispatchers.IO) {
        helper.writableDatabase.delete("chat_message", null, null)
    }

    suspend fun deleteBefore(beforeTs: Long) = withContext(Dispatchers.IO) {
        helper.writableDatabase.delete("chat_message", "timestamp < ?", arrayOf(beforeTs.toString()))
    }

    suspend fun count(): Int = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM chat_message", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    private fun ChatMessageEntity.toValues(): ContentValues {
        return ContentValues().apply {
            put("sender", sender)
            put("content", content)
            put("timestamp", timestamp)
            put("isSensitive", if (isSensitive) 1 else 0)
            put("status", status)
            put("imagePath", imagePath)
            put("sourcesJson", sourcesJson)
        }
    }

    private fun android.database.Cursor.toMessage(): ChatMessageEntity {
        return ChatMessageEntity(
            id = getLong(getColumnIndexOrThrow("id")),
            sender = getStringOr("sender"),
            content = getStringOr("content"),
            timestamp = getLong(getColumnIndexOrThrow("timestamp")),
            isSensitive = getIntOr("isSensitive", 0) == 1,
            status = getStringOr("status", ChatMessageEntity.STATUS_SENT),
            imagePath = getStringOr("imagePath"),
            sourcesJson = getStringOr("sourcesJson")
        )
    }

    private fun android.database.Cursor.getStringOr(column: String, default: String = ""): String {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getString(idx) else default
    }

    private fun android.database.Cursor.getIntOr(column: String, default: Int): Int {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getInt(idx) else default
    }
}