package com.mgxd.mirror.data.db.entity

/**
 * 细节记忆实体：从聊天中提取的"值得记住的小事"。
 * 本地存储，绝不外传（调用 AI 前会脱敏）。
 *
 * 类型枚举：喜好 / 计划 / 人物 / 事件 / 烦恼 / 纪念日 / 习惯 / 口头禅 / 其他
 * 状态：active 有效 / expired 已过期（不主动引用）/ archived 已归档（保留不主动用）
 */
data class FactMemoryEntity(
    var id: Long = 0L,
    var type: String = TYPE_EVENT,      // 六类：事件/人物/习惯/喜好/心情/身体状况
    var content: String = "",           // 提取的具体内容（一句话摘要，供检索与展示）
    var sourceMessageId: Long = 0L,     // 来源聊天消息 ID
    var createdAt: Long = System.currentTimeMillis(),
    var lastUsedAt: Long = 0L,          // 最近一次被引用时间（0=从未引用）
    var importance: Int = 1,            // 1-5
    var status: String = "active",      // active / expired / archived
    var eventDate: String = "",         // 日期型记忆（如"2026-08-29"），非日期型为空
    var isCompleted: Boolean = false,   // 日期型事件是否已完成

    /** 六类结构化字段（JSON，各字段均为可选项，缺省留空）
     *  事件：{"time":"","place":"","people":"","feeling":""}
     *  人物：{"name":"","relation":"","event":"","time":""}
     *  习惯：{"habit":"","frequency":"","time":""}
     *  喜好：{"target":"","level":"","note":""}
     *  心情：{"mood":"","reason":"","time":""}
     *  身体状况：{"symptom":"","duration":"","time":""}
     */
    var fields: String = "{}",

    /** 来源：chat 聊天提取 / manual 手动添加 / guide 引导采集 / repair AI整理补全 */
    var source: String = SOURCE_CHAT,

    /** 最近一次编辑时间 */
    var updatedAt: Long = 0L,

    /** 被检索命中/引用的累计次数（v2.1：用于记忆检索加分与 UI 展示） */
    var usedCount: Int = 0
) {
    companion object {
        const val TYPE_EVENT = "事件"
        const val TYPE_PERSON = "人物"
        const val TYPE_HABIT = "习惯"
        const val TYPE_PREFERENCE = "喜好"
        const val TYPE_MOOD = "心情"
        const val TYPE_HEALTH = "身体状况"

        /** 六类固定顺序（UI 筛选用） */
        val ALL_TYPES = listOf(TYPE_EVENT, TYPE_PERSON, TYPE_HABIT, TYPE_PREFERENCE, TYPE_MOOD, TYPE_HEALTH)

        const val SOURCE_CHAT = "chat"
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_GUIDE = "guide"
        const val SOURCE_REPAIR = "repair"
    }
}