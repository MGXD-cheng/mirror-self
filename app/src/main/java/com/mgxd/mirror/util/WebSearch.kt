package com.mgxd.mirror.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 轻量联网搜索（用于聊天里遇到不认识的梗 / 新词时查一下）。
 *
 * 设计原则：**失败绝不打扰聊天**，超时短、异常吞掉、返回空串即可。
 * 走 DuckDuckGo 的 HTML lite 页面，无需额外 API Key。
 */
object WebSearch {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 搜索并返回前几条结果的摘要文本（"标题：简述" 逐行）。
     * @return 失败或没结果返回空串
     */
    suspend fun search(query: String, limit: Int = 3): String = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext ""
        try {
            val url = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8")
            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
                )
                .build()
            val html = client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                resp.body?.string().orEmpty()
            }
            if (html.isBlank()) return@withContext ""
            parse(html).take(limit).joinToString("\n") { (title, snippet) ->
                if (snippet.isBlank()) "· $title" else "· $title —— $snippet"
            }
        } catch (e: Exception) {
            ""
        }
    }

    /** 从结果页提取 (标题, 摘要) */
    private fun parse(html: String): List<Pair<String, String>> {
        val results = mutableListOf<Pair<String, String>>()
        try {
            val titleRegex = Regex(
                """class="result__a"[^>]*>(.*?)</a>""",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )
            val snippetRegex = Regex(
                """class="result__snippet"[^>]*>(.*?)</a>""",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )
            val titles = titleRegex.findAll(html).map { clean(it.groupValues[1]) }.toList()
            val snippets = snippetRegex.findAll(html).map { clean(it.groupValues[1]) }.toList()
            for (i in titles.indices) {
                val snippet = snippets.getOrNull(i) ?: ""
                if (titles[i].isNotBlank()) results += titles[i] to snippet
                if (results.size >= 6) break
            }
        } catch (e: Exception) {
            // 解析失败返回已解析到的部分
        }
        return results
    }

    /** 去标签、去实体、压缩空白 */
    private fun clean(raw: String): String {
        val amp = "\u0026"
        return raw
            .replace(Regex("<[^>]+>"), "")
            .replace(amp + "amp;", amp)
            .replace(amp + "quot;", "\"")
            .replace(amp + "#x27;", "'")
            .replace(amp + "lt;", "<")
            .replace(amp + "gt;", ">")
            .replace(amp + "nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * 从一句聊天里提取要搜的关键词。
     * 例如"这个 xswl 是什么梗啊" → "xswl"；"你认识王小明吗" → "王小明"
     */
    fun extractQuery(input: String, maxLen: Int = 20): String {
        val cleaned = input.trim()
        if (cleaned.isEmpty()) return ""
        // 1. 优先取英文/拼音缩写（网络梗常见形态）
        Regex("[A-Za-z]{2,12}").find(cleaned)?.let { return it.value }

        // 2. 去掉问句壳子和常见虚词，取最长的中文片段
        val stripped = cleaned
            .replace(Regex("[？?！!。，,、~…]+"), " ")
            .replace("什么意思", " ")
            .replace("是什么梗", " ")
            .replace("什么梗", " ")
            .replace("这个", " ")
            .replace("那个", " ")
            .replace("是啥", " ")
            .replace("是谁", " ")
            .replace("什么鬼", " ")
            .replace("你知道吗", " ")
            .replace("你认识", " ")
            .replace("啊", " ")
            .replace("呀", " ")
            .replace("吗", " ")
            .trim()
        val longest = stripped.split(' ', '\n')
            .map { it.trim() }
            .filter { it.length >= 2 }
            .maxByOrNull { it.length }
            ?: return ""
        return longest.take(maxLen)
    }
}