package com.mgxd.mirror.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 时间标注工具（v2.1）：把「现在几点」「这条消息是什么时候说的」告诉模型。
 *
 * 模型没有时间感的话，会把三天前的对话当成刚刚发生。
 * 所有时间文本都进入**动态段**或消息前缀，不破坏 system 固定前缀的缓存。
 */
object TimeLabels {

    private val weekdayNames = listOf("", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
    private val hhmm = DateTimeFormatter.ofPattern("HH:mm")

    private fun toLocal(ts: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(ts), ZoneId.systemDefault())

    /** 当前时间的完整表述：2026-12-18 星期五 14:45 */
    fun nowText(now: Long = System.currentTimeMillis()): String {
        val dt = toLocal(now)
        return "${dt.toLocalDate()} ${weekdayNames[dt.dayOfWeek.value]} ${dt.format(hhmm)}"
    }

    /** 消息时间戳（给模型看）：今天 22:45 / 昨天 09:12 / 12月16日 08:30 / 2025年12月16日 08:30 */
    fun messageStamp(ts: Long, now: Long = System.currentTimeMillis()): String {
        val dt = toLocal(ts)
        val today = toLocal(now).toLocalDate()
        val date = dt.toLocalDate()
        val hm = dt.format(hhmm)
        return when {
            date == today -> "今天 $hm"
            date == today.minusDays(1) -> "昨天 $hm"
            date.year == today.year -> "${date.monthValue}月${date.dayOfMonth}日 $hm"
            else -> "${date.year}年${date.monthValue}月${date.dayOfMonth}日 $hm"
        }
    }

    /**
     * 距上次对话多久（给模型的上下文提示）。
     * 不到 30 分钟不提示（没必要），更久则给一句。
     */
    fun gapText(lastTs: Long, now: Long = System.currentTimeMillis()): String {
        if (lastTs <= 0L) return ""
        val diff = now - lastTs
        val minutes = diff / 60000
        val hours = minutes / 60
        val days = hours / 24
        return when {
            minutes < 30 -> ""
            minutes < 60 -> "距上一条消息已过去 ${minutes} 分钟"
            hours < 24 -> "距上一条消息已过去 ${hours} 小时"
            days < 30 -> "距上一条消息已过去 ${days} 天"
            else -> "距上一条消息已过去 ${days / 30} 个月"
        }
    }

    /** 日期（用于 eventDate 比较） */
    fun dateOf(ts: Long): LocalDate = toLocal(ts).toLocalDate()
}