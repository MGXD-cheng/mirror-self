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

/**
 * AI 服务仓库：封装 DeepSeek（及其他 OpenAI 兼容接口）调用。
 * - 支持自定义 Base URL / API Key / 模型（文本模型 + 视觉模型）
 * - 支持 **SSE 流式输出**（聊天主链路）与非流式（画像分析、日记等后台任务）
 * - 失败不再本地兜底，由上层给出离线提示
 */
class AiRepository {

    private var cachedService: AiApiService? = null

    private val gson = Gson()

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

    /**
     * 非流式调用（后台任务用：画像分析、追问生成、日记、记忆整理等）。
     * @return AI 回复文本；失败抛异常
     */
    suspend fun chat(
        config: ApiConfigEntity,
        systemPrompt: String,
        userInput: String
    ): String = withContext(Dispatchers.IO) {
        val apiKey = CryptoManager.decrypt(config.apiKeyEncrypted)
        if (apiKey.isEmpty()) throw ApiKeyMissingException()

        val service = getService(config.timeoutSeconds.coerceAtLeast(10))
        val request = ChatCompletionRequest(
            model = config.model.ifEmpty { "deepseek-chat" },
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

        response.choices?.firstOrNull()?.message?.text()
            ?: throw IllegalStateException("AI 返回为空")
    }

    /**
     * 多轮消息的非流式调用（画像评估、日记汇总等需要完整对话上下文的场景）。
     */
    suspend fun chatMessages(
        config: ApiConfigEntity,
        messages: List<ChatMessage>,
        maxTokens: Int = config.maxTokens
    ): String = withContext(Dispatchers.IO) {
        val apiKey = CryptoManager.decrypt(config.apiKeyEncrypted)
        if (apiKey.isEmpty()) throw ApiKeyMissingException()

        val service = getService(config.timeoutSeconds.coerceAtLeast(10))
        val request = ChatCompletionRequest(
            model = config.model.ifEmpty { "deepseek-chat" },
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
        response.choices?.firstOrNull()?.message?.text()
            ?: throw IllegalStateException("AI 返回为空")
    }

    /**
     * 流式调用（聊天主链路）。
     * 每收到一段增量文本就回调 [onDelta]（在 IO 线程），全部结束后返回完整文本。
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
        onDelta: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val apiKey = CryptoManager.decrypt(config.apiKeyEncrypted)
        if (apiKey.isEmpty()) throw ApiKeyMissingException()

        val model = if (useVision) config.visionModel.ifEmpty { "deepseek-flash" }
        else config.model.ifEmpty { "deepseek-chat" }

        val body = ChatCompletionRequest(
            model = model,
            messages = messages,
            maxTokens = config.maxTokens,
            temperature = config.temperature,
            stream = true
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
                    val chunk = gson.fromJson(data, StreamChunk::class.java)
                    val delta = chunk?.choices?.firstOrNull()?.delta?.content
                    if (!delta.isNullOrEmpty()) {
                        sb.append(delta)
                        onDelta(delta)
                    }
                } catch (e: Exception) {
                    // 单个坏块忽略，不影响整体
                }
            }
            sb.toString()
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