package com.mgxd.mirror.data.db.entity

/**
 * 一段对话的滚动摘要（v2.1）。
 *
 * 当「近期对话」超出上下文预算时，把最旧的那批消息交给 AI 压成一条结构化摘要，
 * 记在这里。每条摘要只覆盖一段消息区间，注入上下文时只取最近 2~3 条。
 */
data class ChatSummaryEntity(
    var id: Long = 0L,
    /** 覆盖区间起始消息 id（含） */
    var fromMsgId: Long = 0L,
    /** 覆盖区间结束消息 id（含） */
    var toMsgId: Long = 0L,
    var fromTs: Long = 0L,
    var toTs: Long = 0L,
    /** 摘要正文（AI 生成，结构化：话题/事实/情绪/未完结的事） */
    var content: String = "",
    /** 覆盖了多少条消息 */
    var msgCount: Int = 0,
    var createdAt: Long = System.currentTimeMillis()
)