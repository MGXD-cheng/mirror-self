package com.mgxd.mirror.domain

import com.mgxd.mirror.data.db.entity.FactMemoryEntity
import com.mgxd.mirror.data.db.entity.UserProfileEntity
import kotlin.math.exp
import kotlin.math.min

/**
 * 记忆检索器（v2.1）—— 替换早期"17 个硬编码关键词 + 取重要度前 4 条"的做法。
 *
 * 评分公式：
 *   score = 重要度 × 1.0 + 相关度 × 3.0 + 新鲜度 × 1.5 + 命中次数加成
 *
 * - 重要度：importance(1-5) / 5，归一化到 0~1
 * - 相关度：用户输入与记忆内容的字符二元组重合率（0~1）
 *            + 画像兴趣/口头禅词命中加成
 * - 新鲜度：exp(-距今天数 / 30)，30 天半衰
 * - 命中次数加成：min(usedCount, 5) × 0.1（越常被想起越优先）
 *
 * 输出按 token 预算截断（默认 600 token），不再固定条数。
 */
object MemoryRetriever {

    data class Scored(val fact: FactMemoryEntity, val score: Double, val relevance: Double)

    /** 常见停用二元组（避免"什么""我们"这类词撑高相关度） */
    private val STOP_BIGRAMS = setOf(
        "什么", "怎么", "这个", "那个", "我们", "你们", "他们", "就是", "然后", "因为",
        "所以", "但是", "如果", "现在", "今天", "还有", "可以", "自己", "知道", "感觉",
        "觉得", "一个", "不是", "没有", "有点", "真的", "其实", "应该", "可能", "比较"
    )

    /**
     * 检索与当前输入最相关的记忆。
     *
     * @param candidates 候选池（建议 100 条 active 记忆）
     * @param userInput 用户当前输入
     * @param profile 用户画像（取 interests / catchphrases 作为相关度线索）
     * @param now 当前时间戳
     * @param tokenBudget 注入上限（token）
     * @param maxCount 条数硬上限
     */
    fun retrieve(
        candidates: List<FactMemoryEntity>,
        userInput: String,
        profile: UserProfileEntity,
        now: Long = System.currentTimeMillis(),
        tokenBudget: Int = 600,
        maxCount: Int = 8
    ): List<FactMemoryEntity> {
        if (candidates.isEmpty()) return emptyList()
        val inputBigrams = bigrams(userInput)
        val profileWords = profileKeywords(profile)
        val scored = candidates
            .filter { it.status == "active" && !isJunk(it.content) }
            .map { f ->
                val rel = relevance(inputBigrams, profileWords, userInput, f.content)
                val imp = f.importance.coerceIn(1, 5) / 5.0
                val days = if (f.createdAt > 0) (now - f.createdAt).coerceAtLeast(0) / 86_400_000.0 else 0.0
                val freshness = exp(-days / 30.0)
                val used = min(f.usedCount, 5) * 0.1
                Scored(f, imp * 1.0 + rel * 3.0 + freshness * 1.5 + used, rel)
            }
            .sortedWith(compareByDescending<Scored> { it.score }.thenByDescending { it.fact.importance })

        val picked = mutableListOf<FactMemoryEntity>()
        var usedTokens = 0
        for (s in scored) {
            if (picked.size >= maxCount) break
            val cost = TokenEstimator.estimate(s.fact.content) + 12
            if (usedTokens + cost > tokenBudget && picked.isNotEmpty()) break
            picked += s.fact
            usedTokens += cost
        }
        return picked
    }

    /** 字符二元组集合（去掉空白与标点，中文按字切、英文按词） */
    private fun bigrams(text: String): Set<String> {
        val clean = buildString {
            for (ch in text) if (ch.isLetterOrDigit()) append(ch.lowercaseChar())
        }
        if (clean.length < 2) return emptySet()
        val out = HashSet<String>()
        for (i in 0 until clean.length - 1) {
            val bg = clean.substring(i, i + 2)
            if (bg !in STOP_BIGRAMS) out.add(bg)
        }
        return out
    }

    private fun profileKeywords(p: UserProfileEntity): Set<String> {
        val words = mutableSetOf<String>()
        for (raw in listOf(p.interests, p.catchphrases, p.personality, p.identityDetail)) {
            raw.split(Regex("[,，、;；/|\\s]+"))
                .map { it.trim().trim('(', ')', '（', '）') }
                .filter { it.length in 2..10 }
                .forEach { words += it.lowercase() }
        }
        return words
    }

    /** 相关度 0~1：二元组重合率 + 画像词命中 */
    private fun relevance(
        inputBigrams: Set<String>,
        profileWords: Set<String>,
        userInput: String,
        content: String
    ): Double {
        if (inputBigrams.isEmpty()) return 0.0
        val factBigrams = bigrams(content)
        if (factBigrams.isEmpty()) return 0.0
        val overlap = factBigrams.count { it in inputBigrams }
        var rel = overlap.toDouble() / min(inputBigrams.size, 12).coerceAtLeast(1)
        // 画像词同时出现在输入与记忆里 → 额外加分
        val hits = profileWords.count { userInput.contains(it) && content.contains(it) }
        if (hits > 0) rel += hits * 0.15
        // 记忆里出现用户所问原词的直接命中
        if (userInput.length >= 2) {
            val q = userInput.filter { it.isLetterOrDigit() }
            if (q.length >= 2) {
                for (i in 0 until q.length - 1) {
                    val pair = q.substring(i, i + 2)
                    if (pair !in STOP_BIGRAMS && content.contains(pair)) {
                        rel += 0.05
                    }
                }
            }
        }
        return rel.coerceIn(0.0, 1.0)
    }

    /**
     * 过滤"脏记忆"：纯问句、过短、纯语气词。
     * 例：「你学校在哪？」「哈哈哈哈」「嗯」这类当作事实存下来没有任何价值。
     */
    fun isJunk(content: String): Boolean {
        val c = content.trim()
        if (c.length < 3) return true
        val qEnds = c.endsWith("?") || c.endsWith("？")
        if (qEnds && !c.contains("，") && !c.contains(",")) return true
        if (c.contains("什么") && c.contains("吗")) return true
        val questionWords = listOf("什么", "怎么", "为什么", "哪", "谁", "吗")
        val endsWithQ = questionWords.any { c.contains(it) } && (c.endsWith("？") || c.endsWith("?"))
        if (endsWithQ) return true
        // 纯语气词/表情
        if (c.all { !it.isLetterOrDigit() }) return true
        return false
    }
}