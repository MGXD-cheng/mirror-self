package com.mgxd.mirror.data.db.entity

/**
 * AI 服务配置实体。单例行（id=1）。
 * apiKey 字段存储的是经 Keystore 加密后的密文。
 */
data class ApiConfigEntity(
    val id: Long = 1L,

    var baseUrl: String = "https://api.deepseek.com/v1/chat/completions",
    var apiKeyEncrypted: String = "",   // 加密后的 API Key
    var model: String = "deepseek-chat",
    var visionModel: String = "deepseek-flash",  // 支持视觉（图片输入）的模型
    var maxTokens: Int = 1024,
    var temperature: Float = 0.8f,
    var enableFallback: Boolean = true,
    var timeoutSeconds: Int = 15,

    // ---- v2.1 新增加 ----
    /** 思考模式（DeepSeek thinking，开启后配合服务端联网搜索会自动触发深度思考搜索） */
    var thinkingEnabled: Boolean = true,
    /** 联网搜索（DeepSeek 服务端 deepseek_web_search 工具） */
    var webSearchEnabled: Boolean = true,
    /** 上下文 token 预算（分层上下文的总预算） */
    var contextBudget: Int = 32000,
    /** 自定义计价（元/百万 tokens，0=使用内置 DeepSeek 官方价表） */
    var priceHit: Float = 0f,
    var priceMiss: Float = 0f,
    var priceOut: Float = 0f
)