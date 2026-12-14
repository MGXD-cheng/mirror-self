package com.mgxd.mirror.data.network

import com.google.gson.annotations.SerializedName

/**
 * OpenAI Chat Completions 格式的请求/响应模型。
 * 兼容 DeepSeek 及其他主流大模型接口。
 */
data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessage>,
    @SerializedName("max_tokens") val maxTokens: Int = 1024,
    val temperature: Float = 0.8f,
    val stream: Boolean = false
)

/**
 * 单条对话消息。
 * [content] 用 Any 是为了兼容多模态：纯文本传 String，
 * 图片消息传 [{"type":"text",...},{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,..."}}]。
 */
data class ChatMessage(
    val role: String,       // system / user / assistant
    val content: Any
) {
    /** 取纯文本内容（响应解析用） */
    fun text(): String = when (val c = content) {
        is String -> c
        else -> c.toString()
    }
}

data class ChatCompletionResponse(
    val id: String? = null,
    val choices: List<Choice>? = null,
    val error: ApiError? = null
)

data class Choice(
    val index: Int = 0,
    val message: ChatMessage? = null,
    @SerializedName("finish_reason") val finishReason: String? = null
)

data class ApiError(
    val message: String? = null,
    val type: String? = null,
    val code: String? = null
)

// ---------------- 流式（SSE）分块 ----------------

data class StreamChunk(
    val id: String? = null,
    val choices: List<StreamChoice>? = null
)

data class StreamChoice(
    val index: Int = 0,
    val delta: DeltaContent? = null,
    @SerializedName("finish_reason") val finishReason: String? = null
)

data class DeltaContent(
    val role: String? = null,
    val content: String? = null
)