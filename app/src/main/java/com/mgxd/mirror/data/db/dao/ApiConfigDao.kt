package com.mgxd.mirror.data.db.dao

import android.content.ContentValues
import android.database.sqlite.SQLiteOpenHelper
import com.mgxd.mirror.data.db.entity.ApiConfigEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * AI 服务配置 DAO（手写 SQL）。
 */
class ApiConfigDao(private val helper: SQLiteOpenHelper) {

    suspend fun getConfig(): ApiConfigEntity? = withContext(Dispatchers.IO) {
        helper.readableDatabase.query(
            "api_config", null, "id = 1", null, null, null, null, "1"
        ).use { c ->
            if (c.moveToFirst()) {
                ApiConfigEntity(
                    id = 1,
                    baseUrl = getStringOr(c, "baseUrl", "https://api.deepseek.com/v1/chat/completions"),
                    apiKeyEncrypted = getStringOr(c, "apiKeyEncrypted"),
                    model = getStringOr(c, "model", "deepseek-chat"),
                    visionModel = getStringOr(c, "visionModel", "deepseek-flash"),
                    maxTokens = c.getInt(c.getColumnIndexOrThrow("maxTokens")),
                    temperature = c.getFloat(c.getColumnIndexOrThrow("temperature")),
                    enableFallback = c.getInt(c.getColumnIndexOrThrow("enableFallback")) == 1,
                    timeoutSeconds = c.getInt(c.getColumnIndexOrThrow("timeoutSeconds")),
                    thinkingEnabled = getIntOr(c, "thinkingEnabled", 1) == 1,
                    webSearchEnabled = getIntOr(c, "webSearchEnabled", 1) == 1,
                    contextBudget = getIntOr(c, "contextBudget", 32000).let { if (it <= 0) 32000 else it },
                    priceHit = getFloatOr(c, "priceHit", 0f),
                    priceMiss = getFloatOr(c, "priceMiss", 0f),
                    priceOut = getFloatOr(c, "priceOut", 0f)
                )
            } else {
                null
            }
        }
    }

    suspend fun upsert(config: ApiConfigEntity) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("id", config.id)
            put("baseUrl", config.baseUrl)
            put("apiKeyEncrypted", config.apiKeyEncrypted)
            put("model", config.model)
            put("visionModel", config.visionModel)
            put("maxTokens", config.maxTokens)
            put("temperature", config.temperature)
            put("enableFallback", if (config.enableFallback) 1 else 0)
            put("timeoutSeconds", config.timeoutSeconds)
            put("thinkingEnabled", if (config.thinkingEnabled) 1 else 0)
            put("webSearchEnabled", if (config.webSearchEnabled) 1 else 0)
            put("contextBudget", config.contextBudget)
            put("priceHit", config.priceHit)
            put("priceMiss", config.priceMiss)
            put("priceOut", config.priceOut)
        }
        helper.writableDatabase.insertWithOnConflict(
            "api_config", null, values,
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    private fun getStringOr(c: android.database.Cursor, column: String, default: String = ""): String {
        val idx = c.getColumnIndex(column)
        return if (idx >= 0 && !c.isNull(idx)) c.getString(idx) else default
    }

    private fun getIntOr(c: android.database.Cursor, column: String, default: Int): Int {
        val idx = c.getColumnIndex(column)
        return if (idx >= 0 && !c.isNull(idx)) c.getInt(idx) else default
    }

    private fun getFloatOr(c: android.database.Cursor, column: String, default: Float): Float {
        val idx = c.getColumnIndex(column)
        return if (idx >= 0 && !c.isNull(idx)) c.getFloat(idx) else default
    }
}