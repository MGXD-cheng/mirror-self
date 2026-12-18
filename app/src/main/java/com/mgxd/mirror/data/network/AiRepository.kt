package com.mgxd.mirror.data.network

import com.google.gson.Gson
import com.mgxd.mirror.data.db.entity.ApiConfigEntity
import com.mgxd.mirror.util.CryptoManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/** 一次 AI 调用的用量信息（供上层写入 usage_log 表） */
data class AiUsageInfo(
    val model: String,
    val source: String,
    val hitTokens: Int,
    val missTokens: Int,
    val outTokens: Int,
    val reasoningTokens: Int,
    val searchCount: Int
)

/** 流式调用的完整结果：正文 + 引用来源 + 用量 */
data class ChatStreamResult(
    val text: String,
    val sources: List<SourceRef> = emptyList(),
    val usage: Usage? = null
)

/**
 * AI 服务仓库：封装 DeepSeek（及其他 OpenAI 兼容接口）调用。
 * - 支持自定义 Base URL / API Key / 模型（文本模型 + 视觉模型）
 * - 支持 **SSE 流式输出**（聊天主链路）与非流式（画像分析、日记等后台任务）
 * - v2.1：思考模式（thinking）、DeepSeek 服务端联网搜索（deepseek_web_search）、
 *   usage 解析（缓存命中率 / 消费）与搜索事件回调
 * - 失败不再本地兜底，由上层给出离线提示
 */
class AiRepository {

    private var cachedService: AiApiService? = null

    private val gson = Gson()

    /** 用量监听：每次成功调用后回调，由 MirrorRepository 落库 */
    var usageListener: ((AiUsageInfo) -> Unit)? = null

