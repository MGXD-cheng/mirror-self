package com.mgxd.mirror.data.db.entity

/**
 * 一次 AI 调用的用量记录（v2.1）。
 *
 * 数据来源是 DeepSeek 返回的 `usage` 字段：
 * - `prompt_cache_hit_tokens`  → [hitTokens]
 * - `prompt_cache_miss_tokens` → [missTokens]
 * - `completion_tokens`        → [outTokens]
 * - `completion_tokens_details.reasoning_tokens` → [reasoningTokens]
 *
 * [cost] 为按当前计价估算出的金额（元），仅用于展示。
 */
data class UsageLogEntity(
    var id: Long = 0L,
    /** 调用时间（毫秒） */
    var ts: Long = System.currentTimeMillis(),
    /** 实际使用的模型名 */
    var model: String = "",
    /** 调用来源：chat 聊天 / summary 摘要 / fact 记忆整理 / diary 日记 / ... */
    var source: String = SOURCE_CHAT,
    var hitTokens: Int = 0,
    var missTokens: Int = 0,
    var outTokens: Int = 0,
    var reasoningTokens: Int = 0,
    /** 服务端联网搜索次数（usage.server_tool_use） */
    var searchCount: Int = 0,
    /** 估算金额（元） */
    var cost: Double = 0.0
) {
    companion object {
        const val SOURCE_CHAT = "chat"
        const val SOURCE_SUMMARY = "summary"
        const val SOURCE_FACT = "fact"
        const val SOURCE_DIARY = "diary"
        const val SOURCE_PROFILE = "profile"
        const val SOURCE_PROACTIVE = "proactive"
        const val SOURCE_OTHER = "other"
    }
}
