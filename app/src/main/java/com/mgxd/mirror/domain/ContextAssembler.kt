package com.mgxd.mirror.domain

import com.mgxd.mirror.data.db.entity.ChatMessageEntity

/**
 * 分层上下文组装器（v2.1）。
 *
 * 参考 Operit 的上下文策略，把一次请求的上下文按「可丢弃优先级」分成几层：
 *   L1 稳定前缀   —— 角色设定 + 用户画像 + 今日日程（永不变，命中前缀缓存）
 *   L2 滚动摘要   —— chat_summary 最近 2~3 块（预算 10%，上限 800 token）
 *   L3 长期记忆   —— 相关 fact（预算 15%，上限 600 token）
 *   L4 近期对话   —— 带时间戳的真实消息（占剩余预算，从新往旧装填）
 *   L5 当前输入   —— 用户这句话 + 回复预留(maxTokens) + 安全余量
 *
 * 总预算由设置页的 contextBudget 决定（默认 32000），若放得下则一条不丢。
 */
object ContextAssembler {

    /** 为回复预留的 token（约等于 maxTokens 上限） */
    const val REPLY_RESERVE_TOKENS = 1024
    /** 安全余量（估算误差 / 时间戳前缀等开销） */
    const val SAFETY_TOKENS = 200

    fun factsBudget(totalBudget: Int): Int =
        minOf(600, (totalBudget * 0.15).toInt()).coerceAtLeast(120)

    fun summaryBudget(totalBudget: Int): Int =
        minOf(800, (totalBudget * 0.10).toInt()).coerceAtLeast(150)

    /** 单条历史消息（含时间戳前缀开销）的 token 估算 */
    fun historyItemTokens(m: ChatMessageEntity): Int = TokenEstimator.estimate(m.content) + 10

    /**
     * 从新往旧装填历史消息，返回 (保留的消息（升序）, 丢弃条数)。
     *
     * 至少保留最新一条（保证模型有上下文），哪怕超出预算一点。
     */
    fun pickHistory(
        history: List<ChatMessageEntity>,
        availableTokens: Int
    ): Pair<List<ChatMessageEntity>, Int> {
        if (history.isEmpty()) return emptyList<ChatMessageEntity>() to 0
        val budget = availableTokens.coerceAtLeast(60)
        val kept = ArrayDeque<ChatMessageEntity>()
        var used = 0
        for (i in history.indices.reversed()) {
            val m = history[i]
            val cost = historyItemTokens(m)
            if (used + cost > budget && kept.isNotEmpty()) break
            kept.addFirst(m)
            used += cost
        }
        val dropped = history.size - kept.size
        return kept.toList() to dropped
    }

    /** 从最近往旧取摘要块，直到 token 预算用完 */
    fun pickSummaries(blocks: List<String>, budgetTokens: Int): List<String> {
        if (blocks.isEmpty()) return emptyList()
        val picked = ArrayDeque<String>()
        var used = 0
        for (i in blocks.indices.reversed()) {
            val b = blocks[i]
            if (b.isBlank()) continue
            val cost = TokenEstimator.estimate(b) + 16
            if (used + cost > budgetTokens && picked.isNotEmpty()) break
            picked.addFirst(b)
            used += cost
        }
        return picked.toList()
    }
}