    private fun getService(timeoutSeconds: Int): AiApiService {
        cachedService?.let { return it }

        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(logging)
            .connectTimeout(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .writeTimeout(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        return Retrofit.Builder()
            .baseUrl("https://api.deepseek.com/") // 占位，实际使用 @Url 传完整地址
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(AiApiService::class.java)
            .also { cachedService = it }
    }

    /** 上报一次调用的用量（无 usage 时不上报） */
    private fun reportUsage(model: String, source: String, usage: Usage?) {
        if (usage == null) return
        val info = AiUsageInfo(
            model = model,
            source = source,
            hitTokens = usage.hitTokens(),
            missTokens = usage.missTokens(),
            outTokens = usage.outTokens(),
            reasoningTokens = usage.reasoningTokens(),
            searchCount = usage.searchCount()
        )
        if (info.hitTokens == 0 && info.missTokens == 0 && info.outTokens == 0) return
        runCatching { usageListener?.invoke(info) }
    }

    /**
     * 非流式调用（后台任务用：画像分析、追问生成、日记、记忆整理等）。
     * @return AI 回复文本；失败抛异常
     */
    suspend fun chat(
        config: ApiConfigEntity,
        systemPrompt: String,
        userInput: String,
        usageTag: String = "other"
    ): String = withContext(Dispatchers.IO) {
        val apiKey = CryptoManager.decrypt(config.apiKeyEncrypted)
        if (apiKey.isEmpty()) throw ApiKeyMissingException()

        val model = config.model.ifEmpty { "deepseek-chat" }
        val service = getService(config.timeoutSeconds.coerceAtLeast(10))
        val request = ChatCompletionRequest(
            model = model,
            messages = listOf(
                ChatMessage(role = "system", content = systemPrompt),
                ChatMessage(role = "user", content = userInput)
            ),
            maxTokens = config.maxTokens,
            temperature = config.temperature
        )

        val response = service.chatCompletion(
            url = normalizeUrl(config.baseUrl),
            auth = "Bearer $apiKey",
            request = request
        )

        response.error?.let { throw IllegalStateException(it.message ?: "API 返回错误") }
        reportUsage(model, usageTag, response.usage)

        response.choices?.firstOrNull()?.message?.text()
            ?: throw IllegalStateException("AI 返回为空")
    }

    /**
     * 多轮消息的非流式调用（画像评估、日记汇总等需要完整对话上下文的场景）。
     */
    suspend fun chatMessages(
        config: ApiConfigEntity,
        messages: List<ChatMessage>,
        maxTokens: Int = config.maxTokens,
        usageTag: String = "other"
    ): String = withContext(Dispatchers.IO) {
        val apiKey = CryptoManager.decrypt(config.apiKeyEncrypted)
        if (apiKey.isEmpty()) throw ApiKeyMissingException()

        val model = config.model.ifEmpty { "deepseek-chat" }
        val service = getService(config.timeoutSeconds.coerceAtLeast(10))
        val request = ChatCompletionRequest(
            model = model,
            messages = messages,
            maxTokens = maxTokens,
            temperature = config.temperature
        )
        val response = service.chatCompletion(
            url = normalizeUrl(config.baseUrl),
            auth = "Bearer $apiKey",
            request = request
        )
        response.error?.let { throw IllegalStateException(it.message ?: "API 返回错误") }
        reportUsage(model, usageTag, response.usage)
        response.choices?.firstOrNull()?.message?.text()
            ?: throw IllegalStateException("AI 返回为空")
    }

    /**
     * 流式调用（聊天主链路）。
     * 每收到一段增量文本就回调 [onDelta]（在 IO 线程），全部结束后返回完整结果。
     *
     * v2.1 新增：
     * - [enableThinking]：开启思考模式（delta.reasoning_content 通过 [onThinkingDelta] 回传）
     * - [enableWebSearch]：声明 DeepSeek 服务端联网工具 deepseek_web_search
     *   （思考开 = 深度思考搜索；思考关 = 普通联网搜索；是否搜索由模型判断）
     * - [onSearchEvent]：搜索/阅读进程的小提示，直接可用于 UI
     *
     * @param messages 完整消息列表（system + 多轮历史 + 当前输入）
     * @param useVision 是否使用视觉模型（消息中含图片时）
     * @throws NoNetworkException 无网络
     * @throws ApiKeyMissingException 未配置 Key
     * @throws ApiHttpException 接口返回非 2xx
     */
    suspend fun chatStream(
        config: ApiConfigEntity,
        messages: List<ChatMessage>,
        useVision: Boolean = false,
        usageTag: String = "chat",
        enableThinking: Boolean = false,
        enableWebSearch: Boolean = false,
        onDelta: (String) -> Unit,
        onThinkingDelta: ((String) -> Unit)? = null,
        onSearchEvent: ((String) -> Unit)? = null
    ): ChatStreamResult = withContext(Dispatchers.IO) {
        val apiKey = CryptoManager.decrypt(config.apiKeyEncrypted)
        if (apiKey.isEmpty()) throw ApiKeyMissingException()

        val model = if (useVision) config.visionModel.ifEmpty { "deepseek-flash" }
        else config.model.ifEmpty { "deepseek-chat" }

        // DeepSeek 专有字段只在 DeepSeek 模型上使用（其他 OpenAI 兼容接口传了会 400）
        val isDeepSeek = model.startsWith("deepseek")
        val thinking = if (enableThinking && isDeepSeek) ThinkingConfig("enabled") else null
        // 文档要求 deepseek_web_search 必须用 deepseek-flash
        val tools = if (enableWebSearch && model.startsWith("deepseek-flash")) {
            listOf(ToolSpec("deepseek_web_search"))
        } else null

        val body = ChatCompletionRequest(
            model = model,
            messages = messages,
            maxTokens = config.maxTokens,
            temperature = config.temperature,
            stream = true,
            thinking = thinking,
            tools = tools,
            streamOptions = StreamOptions(includeUsage = true)
        )
        val json = gson.toJson(body)

        val client = streamClient(config.timeoutSeconds.coerceAtLeast(20))
        val request = Request.Builder()
            .url(normalizeUrl(config.baseUrl))
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Accept", "text/event-stream")
            .addHeader("Content-Type", "application/json")
            .post(json.toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val err = try {
                    response.body?.string().orEmpty()
                } catch (e: Exception) {
                    ""
                }
                throw ApiHttpException(response.code, err.take(300))
            }
            val source = response.body?.source() ?: throw IllegalStateException("响应体为空")
            val sb = StringBuilder()
            var finalUsage: Usage? = null
            val sources = LinkedHashMap<String, SourceRef>()

            while (true) {
                val line = try {
                    source.readUtf8Line()
                } catch (e: Exception) {
                    // 读流中断：已收到的内容照常返回，避免整段丢失
                    break
                } ?: break
                if (line.isEmpty()) continue
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty()) continue
                if (data == "[DONE]") break
                try {
                    val chunk = gson.fromJson(data, StreamChunk::class.java) ?: continue
                    chunk.usage?.let { finalUsage = it }

                    val choice = chunk.choices?.firstOrNull() ?: continue

                    // 搜索/阅读事件
                    choice.serverToolEvent?.let { ev ->
                        when (ev.type) {
                            "call_started" -> {
                                val action = ev.call?.action
                                val queries = action?.queries.orEmpty()
                                when {
                                    queries.isNotEmpty() -> onSearchEvent?.invoke(
                                        "正在搜索：" + queries.joinToString(" / ").take(50)
                                    )
                                    action?.url != null -> onSearchEvent?.invoke(
                                        "正在阅读：" + action.url.take(60)
                                    )
                                }
                            }
                            "call_completed" -> {
                                collectSources(ev.call, sources)
                            }
                        }
                    }

                    val delta = choice.delta ?: continue
                    delta.reasoningContent?.let { if (it.isNotEmpty()) onThinkingDelta?.invoke(it) }
                    delta.content?.let { d ->
                        if (d.isNotEmpty()) {
                            sb.append(d)
                            onDelta(d)
                        }
                    }
                    // 最终块一次性带回完整 server_tool_calls 与 annotations
                    delta.serverToolCalls?.forEach { step ->
                        step.calls?.forEach { collectSources(it, sources) }
                    }
                    delta.annotations?.forEach { a ->
                        val uc = a.urlCitation
                        val url = uc?.url
                        if (!url.isNullOrBlank()) {
                            sources.putIfAbsent(url, SourceRef(uc.title?.ifBlank { url } ?: url, url))
                        }
                    }
                } catch (e: Exception) {
                    // 单个坏块忽略，不影响整体
                }
            }

            reportUsage(model, usageTag, finalUsage)

            ChatStreamResult(
                text = sb.toString(),
                sources = sources.values.toList(),
                usage = finalUsage
            )
        }
    }

