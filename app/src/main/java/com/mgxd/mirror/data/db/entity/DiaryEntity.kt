package com.mgxd.mirror.data.db.entity

/**
 * AI 日记：按天汇总当天的聊天（条目 13）。
 * 只在**当天有聊天记录**时生成；存摘要，不重复存事实（事实在记忆库）。
 */
data class DiaryEntity(
    var id: Long = 0L,
    var date: String = "",          // yyyy-MM-dd
    var content: String = "",       // AI 生成的日记正文
    var createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = System.currentTimeMillis()
)