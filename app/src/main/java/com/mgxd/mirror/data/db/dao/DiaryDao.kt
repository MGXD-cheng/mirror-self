package com.mgxd.mirror.data.db.dao

import android.content.ContentValues
import android.database.sqlite.SQLiteOpenHelper
import com.mgxd.mirror.data.db.entity.DiaryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * AI 日记 DAO（手写 SQL）。每天一条，按日期唯一。
 */
class DiaryDao(private val helper: SQLiteOpenHelper) {

    /** 写入或覆盖某天的日记 */
    suspend fun upsert(diary: DiaryEntity): Long = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val existingId = db.query(
            "diary_entry", arrayOf("id"), "date = ?", arrayOf(diary.date), null, null, null, "1"
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else -1L }

        val values = ContentValues().apply {
            put("date", diary.date)
            put("content", diary.content)
            put("updatedAt", System.currentTimeMillis())
            if (existingId > 0) put("createdAt", diary.createdAt)
            else put("createdAt", diary.createdAt)
        }
        if (existingId > 0) {
            db.update("diary_entry", values, "id = ?", arrayOf(existingId.toString()))
            existingId
        } else {
            db.insert("diary_entry", null, values)
        }
    }

    suspend fun getByDate(date: String): DiaryEntity? = withContext(Dispatchers.IO) {
        helper.readableDatabase.query(
            "diary_entry", null, "date = ?", arrayOf(date), null, null, null, "1"
        ).use { c -> if (c.moveToFirst()) c.toDiary() else null }
    }

    suspend fun getAll(limit: Int = 200): List<DiaryEntity> = withContext(Dispatchers.IO) {
        val list = mutableListOf<DiaryEntity>()
        helper.readableDatabase.query(
            "diary_entry", null, null, null, null, null, "date DESC", limit.toString()
        ).use { c ->
            while (c.moveToNext()) list.add(c.toDiary())
        }
        list
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        helper.writableDatabase.delete("diary_entry", "id = ?", arrayOf(id.toString()))
    }

    suspend fun deleteAll() = withContext(Dispatchers.IO) {
        helper.writableDatabase.delete("diary_entry", null, null)
    }

    private fun android.database.Cursor.toDiary(): DiaryEntity {
        return DiaryEntity(
            id = getLong(getColumnIndexOrThrow("id")),
            date = getStringOr("date"),
            content = getStringOr("content"),
            createdAt = getLongOr("createdAt", 0L),
            updatedAt = getLongOr("updatedAt", 0L)
        )
    }

    private fun android.database.Cursor.getStringOr(column: String, default: String = ""): String {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getString(idx) else default
    }

    private fun android.database.Cursor.getLongOr(column: String, default: Long): Long {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getLong(idx) else default
    }
}