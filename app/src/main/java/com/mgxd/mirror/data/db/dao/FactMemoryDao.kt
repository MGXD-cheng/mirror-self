package com.mgxd.mirror.data.db.dao

import android.content.ContentValues
import android.database.sqlite.SQLiteOpenHelper
import com.mgxd.mirror.data.db.entity.FactMemoryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 细节记忆 DAO（手写 SQL）。
 *
 * 六类固定分类：事件 / 人物 / 习惯 / 喜好 / 心情 / 身体状况。
 * 每条记忆带结构化字段（[FactMemoryEntity.fields]，JSON，字段均可选填）。
 */
class FactMemoryDao(private val helper: SQLiteOpenHelper) {

    suspend fun insert(fact: FactMemoryEntity): Long = withContext(Dispatchers.IO) {
        helper.writableDatabase.insert("fact_memory", null, fact.toValues())
    }

    /** 去重插入：内容相似则合并（提升重要度），返回 true 表示新增 */
    suspend fun upsertDedupe(fact: FactMemoryEntity): Boolean = withContext(Dispatchers.IO) {
        val key = fact.content.trim()
        if (key.isEmpty()) return@withContext false
        val db = helper.writableDatabase
        db.query(
            "fact_memory", arrayOf("id", "importance", "content"),
            "status != 'expired'", null, null, null, "createdAt DESC", "20"
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val oldImp = c.getInt(1)
                val existing = c.getString(2)
                if (existing != null && isSimilar(existing, key)) {
                    val values = ContentValues().apply {
                        put("importance", maxOf(oldImp, fact.importance))
                        put("lastUsedAt", fact.lastUsedAt)
                        put("status", "active")
                        put("updatedAt", System.currentTimeMillis())
                        if (fact.eventDate.isNotBlank()) put("eventDate", fact.eventDate)
                        // 新提取到更完整的结构化字段时补齐（不覆盖已有非空值）
                        if (fact.fields != "{}") mergeFields(id, fact.fields)
                    }
                    db.update("fact_memory", values, "id = ?", arrayOf(id.toString()))
                    return@withContext false
                }
            }
        }
        db.insert("fact_memory", null, fact.toValues())
        true
    }

    /** 合并结构化字段：仅补充原记录中为空的键 */
    private fun mergeFields(id: Long, incomingJson: String) {
        val current = helper.readableDatabase.query(
            "fact_memory", arrayOf("fields"), "id = ?", arrayOf(id.toString()), null, null, null
        ).use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: return
        val merged = try {
            val cur = org.json.JSONObject(current.ifBlank { "{}" })
            val inc = org.json.JSONObject(incomingJson)
            inc.keys().forEach { k ->
                val v = inc.optString(k, "")
                if (cur.optString(k, "").isBlank() && v.isNotBlank()) cur.put(k, v)
            }
            cur.toString()
        } catch (e: Exception) {
            return
        }
        val values = ContentValues().apply { put("fields", merged) }
        helper.writableDatabase.update("fact_memory", values, "id = ?", arrayOf(id.toString()))
    }

    /** 内容相似：完全相同，或一方包含另一方且长度差 < 8 */
    private fun isSimilar(a: String, b: String): Boolean {
        if (a == b) return true
        val shorter = if (a.length <= b.length) a else b
        val longer = if (a.length <= b.length) b else a
        return longer.contains(shorter) && shorter.length >= 3 && longer.length - shorter.length < 8
    }

    /** 手动编辑：整条更新 */
    suspend fun update(fact: FactMemoryEntity) = withContext(Dispatchers.IO) {
        val values = fact.toValues().apply {
            put("updatedAt", System.currentTimeMillis())
        }
        helper.writableDatabase.update("fact_memory", values, "id = ?", arrayOf(fact.id.toString()))
    }

    /** 有效记忆（可主动引用） */
    suspend fun getActive(limit: Int = 50): List<FactMemoryEntity> = withContext(Dispatchers.IO) {
        query("status = 'active'", emptyArray(), "importance DESC, lastUsedAt ASC", limit)
    }

    /** 全部记忆（含归档） */
    suspend fun getAll(limit: Int = 500): List<FactMemoryEntity> = withContext(Dispatchers.IO) {
        query(null, emptyArray(), "createdAt DESC", limit)
    }

    /**
     * 按条件筛选（条目 N1）：类别 / 关键词 / 来源 / 时间范围，全部可选。
     * @param type 六类之一，null=全部
     * @param keyword 内容模糊匹配，空=不限
     * @param source chat/manual/guide/repair，null=全部
     * @param fromTs 创建时间下限，0=不限
     * @param toTs 创建时间上限，0=不限
     */
    suspend fun filter(
        type: String? = null,
        keyword: String = "",
        source: String? = null,
        fromTs: Long = 0L,
        toTs: Long = 0L,
        limit: Int = 500
    ): List<FactMemoryEntity> = withContext(Dispatchers.IO) {
        val where = mutableListOf<String>()
        val args = mutableListOf<String>()
        type?.let { where += "type = ?"; args += it }
        source?.let { where += "source = ?"; args += it }
        if (keyword.isNotBlank()) {
            where += "(content LIKE ? OR fields LIKE ?)"
            args += "%$keyword%"
            args += "%$keyword%"
        }
        if (fromTs > 0) { where += "createdAt >= ?"; args += fromTs.toString() }
        if (toTs > 0) { where += "createdAt <= ?"; args += toTs.toString() }
        val selection = if (where.isEmpty()) null else where.joinToString(" AND ")
        query(selection, args.toTypedArray(), "createdAt DESC", limit)
    }

    /** 带日期且未完成的有效事件记忆（用于主动关心） */
    suspend fun getUpcomingEvents(limit: Int = 20): List<FactMemoryEntity> = withContext(Dispatchers.IO) {
        query("status = 'active' AND eventDate != '' AND isCompleted = 0", emptyArray(), "eventDate ASC", limit)
    }

    /** 随机取一条高重要度、近期未引用的记忆（用于主动话题） */
    suspend fun pickForTopic(): FactMemoryEntity? = withContext(Dispatchers.IO) {
        query("status = 'active' AND importance >= 3", emptyArray(), "lastUsedAt ASC", 10).randomOrNull()
    }

    suspend fun markUsed(id: Long, ts: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        // v2.1：命中次数一并累加，供记忆检索加分
        helper.writableDatabase.execSQL(
            "UPDATE fact_memory SET lastUsedAt = ?, usedCount = usedCount + 1 WHERE id = ?",
            arrayOf(ts.toString(), id.toString())
        )
    }

    suspend fun markCompleted(id: Long) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("isCompleted", 1)
            put("status", "expired")
        }
        helper.writableDatabase.update("fact_memory", values, "id = ?", arrayOf(id.toString()))
    }

    /** 过期清理：事件日期已过的日期型记忆 → expired */
    suspend fun expirePastEvents(today: String) = withContext(Dispatchers.IO) {
        helper.writableDatabase.execSQL(
            "UPDATE fact_memory SET status='expired', isCompleted=1 WHERE status='active' AND eventDate != '' AND eventDate < ?",
            arrayOf(today)
        )
    }

    /** 归档：重要度低且长期未用 */
    suspend fun archiveStale(now: Long, thresholdMs: Long) = withContext(Dispatchers.IO) {
        helper.writableDatabase.execSQL(
            "UPDATE fact_memory SET status='archived' WHERE status='active' AND importance < 3 AND lastUsedAt > 0 AND (? - lastUsedAt) > ?",
            arrayOf(now.toString(), thresholdMs.toString())
        )
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        helper.writableDatabase.delete("fact_memory", "id = ?", arrayOf(id.toString()))
    }

    suspend fun deleteByIds(ids: List<Long>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        // 注意：分隔符必须是 ","，否则会拼成 "?????????" → SQL syntax error
        val placeholders = ids.joinToString(",") { "?" }
        helper.writableDatabase.delete("fact_memory", "id IN ($placeholders)", ids.map { it.toString() }.toTypedArray())
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        helper.writableDatabase.delete("fact_memory", null, null)
    }

    suspend fun count(): Int = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM fact_memory", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    private fun query(selection: String?, args: Array<String>, order: String, limit: Int): List<FactMemoryEntity> {
        val list = mutableListOf<FactMemoryEntity>()
        helper.readableDatabase.query(
            "fact_memory", null, selection, args, null, null, order, limit.toString()
        ).use { c ->
            while (c.moveToNext()) list.add(c.toFact())
        }
        return list
    }

    private fun FactMemoryEntity.toValues(): ContentValues {
        return ContentValues().apply {
            put("type", type)
            put("content", content)
            put("fields", fields)
            put("source", source)
            put("sourceMessageId", sourceMessageId)
            put("createdAt", createdAt)
            put("updatedAt", if (updatedAt > 0) updatedAt else System.currentTimeMillis())
            put("lastUsedAt", lastUsedAt)
            put("importance", importance)
            put("status", status)
            put("eventDate", eventDate)
            put("isCompleted", if (isCompleted) 1 else 0)
            put("usedCount", usedCount)
        }
    }

    private fun android.database.Cursor.toFact(): FactMemoryEntity {
        return FactMemoryEntity(
            id = getLong(getColumnIndexOrThrow("id")),
            type = getStringOr("type", FactMemoryEntity.TYPE_EVENT),
            content = getStringOr("content"),
            sourceMessageId = getLongOr("sourceMessageId", 0L),
            createdAt = getLongOr("createdAt", 0L),
            lastUsedAt = getLongOr("lastUsedAt", 0L),
            importance = getIntOr("importance", 1),
            status = getStringOr("status", "active"),
            eventDate = getStringOr("eventDate"),
            isCompleted = getIntOr("isCompleted", 0) == 1,
            fields = getStringOr("fields", "{}"),
            source = getStringOr("source", FactMemoryEntity.SOURCE_CHAT),
            updatedAt = getLongOr("updatedAt", 0L),
            usedCount = getIntOr("usedCount", 0)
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

    private fun android.database.Cursor.getLongOr(column: String, default: Long): Long {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getLong(idx) else default
    }
}