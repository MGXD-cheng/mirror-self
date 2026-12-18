package com.mgxd.mirror.data.db.entity

/**
 * 聊天消息实体。存储用户与"另一个自己"的对话记录。
 */
data class ChatMessageEntity(
    var id: Long = 0L,

    var sender: String = "user",        // user / mirror / system
    var content: String = "",
    var timestamp: Long = System.currentTimeMillis(),
    var isSensitive: Boolean = false,   // 是否包含敏感信息（发送 AI 前脱敏）

    /** 发送状态：sent 已发送 / failed 发送失败（可一键重发） */
    var status: String = STATUS_SENT,

    /** 本地图片路径（用户发送的图片消息，空=纯文本） */
    var imagePath: String = "",

    /**
     * 联网搜索引用来源（JSON 数组：[{"title":"...","url":"..."}]）。
     * v2.1 起由 DeepSeek 服务端联网搜索（deepseek_web_search）返回，空=本条没有引用。
     */
    var sourcesJson: String = ""
) {
    companion object {
        const val STATUS_SENT = "sent"
        const val STATUS_FAILED = "failed"
    }
}