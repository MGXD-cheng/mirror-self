package com.mgxd.mirror.domain

import java.time.Instant
import java.time.ZoneId

/**
 * DeepSeek 官方计价表（v2.1）。
 *
 * 单位：元 / 百万 tokens。
 * 空闲时段 = 高峰时段的一半。
 * 高峰时段：北京时间周一至周五（不含法定节假日）9:00-12:00、14:00-18:00；其余（含周末）为空闲。
 *
 * 来源：https://api-docs.deepseek.com/zh-cn/quick_start/pricing
 * （若今后官方调价，可在设置页填「自定义计价」覆盖，无需改代码）
 */
object DeepSeekPricing {

    data class Price(val hit: Double, val miss: Double, val out: Double)

    private val SHANGHAI = ZoneId.of("Asia/Shanghai")

    /** 是否处于高峰时段（按北京时间判定，周末一律空闲） */
    fun isPeak(ts: Long = System.currentTimeMillis()): Boolean {
        val bj = Instant.ofEpochMilli(ts).atZone(SHANGHAI)
        val dow = bj.dayOfWeek.value
        if (dow == 6 || dow == 7) return false
        val h = bj.hour
        return h in 9..11 || h in 14..17
    }

    /** 内置价表（按模型名 + 时段） */
    fun builtinPrice(model: String, ts: Long = System.currentTimeMillis()): Price {
        val peak = isPeak(ts)
        return if (model.lowercase().contains("pro")) {
            if (peak) Price(0.30, 9.0, 27.0) else Price(0.15, 4.5, 13.5)
        } else {
            // deepseek-flash / deepseek-chat / 其他 OpenAI 兼容模型：按 flash 价目估算
            if (peak) Price(0.04, 2.0, 8.0) else Price(0.02, 1.0, 4.0)
        }
    }

    /**
     * 实际使用的单价：三项自定义价都 >0 时用自定义，否则用内置价表。
     */
    fun effectivePrice(
        model: String,
        ts: Long,
        customHit: Float,
        customMiss: Float,
        customOut: Float
    ): Price {
        if (customHit > 0f && customMiss > 0f && customOut > 0f) {
            return Price(customHit.toDouble(), customMiss.toDouble(), customOut.toDouble())
        }
        return builtinPrice(model, ts)
    }

    /** 单次调用费用估算（元） */
    fun cost(
        model: String,
        ts: Long,
        hitTokens: Int,
        missTokens: Int,
        outTokens: Int,
        customHit: Float = 0f,
        customMiss: Float = 0f,
        customOut: Float = 0f
    ): Double {
        if (hitTokens <= 0 && missTokens <= 0 && outTokens <= 0) return 0.0
        val p = effectivePrice(model, ts, customHit, customMiss, customOut)
        return (hitTokens * p.hit + missTokens * p.miss + outTokens * p.out) / 1_000_000.0
    }
}