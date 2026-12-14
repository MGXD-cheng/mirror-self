package com.mgxd.mirror.domain

import com.mgxd.mirror.data.db.entity.FactMemoryEntity
import org.json.JSONObject

/**
 * 记忆库六类结构化字段（条目 20）。
 *
 * 每一类的字段都是**可选填**的：AI 提取到多少填多少，手动编辑时也可留空。
 * 字段统一以 JSON 存在 [FactMemoryEntity.fields]。
 */
object FactFields {

    data class Field(val key: String, val label: String)

    /** 六类各自的字段定义（顺序即 UI 展示顺序） */
    private val schema: Map<String, List<Field>> = mapOf(
        FactMemoryEntity.TYPE_EVENT to listOf(
            Field("time", "时间"),
            Field("place", "地点"),
            Field("people", "人物"),
            Field("feeling", "感受")
        ),
        FactMemoryEntity.TYPE_PERSON to listOf(
            Field("name", "名字"),
            Field("relation", "关系"),
            Field("event", "关联事件"),
            Field("time", "时间")
        ),
        FactMemoryEntity.TYPE_HABIT to listOf(
            Field("habit", "习惯"),
            Field("frequency", "频率"),
            Field("time", "时段")
        ),
        FactMemoryEntity.TYPE_PREFERENCE to listOf(
            Field("target", "对象"),
            Field("level", "程度"),
            Field("note", "备注")
        ),
        FactMemoryEntity.TYPE_MOOD to listOf(
            Field("mood", "情绪"),
            Field("reason", "原因"),
            Field("time", "时间")
        ),
        FactMemoryEntity.TYPE_HEALTH to listOf(
            Field("symptom", "症状"),
            Field("duration", "持续"),
            Field("time", "时间")
        )
    )

    fun fieldsOf(type: String): List<Field> = schema[type] ?: schema[FactMemoryEntity.TYPE_EVENT].orEmpty()

    /** JSON → 字段表（空值会被丢弃） */
    fun parse(json: String): Map<String, String> {
        if (json.isBlank()) return emptyMap()
        return try {
            val obj = JSONObject(json)
            val map = linkedMapOf<String, String>()
            obj.keys().forEach { k ->
                val v = obj.optString(k, "").trim()
                if (v.isNotBlank()) map[k] = v
            }
            map
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun toJson(map: Map<String, String>): String {
        return try {
            val obj = JSONObject()
            map.forEach { (k, v) -> if (v.isNotBlank()) obj.put(k, v.trim()) }
            obj.toString()
        } catch (e: Exception) {
            "{}"
        }
    }

    /** 一行人类可读描述，用于卡片副标题（如「时间：10月3日 · 地点：电影院」） */
    fun describe(type: String, json: String): String {
        val map = parse(json)
        if (map.isEmpty()) return ""
        val labels = fieldsOf(type).associate { it.key to it.label }
        return map.entries
            .filter { labels.containsKey(it.key) }
            .joinToString(" · ") { "${labels[it.key]}：${it.value}" }
    }
}