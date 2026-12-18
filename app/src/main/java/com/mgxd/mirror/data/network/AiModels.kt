package com.mgxd.mirror.data.network

import com.google.gson.annotations.SerializedName

/**
 * OpenAI Chat Completions 格式的请求/响应模型。
 * 兼容 DeepSeek 及其他主流大模型接口。
 *
 * v2.1 新增：
 * - `thinking`：思考模式开关（DeepSeek `{"type":"enabled"}`）
 * - `tools`：DeepSeek 服务端联网工具（`{"type":"deepseek_web_search"}`）
 * - `stream_options`：让流式最后一块返回 usage
 * - usage 解析：缓存命中/未命中 tokens、搜索次数
 * - 流式 `reasoning_content`（思考过程）与 `server_tool_event`（搜索过程）
 */
data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessage>,
    @SerializedName("max_tokens") val maxTokens: Int = 1024,
    val temperature: Float = 0.8f,
    val stream: Boolean = false,
    /** 思考模式（null=不传该字段） */
    val thinking: ThinkingConfig? = null,
    /** 服务端工具声明（null=不传该字段，否则声明 deepseek_web_search 等） */
    val tools: List<ToolSpec>? = null,
    /** 流式选项：请求最后一块带 usage */
    @SerializedName("stream_options") val streamOptions: StreamOptions? = null
)

/** 思考模式开关，如 {"type":"enabled"} */
data class ThinkingConfig(val type: String = "enabled")

/** 服务端工具声明，如 {"type":"deepseek_web_search"} */
data class ToolSpec(val type: String)

/** 流式选项，如 {"include_usage":true} */
data class StreamOptions(@SerializedName("include_usage") val includeUsage: Boolean = true)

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
    val error: ApiError? = null,
    val usage: Usage? = null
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

// ---------------- 用量（DeepSeek 扩展字段） ----------------

data class Usage(
    @SerializedName("prompt_tokens") val promptTokens: Int? = null,
    @SerializedName("completion_tokens") val completionTokens: Int? = null,
    @SerializedName("total_tokens") val totalTokens: Int? = null,
    /** 命中上下文缓存（前缀）的输入 tokens */
    @SerializedName("prompt_cache_hit_tokens") val promptCacheHitTokens: Int? = null,
    /** 未命中缓存的输入 tokens */
    @SerializedName("prompt_cache_miss_tokens") val promptCacheMissTokens: Int? = null,
    @SerializedName("prompt_tokens_details") val promptTokensDetails: PromptTokensDetails? = null,
    @SerializedName("completion_tokens_details") val completionTokensDetails: CompletionTokensDetails? = null,
    @SerializedName("server_tool_use") val serverToolUse: ServerToolUse? = null
) {
    /** 缓存命中 tokens */
    fun hitTokens(): Int = promptCacheHitTokens?.takeIf { it > 0 }
        ?: promptTokensDetails?.cachedTokens?.takeIf { it > 0 } ?: 0

    /** 缓存未命中 tokens */
    fun missTokens(): Int {
        val miss = promptCacheMissTokens ?: 0
        if (miss > 0) return miss
        val total = promptTokens ?: 0
        return (total - hitTokens()).coerceAtLeast(0)
    }

    /** 思考 token 数（包含在 completion_tokens 之内） */
    fun reasoningTokens(): Int = completionTokensDetails?.reasoningTokens ?: 0

    /** 输出 tokens */
    fun outTokens(): Int = completionTokens ?: 0

    /** 服务端搜索次数（tool_search + tool_image_search） */
    fun searchCount(): Int =
        (serverToolUse?.toolSearch ?: 0) + (serverToolUse?.toolImageSearch ?: 0)
}

data class PromptTokensDetails(
    @SerializedName("cached_tokens") val cachedTokens: Int? = null
)

data class CompletionTokensDetails(
    @SerializedName("reasoning_tokens") val reasoningTokens: Int? = null
)

data class ServerToolUse(
    @SerializedName("web_search_requests") val webSearchRequests: Int? = null,
    @SerializedName("web_fetch_requests") val webFetchRequests: Int? = null,
    @SerializedName("tool_search") val toolSearch: Int? = null,
    @SerializedName("tool_fetch") val toolFetch: Int? = null,
    @SerializedName("tool_image_search") val toolImageSearch: Int? = null
)

// ---------------- 流式（SSE）分块 ----------------

data class StreamChunk(
    val id: String? = null,
    val choices: List<StreamChoice>? = null,
    val usage: Usage? = null
)

data class StreamChoice(
    val index: Int = 0,
    val delta: DeltaContent? = null,
    @SerializedName("finish_reason") val finishReason: String? = null,
    /** v2.1：DeepSeek 服务端工具事件（call_started / call_completed / step_reasoning_done） */
    @SerializedName("server_tool_event") val serverToolEvent: ServerToolEvent? = null
)

data class DeltaContent(
    val role: String? = null,
    val content: String? = null,
    /** v2.1：思考过程增量（思考模式） */
    @SerializedName("reasoning_content") val reasoningContent: String? = null,
    /** v2.1：最后一块里一次性返回的完整工具调用与引用 */
    @SerializedName("server_tool_calls") val serverToolCalls: List<ServerToolStep>? = null,
    val annotations: List<Annotation>? = null
)

/** 流式 / 最终块里的服务端工具事件 */
data class ServerToolEvent(
    val type: String? = null,
    val step: Int? = null,
    val call: ServerToolCall? = null
)

data class ServerToolCall(
    val index: Int? = null,
    val id: String? = null,
    val type: String? = null,
    val kind: String? = null,
    val action: ServerToolAction? = null,
    val status: String? = null,
    val sources: List<WebSource>? = null,
    val error: ServerToolError? = null
)

data class ServerToolAction(
    val type: String? = null,
    val queries: List<String>? = null,
    val url: String? = null,
    val pattern: String? = null
)

data class WebSource(
    val type: String? = null,
    val url: String? = null,
    val title: String? = null,
    val snippet: String? = null,
    @SerializedName("site_name") val siteName: String? = null,
    @SerializedName("published_at") val publishedAt: String? = null
)

data class ServerToolError(val code: String? = null)

/** 最终块里的 server_tool_calls 步骤 */
data class ServerToolStep(
    val index: Int? = null,
    @SerializedName("reasoning_content") val reasoningContent: String? = null,
    val calls: List<ServerToolCall>? = null
)

data class Annotation(
    val type: String? = null,
    @SerializedName("url_citation") val urlCitation: UrlCitation? = null
)

data class UrlCitation(
    val url: String? = null,
    val title: String? = null,
    @SerializedName("start_index") val startIndex: Int? = null,
    @SerializedName("end_index") val endIndex: Int? = null
)

/** 一条引用来源（存进 chat_message.sourcesJson） */
data class SourceRef(val title: String = "", val url: String = "")