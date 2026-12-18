package com.mgxd.mirror.domain

/**
 * 轻量 token 估算器（v2.1）。
 *
 * 不引入 tokenizer 库（体积大、需要本地词表），用经验公式近似：
 * - CJK 字符（中文/日文/韩文/全角符号）≈ 1 token / 字
 * - 其他字符（ASCII、英文、数字）≈ 4 字符 / token
 *
 * 偏差在 ±15% 以内，足够做上下文预算分配；真实用量以 DeepSeek 返回的 usage 为准。
 */
object TokenEstimator {

    fun estimate(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (ch.code >= 0x2E80) cjk++ else other++
        }
        return cjk + (other + 3) / 4
    }

    fun estimateAll(texts: List<String>): Int = texts.sumOf { estimate(it) }

    /** 消息列表的 token 估算（含每条时间戳前缀的开销，约 +8 token/条） */
    fun estimateMessages(contents: List<String>): Int =
        contents.sumOf { estimate(it) + 8 }
}