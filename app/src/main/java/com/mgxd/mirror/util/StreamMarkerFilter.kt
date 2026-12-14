package com.mgxd.mirror.util

/**
 * 流式输出中的「隐藏标记」过滤器。
 *
 * 场景：prompt 里要求 AI 在回复末尾输出 `[[PSYCH:humorStyle=喜欢自嘲]]` 这类结构化回写标记。
 * 这些标记是给客户端解析用的，**绝不能出现在界面和数据库里**。
 *
 * 流式（逐字增量）时标记会被切成碎片，所以需要一个能"暂缓输出"的缓冲：
 * - 遇到 `[[` 就进入疑似标记状态，先把内容扣住不输出
 * - 若后续确认是完整标记 → 丢弃（真正解析由 [PsychMarkerParser] 在全文上做）
 * - 若不是标记（比如用户/模型真的输出了 `[[某词`）→ 原样吐出，不吞字
 */
class StreamMarkerFilter {

    private val buf = StringBuilder()

    /** 喂入一段增量，返回**可以安全显示**的部分 */
    fun feed(delta: String): String {
        if (delta.isEmpty()) return ""
        buf.append(delta)
        val out = StringBuilder()
        while (true) {
            val start = buf.indexOf("[[")
            if (start < 0) {
                out.append(buf)
                buf.setLength(0)
                break
            }
            // 起始标记之前的内容可以安全输出
            out.append(buf.substring(0, start))
            buf.delete(0, start)
            // 此时 buf 以 "[[" 开头
            val end = buf.indexOf(PsychMarkerParser.CLOSE)
            if (end >= 0) {
                // 完整标记：丢弃
                buf.delete(0, end + PsychMarkerParser.CLOSE.length)
                continue
            }
            // 还没闭合：如果是明确的非 PSYCH 前缀，就直接吐出，避免卡住正常文本
            if (buf.length > 2 && !PsychMarkerParser.OPEN_PREFIX.startsWith(buf.toString().take(PsychMarkerParser.OPEN_PREFIX.length))) {
                out.append(buf[0])
                buf.deleteCharAt(0)
                continue
            }
            // 尚未确认 → 继续等待后续 chunk
            break
        }
        return out.toString()
    }

    /** 流结束：把仍然扣着的残余吐出来（不会是合法标记了） */
    fun flush(): String {
        val rest = buf.toString()
        buf.setLength(0)
        return rest
    }
}

/**
 * 解析 AI 回复里的心理学回写标记。
 *
 * 格式：`[[PSYCH:humorStyle=喜欢自嘲，常拿自己开玩笑]]`，可连续多个。
 */
object PsychMarkerParser {

    const val CLOSE = "]]"
    const val OPEN_PREFIX = "[[PSYCH:"

    private val REGEX = Regex("""\[\[PSYCH:([A-Za-z]+)=(.+?)]]""", RegexOption.DOT_MATCHES_ALL)

    /** 允许的 9 个维度 key（防止模型瞎编字段写坏数据） */
    val VALID_KEYS = setOf(
        "bigFive", "decisionStyle", "emotionRegulation", "socialPreference", "values",
        "stressCoping", "attachmentStyle", "humorStyle", "perfectionism"
    )

    /** 提取出 (key, value) 列表 */
    fun parse(text: String): List<Pair<String, String>> =
        REGEX.findAll(text)
            .mapNotNull { m ->
                val key = m.groupValues[1]
                val value = m.groupValues[2].trim()
                if (key in VALID_KEYS && value.isNotBlank()) key to value.take(80) else null
            }
            .toList()

    /** 去掉所有标记，得到干净正文 */
    fun strip(text: String): String =
        REGEX.replace(text, "").trim()
}