    /** 收集一次服务端工具调用产生的来源（搜索结果 / 打开的网页） */
    private fun collectSources(call: ServerToolCall?, out: MutableMap<String, SourceRef>) {
        if (call == null) return
        call.sources?.forEach { s ->
            val url = s.url
            if (!url.isNullOrBlank()) {
                out.putIfAbsent(url, SourceRef(s.title?.ifBlank { s.siteName ?: url } ?: url, url))
            }
        }
    }

    /**
     * 连接自检：用当前配置发送一条极短请求，返回人类可读的诊断结果。
     */
    suspend fun testConnection(config: ApiConfigEntity): String = withContext(Dispatchers.IO) {
        val apiKey = CryptoManager.decrypt(config.apiKeyEncrypted)
        if (apiKey.isEmpty()) return@withContext "❌ API Key 未配置（请先在设置页填入）"

        val service = getService(config.timeoutSeconds.coerceAtLeast(10))
        val request = ChatCompletionRequest(
            model = config.model.ifEmpty { "deepseek-chat" },
            messages = listOf(ChatMessage(role = "user", content = "ping")),
            maxTokens = 64,
            temperature = 0f
        )
        try {
            val response = service.chatCompletion(
                url = normalizeUrl(config.baseUrl),
                auth = "Bearer $apiKey",
                request = request
            )
            response.error?.let { return@withContext "❌ 接口返回错误：${it.message}" }
            val content = response.choices?.firstOrNull()?.message?.text()
            if (content != null) {
                "✅ 连接成功！AI 响应：${content.take(40)}"
            } else {
                "⚠️ 已连接（模型：${request.model}），但返回内容为空。" +
                    "常见原因：maxTokens 偏小、模型是纯推理模型、或该模型名不支持 chat 接口"
            }
        } catch (e: Exception) {
            val msg = e.message ?: "未知错误"
            if (msg.contains("404")) {
                "❌ HTTP 404：请检查 Base URL 是否为完整接口地址，如 https://api.deepseek.com/v1/chat/completions"
            } else {
                "❌ 连接失败：$msg"
            }
        }
    }

    /** 流式专用 client：读超时放宽，允许边生成边读 */
    private fun streamClient(readTimeoutSeconds: Int): OkHttpClient {
        return OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSeconds.toLong(), TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    companion object {
        private const val DEFAULT_URL = "https://api.deepseek.com/v1/chat/completions"

        /**
         * Base URL 智能归一化：兼容各种填法
         * - https://api.deepseek.com                  → + /chat/completions
         * - https://api.deepseek.com/v1                → + /chat/completions
         * - https://api.deepseek.com/v1/chat           → + /completions
         * - https://api.deepseek.com/v1/chat/completions → 原样
         * - https://api.xxx.com/chat/completions        → 原样
         */
        fun normalizeUrl(raw: String): String {
            val url = raw.trim().trimEnd('/')
            if (url.isBlank()) return DEFAULT_URL
            if (url.contains("/chat/completions")) return url
            val segments = url.split('/').filter { it.isNotEmpty() }
            val last = segments.lastOrNull()?.lowercase()
            return when {
                last == "v1" -> "$url/chat/completions"
                last == "chat" -> "$url/completions"
                else -> "$url/chat/completions"
            }
        }
    }
}

/** 未配置 API Key */
class ApiKeyMissingException : IllegalStateException("API Key 未配置")

/** 无网络连接 */
class NoNetworkException : IllegalStateException("当前无网络")

/** 接口返回非 2xx */
class ApiHttpException(val code: Int, val body: String) :
    IllegalStateException("HTTP $code: $body")