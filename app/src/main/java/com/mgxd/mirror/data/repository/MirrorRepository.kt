package com.mgxd.mirror.data.repository

import android.content.Context
import com.mgxd.mirror.data.db.AppDatabase
import com.mgxd.mirror.data.db.entity.ApiConfigEntity
import com.mgxd.mirror.data.db.entity.ChatMessageEntity
import com.mgxd.mirror.data.db.entity.FactMemoryEntity
import com.mgxd.mirror.data.db.entity.ScheduleEventEntity
import com.mgxd.mirror.data.db.entity.UserProfileEntity
import com.mgxd.mirror.data.network.AiRepository
import com.mgxd.mirror.data.network.ApiHttpException
import com.mgxd.mirror.data.network.ApiKeyMissingException
import com.mgxd.mirror.domain.ActiveGreetings
import com.mgxd.mirror.domain.ActiveMessenger
import com.mgxd.mirror.domain.ContextAssembler
import com.mgxd.mirror.domain.EntityCuriosity
import com.mgxd.mirror.domain.MemoryRetriever
import com.mgxd.mirror.domain.TimeLabels
import com.mgxd.mirror.domain.TokenEstimator
import com.mgxd.mirror.domain.FactExtractor
import com.mgxd.mirror.domain.FallbackReplies
import com.mgxd.mirror.domain.ProfileAnalyzer
import com.mgxd.mirror.domain.PromptBuilder
import com.mgxd.mirror.domain.ScheduleGenerator
import com.mgxd.mirror.util.CryptoManager
import com.mgxd.mirror.util.NetworkMonitor
import com.mgxd.mirror.util.SensitiveDataMasker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/**
 * 一次聊天发送的结果。
 * 失败时 [needRetry] 为 true，界面把用户那条消息标红并提供"重发"。
 */
data class ChatSendResult(
    val ok: Boolean,
    val errorMessage: String? = null,
    val needRetry: Boolean = false
)

/**
 * AI 整理记忆库的预览结果（不会直接改库）。
 * [items] 为整理后的完整列表（id>0 表示更新已有，id=0 表示新增）；
 * [removedIds] 为原库中未出现在结果里的条目（待删除）。
 */
data class OrganizePreview(
    val items: List<FactMemoryEntity>,
    val removedIds: List<Long>,
    val errorMessage: String? = null
) {
    val isEmpty: Boolean get() = items.isEmpty() && removedIds.isEmpty()
}

/**
 * 数据聚合仓库：统一协调数据库、AI 服务、画像学习、日程生成。
 */
class MirrorRepository(context: Context) {

    private val appContext: Context = context.applicationContext
    private val db = AppDatabase.getInstance(context)
    private val aiRepository = AiRepository()

    private val dateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val weekdayNames = listOf("", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")

    init {
        // v2.1：任何一次 AI 调用的 usage 都落库（缓存命中率 / 消费统计）
        aiRepository.usageListener = { info ->
            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                runCatching {
                    val cfg = db.apiConfigDao.getConfig()
                    val ts = System.currentTimeMillis()
                    val cost = com.mgxd.mirror.domain.DeepSeekPricing.cost(
                        model = info.model,
                        ts = ts,
                        hitTokens = info.hitTokens,
                        missTokens = info.missTokens,
                        outTokens = info.outTokens,
                        customHit = cfg?.priceHit ?: 0f,
                        customMiss = cfg?.priceMiss ?: 0f,
                        customOut = cfg?.priceOut ?: 0f
                    )
                    db.usageLogDao.insert(
                        com.mgxd.mirror.data.db.entity.UsageLogEntity(
                            ts = ts,
                            model = info.model,
                            source = info.source,
                            hitTokens = info.hitTokens,
                            missTokens = info.missTokens,
                            outTokens = info.outTokens,
                            reasoningTokens = info.reasoningTokens,
                            searchCount = info.searchCount,
                            cost = cost
                        )
                    )
                }
            }
        }
    }

    // ---------- 用户画像 ----------

    suspend fun getProfile(): UserProfileEntity {
        return db.userProfileDao.getProfile() ?: UserProfileEntity().also {
            db.userProfileDao.upsert(it)
        }
    }

    suspend fun saveProfile(profile: UserProfileEntity) {
        db.userProfileDao.upsert(profile)
    }

    suspend fun completeOnboarding(
        identity: String,
        wake: String,
        sleep: String,
        commute: String,
        workStart: String,
        workEnd: String,
        personality: String,
        interests: String,
        catchphrases: String,
        toneWords: String,
        psychologyJson: String = "{}"
    ) {
        val profile = getProfile()
        ProfileAnalyzer.applyOnboarding(
            profile, identity, wake, sleep, commute, workStart, workEnd,
            personality, interests, catchphrases, toneWords, psychologyJson
        )
        db.userProfileDao.upsert(profile)
        // 测评完成后立即生成未来一周日程
        generateWeekSchedule(profile)
    }

    // ---------- 日程 ----------

    suspend fun getEventsForDate(date: LocalDate): List<ScheduleEventEntity> {
        return db.scheduleEventDao.getByDate(date.toString())
    }

    suspend fun getUpcomingEvents(limit: Int = 30): List<ScheduleEventEntity> {
        return db.scheduleEventDao.getUpcoming(LocalDate.now().toString(), limit)
    }

    /** 确保某天有日程；没有则生成。返回当天日程。 */
    suspend fun ensureScheduleForDate(date: LocalDate): List<ScheduleEventEntity> {
        val existing = db.scheduleEventDao.getByDate(date.toString())
        if (existing.isNotEmpty()) return existing
        val profile = getProfile()
        val events = ScheduleGenerator.generateForDate(profile, date)
        db.scheduleEventDao.insertAll(events)
        return events
    }

    /** 生成未来 N 天日程（幂等：已存在的日期跳过） */
    suspend fun generateWeekSchedule(profile: UserProfileEntity, days: Int = 7) {
        val today = LocalDate.now()
        for (i in 0 until days) {
            val date = today.plusDays(i.toLong())
            if (db.scheduleEventDao.getByDate(date.toString()).isEmpty()) {
                val events = ScheduleGenerator.generateForDate(profile, date)
                db.scheduleEventDao.insertAll(events)
            }
        }
    }

    suspend fun updateEvent(event: ScheduleEventEntity) {
        db.scheduleEventDao.update(event)
    }

    /** 重新生成指定日期日程（用户手动触发） */
    suspend fun regenerateDate(date: LocalDate) {
        db.scheduleEventDao.deleteByDate(date.toString())
        val profile = getProfile()
        val events = ScheduleGenerator.generateForDate(profile, date)
        db.scheduleEventDao.insertAll(events)
    }

    // ---------- 聊天 ----------

    suspend fun getRecentMessages(limit: Int = 50): List<ChatMessageEntity> {
        return db.chatMessageDao.getRecent(limit).sortedBy { it.timestamp }
    }

    /**
     * 分页：取比 [beforeTs] 更早的一页（升序返回）。
     * 聊天页上滑/下拉加载更多时使用，每页默认 50 条。
     */
    suspend fun getMessagesBefore(beforeTs: Long, limit: Int = 50): List<ChatMessageEntity> {
        return db.chatMessageDao.getPageBefore(beforeTs, limit).sortedBy { it.timestamp }
    }

    /** 删除单条消息（条目 3：可单条删除） */
    suspend fun deleteMessage(id: Long) {
        db.chatMessageDao.delete(id)
    }

    /** 全部消息（导出用） */
    suspend fun getAllMessages(): List<ChatMessageEntity> = db.chatMessageDao.getAll()

    suspend fun saveMessage(
        sender: String,
        content: String,
        timestamp: Long = System.currentTimeMillis(),
        imagePath: String = "",
        status: String = ChatMessageEntity.STATUS_SENT
    ): ChatMessageEntity {
        val msg = ChatMessageEntity(
            sender = sender,
            content = content,
            timestamp = timestamp,
            isSensitive = isSensitive(content),
            status = status,
            imagePath = imagePath
        )
        val id = db.chatMessageDao.insert(msg)
        msg.id = id
        // 注意：不再裁剪历史消息（v2.0 起全量保留，界面靠分页加载）
        return msg
    }

    /**
     * 随机决定本次回复的目标长度（短:中:长 = 3:5:2）。
     * 短=1-5字/一个表情；中=10-30字；长=30字以上。
     */
    private fun pickReplyLength(): String {
        val roll = kotlin.random.Random.nextInt(10)
        return when {
            roll < 3 -> "极短（一两个字或一个表情即可，不要扩展）"
            roll < 8 -> "简短（10-30字，两三句话）"
            else -> "稍长（30字以上，但仍是口语聊天，不是小作文）"
        }
    }

    /**
     * 将一段文本按句末标点/换行拆成多条消息（像真人逐句发送）。
     * 保留标点符号，过滤空白；无法拆分时整体返回。
     */
    private fun splitSentences(text: String): List<String> {
        val trimmed = text.trim()
        if (trimmed.isBlank()) return emptyList()
        val parts = trimmed
            .split(Regex("(?<=[。！？!?…\\n])"))
            .map { it.trim() }
            .filter { it.isNotBlank() }
        return parts.ifEmpty { listOf(trimmed) }
    }

    /**
     * 按话题复杂度动态决定上下文轮数（返回"轮"，1 轮 = 用户 + 镜像各一条）。
     * - 打招呼 / 短句闲聊：4 轮（8 条）
     * - 一般聊天：8 轮（16 条）
     * - 倾诉、回忆往事、追问细节、做计划：15 轮（30 条）
     *
     * 更早的内容不丢弃，而是走画像里的 chatSummary（滚动摘要）。
     */
    private fun pickContextTurns(userInput: String): Int {
        val deepSignals = listOf(
            "为什么", "怎么回事", "还记得", "之前", "那次", "以前", "当时", "聊聊", "说说",
            "我想说", "难受", "烦", "帮我想", "计划", "最近", "一直", "老是", "压力", "纠结"
        )
        val isDeep = deepSignals.any { userInput.contains(it) }
        return when {
            userInput.length <= 8 && !isDeep -> 4
            isDeep -> 15
            else -> 8
        }
    }

    /**
     * 用户发消息 → 学习画像 → 构建多轮消息 → **流式**调用 AI → 逐句落库。
     *
     * v2.0 语义变化：
     * - 不再使用本地兜底回复；无网络 / 接口失败时把用户消息标记为 failed，界面提示并可一键重发
     * - 回复通过 [onDelta] 增量回调（IO 线程），界面一边收一边显示
     * - 人格锁定（personaLocked）开启时：不学习、不写记忆库、不更新画像
     */
    suspend fun sendUserMessage(
        userInput: String,
        imagePath: String = "",
        onDelta: (String) -> Unit = {},
        onThinkingDelta: ((String) -> Unit)? = null,
        onSearchEvent: ((String) -> Unit)? = null
    ): ChatSendResult = withContext(Dispatchers.IO) {
        val profile0 = getProfile()
        val online = NetworkMonitor.isOnline(appContext)

        // 1. 用户消息先落库（乐观上屏；失败时标红供重发）
        val userMsg = saveMessage("user", userInput, imagePath = imagePath)
        if (!online) {
            db.chatMessageDao.markStatus(userMsg.id, ChatMessageEntity.STATUS_FAILED)
            return@withContext ChatSendResult(false, "另一个我当前不在线哦~", needRetry = true)
        }

        // 2. 学习画像 / 提取记忆（人格锁定时全部跳过）
        if (!profile0.personaLocked) {
            try {
                if (profile0.askEnabled) processFollowUpAnswer(userInput, profile0)
                val learnProfile = getProfile()
                ProfileAnalyzer.learnFromMessage(learnProfile, userInput)
                db.userProfileDao.upsert(learnProfile)
                extractFactsFromUserMessage(userInput, userMsg.id)
            } catch (e: Exception) {
                // 学习失败不阻断聊天主流程
            }
        }

        // 3. 分层上下文组装（v2.1）
        val profile = getProfile()
        val now = LocalDate.now()
        val events = runCatching { ensureScheduleForDate(now) }.getOrDefault(emptyList())
        val config = getApiConfig()
        val budget = config.contextBudget.takeIf { it > 0 } ?: 32000
        val nowMs = System.currentTimeMillis()

        // 3.1 记忆检索：评分排序 + token 预算（替代硬编码关键词 + 固定 4 条）
        val relevantFacts = relevantFactsFor(userInput, profile, budget, nowMs)

        // 3.2 滚动摘要块（最近 3 块，按摘要预算截断）
        val summaryEntities = runCatching { db.chatSummaryDao.getRecent(3) }.getOrDefault(emptyList())
        val summaryBlocks = ContextAssembler.pickSummaries(
            summaryEntities.map { it.content },
            ContextAssembler.summaryBudget(budget)
        )

        // 3.3 时间上下文：当前时间 + 距上一条对话多久
        val nowText = TimeLabels.nowText(nowMs)
        val allHistory = getRecentMessages(HISTORY_CANDIDATE_LIMIT).map { m ->
            m.copy(content = SensitiveDataMasker.mask(m.content))
        }
        // 上一条「对话」消息（排除刚落的这条用户消息），用于"距上次对话多久"
        val prevMsgTs = allHistory.lastOrNull { it.id != userMsg.id && it.timestamp < userMsg.timestamp }?.timestamp ?: 0L
        val timeGap = TimeLabels.gapText(prevMsgTs, nowMs)

        // 3.4 图片 → base64；梗/新词 → 旧降级链（DuckDuckGo，非 DeepSeek 或搜索关闭时可用）
        val imageBase64 = if (imagePath.isNotBlank()) {
            com.mgxd.mirror.util.ImageUtil.toBase64(imagePath)
        } else null
        val webContext = if (!profile.personaLocked) {
            runCatching { searchUnknownTerm(userInput) }.getOrDefault("")
        } else ""

        val replyLength = pickReplyLength()
        val maskedInput = SensitiveDataMasker.mask(userInput)

        // 3.5 先估算"不装历史"时的 system 占用，剩下的 token 才是历史可用预算
        val baseMessages = PromptBuilder.buildMessages(
            profile = profile,
            todayEvents = events,
            history = emptyList(),
            currentInput = maskedInput,
            currentDate = now.format(dateFmt),
            currentWeekday = weekdayNames[now.dayOfWeek.value],
            replyLength = replyLength,
            relevantFacts = relevantFacts,
            chatSummary = profile.chatSummary,
            imageBase64 = null,
            extraContext = webContext,
            summaryBlocks = summaryBlocks,
            nowText = nowText,
            timeGap = timeGap,
            nowMillis = nowMs
        )
        val baseTokens = TokenEstimator.estimateMessages(baseMessages.map { it.text() })
        val availableForHistory = budget - baseTokens
            - ContextAssembler.REPLY_RESERVE_TOKENS - ContextAssembler.SAFETY_TOKENS
        val (history, droppedCount) = ContextAssembler.pickHistory(allHistory, availableForHistory)

        val messages = PromptBuilder.buildMessages(
            profile = profile,
            todayEvents = events,
            history = history,
            currentInput = maskedInput,
            currentDate = now.format(dateFmt),
            currentWeekday = weekdayNames[now.dayOfWeek.value],
            replyLength = replyLength,
            relevantFacts = relevantFacts,
            chatSummary = profile.chatSummary,
            imageBase64 = imageBase64,
            extraContext = webContext,
            summaryBlocks = summaryBlocks,
            nowText = nowText,
            timeGap = timeGap,
            nowMillis = nowMs
        )

        // 4. 流式调用（用过滤器挡住 [[PSYCH:...]] 标记，界面看不到）
        val markerFilter = com.mgxd.mirror.util.StreamMarkerFilter()
        val streamResult = try {
            aiRepository.chatStream(
                config = config,
                messages = messages,
                useVision = imagePath.isNotBlank(),
                usageTag = com.mgxd.mirror.data.db.entity.UsageLogEntity.SOURCE_CHAT,
                enableThinking = config.thinkingEnabled,
                enableWebSearch = config.webSearchEnabled,
                onDelta = { delta ->
                    val safe = markerFilter.feed(delta)
                    if (safe.isNotEmpty()) onDelta(safe)
                },
                onThinkingDelta = onThinkingDelta,
                onSearchEvent = onSearchEvent
            )
        } catch (e: Exception) {
            db.chatMessageDao.markStatus(userMsg.id, ChatMessageEntity.STATUS_FAILED)
            val msg = when (e) {
                is ApiKeyMissingException -> "还没配置 API Key，去设置页填一下吧～"
                is ApiHttpException -> when (e.code) {
                    401, 403 -> "API Key 好像不太对，检查一下？"
                    402, 429 -> "额度或频率到上限了，等会儿再试～"
                    else -> "接口出了点问题（HTTP ${e.code}），重发试试？"
                }
                else -> "另一个我当前不在线哦~"
            }
            return@withContext ChatSendResult(false, msg, needRetry = true)
        }
        val reply = streamResult.text

        // 5. 解析心理学回写标记 → 写库；然后清洗正文再逐句落库
        val psychMarkers = com.mgxd.mirror.util.PsychMarkerParser.parse(reply)
        if (psychMarkers.isNotEmpty() && !profile.personaLocked) {
            try {
                applyPsychMarkers(psychMarkers)
            } catch (e: Exception) {
                // 画像更新失败不影响聊天
            }
        }
        val cleanReply = com.mgxd.mirror.util.PsychMarkerParser.strip(reply)
        if (cleanReply.isBlank()) {
            db.chatMessageDao.markStatus(userMsg.id, ChatMessageEntity.STATUS_FAILED)
            return@withContext ChatSendResult(false, "另一个我没说话，重发试试？", needRetry = true)
        }
        // v2.1：联网搜索的引用来源，挂在本次回复的第一条消息上
        val sourcesJson = if (streamResult.sources.isEmpty()) "" else {
            val arr = org.json.JSONArray()
            streamResult.sources.take(6).forEach { s ->
                arr.put(org.json.JSONObject().apply {
                    put("title", s.title.take(120))
                    put("url", s.url)
                })
            }
            arr.toString()
        }
        val sentences = splitSentences(cleanReply)
        var ts = System.currentTimeMillis()
        sentences.forEachIndexed { index, sentence ->
            val saved = saveMessage("mirror", sentence, ts)
            if (index == 0 && sourcesJson.isNotEmpty()) {
                runCatching { db.chatMessageDao.updateSources(saved.id, sourcesJson) }
            }
            ts += 1
        }

        // 5.5 历史被挤出预算时，后台把更早的对话滚成摘要（不阻塞当前回复）
        if (droppedCount > 0) {
            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                runCatching { maybeRollingSummarize(budget) }
            }
        }

        // 6. 由 AI 自行判断是否需要追问（条目 19）：人格锁定 / 追问关闭时跳过
        if (profile.askEnabled && !profile.personaLocked) {
            try {
                val question = maybeFollowUpQuestion(userInput, reply)
                if (question != null) {
                    saveMessage("mirror", question, ts + 1)
                }
            } catch (e: Exception) {
                // 追问失败静默忽略
            }
        }

        ChatSendResult(true)
    }

    /**
     * 把 AI 回写的 `[[PSYCH:key=值]]` 落到画像里。
     * 已有值的维度**不覆盖**（尊重更早的采集/用户手改），只在空槽里填。
     * 每补一个维度额外 +2% 学习进度（上限 100）。
     */
    private suspend fun applyPsychMarkers(markers: List<Pair<String, String>>) {
        val p = getProfile()
        val psych = com.mgxd.mirror.domain.PsychologyProfile.fromJson(p.psychologyProfile)
        var added = 0
        for ((key, value) in markers) {
            val current = when (key) {
                "bigFive" -> psych.bigFive
                "decisionStyle" -> psych.decisionStyle
                "emotionRegulation" -> psych.emotionRegulation
                "socialPreference" -> psych.socialPreference
                "values" -> psych.values
                "stressCoping" -> psych.stressCoping
                "attachmentStyle" -> psych.attachmentStyle
                "humorStyle" -> psych.humorStyle
                "perfectionism" -> psych.perfectionism
                else -> ""
            }
            if (current.isNotBlank()) continue
            when (key) {
                "bigFive" -> psych.bigFive = value
                "decisionStyle" -> psych.decisionStyle = value
                "emotionRegulation" -> psych.emotionRegulation = value
                "socialPreference" -> psych.socialPreference = value
                "values" -> psych.values = value
                "stressCoping" -> psych.stressCoping = value
                "attachmentStyle" -> psych.attachmentStyle = value
                "humorStyle" -> psych.humorStyle = value
                "perfectionism" -> psych.perfectionism = value
            }
            added++
        }
        if (added == 0) return
        p.psychologyProfile = psych.toJson()
        p.learningProgress = (p.learningProgress + added * 2).coerceAtMost(100)
        p.updatedAt = System.currentTimeMillis()
        db.userProfileDao.upsert(p)
    }

    /**
     * 让 AI 自己判断这一轮要不要追问（而不是本地定时/规则触发）。
     * 返回 null 表示"不需要追问"。失败一律返回 null，绝不打断聊天。
     */
    private suspend fun maybeFollowUpQuestion(userInput: String, reply: String): String? {
        val config = getApiConfig()
        if (config.apiKeyEncrypted.isEmpty()) return null
        // 概率限流：避免每轮都追问，显得聒噪
        if (kotlin.random.Random.nextInt(100) >= 55) return null

        val known = db.factMemoryDao.getActive(20)
            .joinToString("；") { "${it.type}:${it.content}" }
            .take(600)
        // 心理学空槽优先：日常聊天很难自然触发，交给追问主动补
        val psychMissing = com.mgxd.mirror.domain.PsychologyProfile
            .fromJson(getProfile().psychologyProfile).missingLabels()
        val askPrompt = """
            你在扮演用户的数字镜像，刚和本人聊完一轮。
            任务：判断这一轮是否有必要追问一个能补充"用户画像"的具体细节。

            已有记忆：${if (known.isBlank()) "暂无" else known}
            心理特征空槽（优先补）：${if (psychMissing.isEmpty()) "已补齐" else psychMissing.joinToString("、")}
            用户刚说：$userInput
            你的回复：$reply

            规则：
            1. 只有当对方提到你还不了解的具体细节（人物、地点、习惯、喜好、身体状况、重要日子）时才追问
            2. 若"心理特征空槽"不为空，且当前话题能自然带出其中一项，优先追问那一项（例如缺「幽默风格」就问 ta 平时爱开什么玩笑）
            3. 一次最多一个问句，口语化、像朋友随口问的，40 字以内，不要引号
            4. 不需要追问就只输出 NONE
            5. 需要追问就只输出问句本身，不要解释
        """.trimIndent()
        val out = try {
            aiRepository.chat(config, askPrompt, "给结论")
        } catch (e: Exception) {
            return null
        }.trim()
        if (out.isBlank() || out.contains("NONE", ignoreCase = true)) return null
        val q = out.removeSurrounding("\"").removeSurrounding("“", "”").trim().take(60)
        return q.ifBlank { null }
    }

    // ---------- 未知信息追问 ----------

    /**
     * 处理上一轮追问的答案：提取实体信息 → 存记忆库 → 更新画像。
     * 用户拒绝回答则标记"不愿透露"，之后不再追问。
     */
    private suspend fun processFollowUpAnswer(answer: String, profile: UserProfileEntity) {
        if (!db.entityAskDao.hasPendingAsk()) return
        val asked = db.entityAskDao.lastAskedEntity() ?: return
        val (entityKey, entityType) = asked

        // 拒绝回答
        if (EntityCuriosity.isDecline(answer)) {
            db.entityAskDao.markDeclined(entityKey, entityType)
            return
        }

        val content = EntityCuriosity.extractAnswer(answer, entityKey, entityType) ?: run {
            db.entityAskDao.markDeclined(entityKey, entityType) // 答非所问/敷衍 → 不再追问
            return
        }

        // 存入记忆库（去重）
        db.factMemoryDao.upsertDedupe(
            FactMemoryEntity(
                type = entityType,
                content = content,
                importance = 3,
                eventDate = ""
            )
        )
        // 画像联动（身份/兴趣 + 学习进度 +2）
        val p = getProfile()
        EntityCuriosity.applyToProfile(p, entityKey, content)
        db.userProfileDao.upsert(p)

        // 标记已回答，不再追问该实体
        db.entityAskDao.markAnswered(entityKey)
    }

    /** 检测消息中的未知实体，生成拟人化追问（AI 优先，失败走本地模板） */
    private suspend fun generateFollowUpQuestions(userInput: String): List<String> {
        val facts = db.factMemoryDao.getActive(30)
        val unknowns = EntityCuriosity.detectUnknownEntities(userInput, facts)
        if (unknowns.isEmpty()) return emptyList()

        val questions = mutableListOf<String>()
        for (entity in unknowns) {
            // 24h 内追问过 / 用户拒绝过 → 跳过
            if (db.entityAskDao.wasAskedRecently(entity.key)) continue
            if (db.entityAskDao.wasDeclined(entity.key)) continue

            val question = try {
                val config = getApiConfig()
                if (config.enableFallback && config.apiKeyEncrypted.isEmpty()) {
                    throw IllegalStateException("API Key 未配置")
                }
                val prompt = "你是用户的数字镜像，用 ta 平时语气（口语化、像真人）自然追问一个细节。实体：${entity.key}（${entity.type}）。要求：第一人称、短句、像朋友随口问的、可用'我忘了''想确认''想记住'等理由，40字以内，不要像问卷，不要用引号。"
                val raw = aiRepository.chat(config, prompt, "（追问${entity.key}）")
                raw.trim().removePrefix("\"").removeSuffix("\"").trim().take(60)
            } catch (e: Exception) {
                EntityCuriosity.localQuestion(entity)
            }
            questions += question
            db.entityAskDao.markAsked(entity.key, entity.type)
        }
        return questions
    }

    /**
     * 主动社交消息：基于主动消息引擎评估当前是否适合主动开启话题。
     * 触发类型：记忆事件 > 日程关联 > 兴趣话题 > 回访 > 时段闲聊 > 随机分享。
     * 带频率控制（每天上限按 activeLevel、间隔≥1h、深夜限制、用户未回复暂停）。
     * 消息以普通聊天消息形式入库（非系统通知）。未触发返回 null。
     */
    suspend fun proactiveMessage(): String? = withContext(Dispatchers.IO) {
        val profile = getProfile()
        if (!profile.onboardingDone) return@withContext null

        val now = System.currentTimeMillis()
        val recent = getRecentMessages(50)
        val lastMirror = recent.filter { it.sender == "mirror" }.maxByOrNull { it.timestamp }
        val lastUser = recent.filter { it.sender == "user" }.maxByOrNull { it.timestamp }
        val lastMirrorAt = lastMirror?.timestamp ?: 0L
        val lastUserAt = lastUser?.timestamp ?: 0L

        // 当天主动消息计数（防超量）
        val todayStart = LocalDate.now().atStartOfDay().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val todayCount = recent.count { it.sender == "mirror" && it.timestamp >= todayStart }
        val dailyCap = when (profile.activeLevel) {
            1 -> 1
            3 -> 3
            else -> 2
        }
        if (todayCount >= dailyCap) return@withContext null

        // 随机分享每日最多 1 条
        val randomCount = recent.count {
            it.sender == "mirror" && it.timestamp >= todayStart &&
                (it.content.contains("刚看到一只猫") || it.content.contains("好适合睡觉") ||
                    it.content.contains("突然想喝奶茶") || it.content.contains("好好听") || it.content.contains("好蓝"))
        }

        val activeFacts = db.factMemoryDao.getActive(20)
        val upcomingFacts = db.factMemoryDao.getUpcomingEvents(10)
        val todayEvents = ensureScheduleForDate(LocalDate.now())

        val decision = ActiveMessenger.decide(
            profile = profile,
            facts = activeFacts,
            upcomingFacts = upcomingFacts,
            todayEvents = todayEvents,
            lastMirrorAt = lastMirrorAt,
            lastUserAt = lastUserAt,
            now = now
        ) ?: return@withContext null

        // 随机分享限流
        if (decision.type == ActiveMessenger.TriggerType.RANDOM && randomCount >= 1) return@withContext null

        // 生成消息（AI 优先，失败用本地模板）
        val hour = LocalTime.now().hour
        val message = try {
            val config = getApiConfig()
            if (config.enableFallback && config.apiKeyEncrypted.isEmpty()) {
                throw IllegalStateException("API Key 未配置")
            }
            val factDesc = decision.fact?.let { "ta之前说过：${it.content}" } ?: ""
            val eventDesc = decision.event?.let { "当前日程：${it.title} ${it.actualTime}" } ?: ""
            val prompt = "你是用户的数字镜像，用 ta 平时的语气（参考画像）主动开启话题。触发类型：${decision.type.label}。$factDesc $eventDesc 现在时间：${LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))}。要求：第一人称、口语化、40字以内、像真人随口说的、不要问太多问题、不要用引号、不要像系统通知。"
            val raw = aiRepository.chat(config, prompt, "（主动开启话题）")
            raw.trim().removePrefix("\"").removeSuffix("\"").trim().take(80)
        } catch (e: Exception) {
            ActiveMessenger.templateFor(decision.type, profile, decision.fact, decision.event, hour)
        }

        saveMessage("mirror", message)

        // 引用记忆后更新 lastUsedAt
        decision.fact?.let { db.factMemoryDao.markUsed(it.id) }
        // 事件类记忆当天提醒后标记完成，避免反复提醒
        if (decision.type == ActiveMessenger.TriggerType.MEMORY_EVENT && decision.fact?.eventDate == LocalDate.now().toString()) {
            db.factMemoryDao.markCompleted(decision.fact.id)
        }

        message
    }

    // ---------- 细节记忆 ----------

    /** 从用户消息中提取细节记忆（本地规则），去重入库 */
    suspend fun extractFactsFromUserMessage(userInput: String, sourceMsgId: Long) = withContext(Dispatchers.IO) {
        val facts = FactExtractor.extractLocal(userInput, LocalDate.now())
        for (f in facts) {
            val mapped = mapLegacyFact(f.type, f.content, f.eventDate)
            db.factMemoryDao.upsertDedupe(
                com.mgxd.mirror.data.db.entity.FactMemoryEntity(
                    type = mapped.first,
                    content = f.content,
                    fields = mapped.second,
                    source = com.mgxd.mirror.data.db.entity.FactMemoryEntity.SOURCE_CHAT,
                    sourceMessageId = sourceMsgId,
                    importance = f.importance,
                    eventDate = f.eventDate
                )
            )
        }
    }

    /**
     * 把本地提取器的旧类别名归一到记忆库六类，并顺手填好结构化字段。
     * 旧类别：喜好 / 计划 / 人物 / 事件 / 烦恼 / 纪念日 / 习惯 / 口头禅 / 其他
     */
    private fun mapLegacyFact(
        legacyType: String,
        content: String,
        eventDate: String
    ): Pair<String, String> {
        val t = legacyType.trim()
        return when {
            t.contains("喜好") || t.contains("喜欢") -> {
                val level = if (content.contains("不喜欢") || content.contains("讨厌")) "不喜欢" else "喜欢"
                val target = content
                    .replace("不太喜欢", "").replace("不喜欢", "").replace("喜欢", "")
                    .trim()
                com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_PREFERENCE to
                    org.json.JSONObject().apply {
                        if (target.isNotBlank()) put("target", target)
                        put("level", level)
                    }.toString()
            }
            t.contains("人物") || t.contains("关系") -> {
                val name = content.replace("朋友", "").trim()
                com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_PERSON to
                    org.json.JSONObject().apply {
                        if (name.isNotBlank()) put("name", name)
                        put("relation", "朋友")
                    }.toString()
            }
            t.contains("习惯") -> com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_HABIT to
                org.json.JSONObject().apply {
                    put("habit", content.replace("习惯", "").trim())
                }.toString()
            t.contains("烦恼") || t.contains("心情") || t.contains("情绪") ->
                com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_MOOD to
                    org.json.JSONObject().apply { put("mood", content.take(20)) }.toString()
            t.contains("身体") || t.contains("症状") ->
                com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_HEALTH to
                    org.json.JSONObject().apply { put("symptom", content.take(20)) }.toString()
            // 计划 / 事件 / 纪念日 / 其他 → 都归到"事件"，有日期就带上时间
            else -> com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_EVENT to
                org.json.JSONObject().apply {
                    if (eventDate.isNotBlank()) put("time", eventDate)
                }.toString()
        }
    }

    /** 全部有效记忆（供 UI 展示） */
    suspend fun getFacts(limit: Int = 100): List<com.mgxd.mirror.data.db.entity.FactMemoryEntity> {
        return db.factMemoryDao.getAll(limit)
    }

    /** 按条件筛选记忆（条目 N1：类别 / 关键词 / 来源） */
    suspend fun filterFacts(
        type: String? = null,
        keyword: String = "",
        source: String? = null
    ): List<com.mgxd.mirror.data.db.entity.FactMemoryEntity> {
        return db.factMemoryDao.filter(type = type, keyword = keyword, source = source)
    }

    /** 手动新增一条记忆 */
    suspend fun addFact(fact: com.mgxd.mirror.data.db.entity.FactMemoryEntity) {
        db.factMemoryDao.insert(fact.copy(
            source = fact.source.ifBlank { com.mgxd.mirror.data.db.entity.FactMemoryEntity.SOURCE_MANUAL },
            updatedAt = System.currentTimeMillis()
        ))
    }

    /** 手动编辑一条记忆 */
    suspend fun updateFact(fact: com.mgxd.mirror.data.db.entity.FactMemoryEntity) {
        db.factMemoryDao.update(fact.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun deleteFact(id: Long) {
        db.factMemoryDao.delete(id)
    }

    suspend fun clearFacts() {
        db.factMemoryDao.clearAll()
    }

    // ---------- AI 整理记忆库（条目 2） ----------

    /**
     * 让 AI 把记忆库整体整理一遍：去重合并、补全六类归类与结构化字段、清理无意义条目。
     *
     * 返回的是**预览**（不会直接改库），由界面展示差异、用户确认后再调用 [applyOrganize]。
     * AI 返回的每一条都与原记忆对应（带 id）；新增条目 id=0；原库中有而结果中没有的 = 待删除。
     */
    suspend fun organizeFacts(): OrganizePreview {
        val all = db.factMemoryDao.getAll(300).filter { it.status != "expired" }
        if (all.isEmpty()) return OrganizePreview(emptyList(), emptyList(), "记忆库还是空的，先聊几句吧～")

        val config = getApiConfig()
        if (config.apiKeyEncrypted.isEmpty()) {
            return OrganizePreview(emptyList(), emptyList(), "还没配置 API Key，整理需要联网")
        }
        if (!NetworkMonitor.isOnline(appContext)) {
            return OrganizePreview(emptyList(), emptyList(), "当前无网络，暂时无法整理")
        }

        val input = buildString {
            append("现有记忆（JSON）：\n")
            val arr = org.json.JSONArray()
            all.forEach { f ->
                arr.put(org.json.JSONObject().apply {
                    put("id", f.id)
                    put("type", f.type)
                    put("content", f.content)
                    put("fields", f.fields)
                    put("importance", f.importance)
                    put("eventDate", f.eventDate)
                })
            }
            append(arr.toString())
        }

        val prompt = """
            你是记忆整理助手。把用户提供的记忆列表按下面六类重新归类、去重合并、补全字段。

            六类与字段（字段均可选，没有就不写）：
            1 事件：time 时间、place 地点、people 人物、feeling 感受
            2 人物：name 名字、relation 关系、event 相关事件、time 时间
            3 习惯：habit 习惯内容、frequency 频率、time 时段
            4 喜好：target 对象、level 程度(喜欢/一般/讨厌)、note 备注
            5 心情：mood 情绪、reason 原因、time 时间
            6 身体状况：symptom 症状、duration 持续时长、time 时间

            规则：
            - 语义重复的条目合并成一条，保留信息更全的那条的 id
            - 每条 content 保持一句话，简洁、可读
            - 无信息价值/纯口水话的条目直接丢弃
            - id 必须原样保留，不要新造 id
            - 只输出 JSON 数组，不要任何解释文字、不要 markdown 代码块

            输出格式示例：
            [{"id":3,"type":"事件","content":"10月3日和小林去看了电影，挺开心","fields":{"time":"10月3日","place":"电影院","people":"小林","feeling":"开心"},"importance":3}]
        """.trimIndent()

        val raw = try {
            aiRepository.chat(config, prompt, input)
        } catch (e: Exception) {
            return OrganizePreview(emptyList(), emptyList(), "整理失败：${e.message ?: "网络异常"}")
        }

        val parsed = parseOrganizeResult(raw, all)
        return if (parsed.items.isEmpty()) {
            OrganizePreview(emptyList(), emptyList(), "AI 没有返回可用的整理结果，再试一次？")
        } else {
            parsed
        }
    }

    /**
     * 应用 AI 整理结果：更新 / 新增 / 删除。
     *
     * @return null 表示成功；否则返回可读的错误信息（**不抛异常**，避免上层协程崩溃闪退）
     */
    suspend fun applyOrganize(preview: OrganizePreview): String? = withContext(Dispatchers.IO) {
        try {
            val seen = mutableSetOf<Long>()
            preview.items.forEach { item ->
                val normalized = item.copy(
                    content = item.content.trim(),
                    fields = item.fields.ifBlank { "{}" },
                    updatedAt = System.currentTimeMillis()
                )
                if (item.id > 0L) {
                    // AI 偶尔会返回重复 id：只处理第一次，防止主键冲突
                    if (seen.add(item.id)) {
                        db.factMemoryDao.update(normalized)
                    }
                } else {
                    db.factMemoryDao.insert(
                        normalized.copy(
                            source = com.mgxd.mirror.data.db.entity.FactMemoryEntity.SOURCE_REPAIR
                        )
                    )
                }
            }
            // 待删除列表：去重，且不能把刚刚还在更新的条目误删
            val removeIds = preview.removedIds.distinct().filter { it !in seen }
            if (removeIds.isNotEmpty()) {
                db.factMemoryDao.deleteByIds(removeIds)
            }
            null
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            // 兜底：转成中文提示而不是让调用方崩溃
            when {
                msg.contains("no such column", true) -> "数据库结构不完整（$msg），已尝试自动修复，请重启应用后再试"
                msg.contains("UNIQUE", true) -> "有重复记录，已跳过"
                else -> "写入失败：$msg"
            }
        }
    }

    /** 解析 AI 的整理结果（容错：从回复里截取第一个 [ 到最后一个 ]） */
    private fun parseOrganizeResult(
        raw: String,
        originals: List<com.mgxd.mirror.data.db.entity.FactMemoryEntity>
    ): OrganizePreview {
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return OrganizePreview(emptyList(), emptyList(), "AI 返回格式不对")
        val json = raw.substring(start, end + 1)
        val items = mutableListOf<com.mgxd.mirror.data.db.entity.FactMemoryEntity>()
        try {
            val arr = org.json.JSONArray(json)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optLong("id", 0L)
                val content = obj.optString("content", "").trim()
                if (content.isBlank()) continue
                val type = normalizeType(obj.optString("type", ""))
                val original = originals.firstOrNull { it.id == id }
                items += com.mgxd.mirror.data.db.entity.FactMemoryEntity(
                    id = id,
                    type = type,
                    content = content,
                    fields = obj.optJSONObject("fields")?.toString() ?: (original?.fields ?: "{}"),
                    source = original?.source ?: com.mgxd.mirror.data.db.entity.FactMemoryEntity.SOURCE_REPAIR,
                    sourceMessageId = original?.sourceMessageId ?: 0L,
                    createdAt = original?.createdAt ?: System.currentTimeMillis(),
                    importance = obj.optInt("importance", original?.importance ?: 2).coerceIn(1, 5),
                    status = "active",
                    eventDate = obj.optString("eventDate", original?.eventDate ?: ""),
                    isCompleted = original?.isCompleted ?: false
                )
            }
        } catch (e: Exception) {
            return OrganizePreview(emptyList(), emptyList(), "AI 返回内容解析失败")
        }
        val keptIds = items.map { it.id }.filter { it > 0 }.toSet()
        val removed = originals.map { it.id }.filter { it !in keptIds }
        return OrganizePreview(items, removed, null)
    }

    /** 把模型给的任意类别名归一到六类 */
    private fun normalizeType(raw: String): String {
        val t = raw.trim()
        com.mgxd.mirror.data.db.entity.FactMemoryEntity.ALL_TYPES.firstOrNull { t.contains(it) }?.let { return it }
        return when {
            t.contains("事件") || t.contains("经历") -> com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_EVENT
            t.contains("人物") || t.contains("关系") || t.contains("朋友") -> com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_PERSON
            t.contains("习惯") || t.contains("作息") -> com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_HABIT
            t.contains("喜好") || t.contains("喜欢") || t.contains("讨厌") || t.contains("偏好") ->
                com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_PREFERENCE
            t.contains("心情") || t.contains("情绪") || t.contains("烦恼") -> com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_MOOD
            t.contains("身体") || t.contains("健康") || t.contains("症状") -> com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_HEALTH
            else -> com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_EVENT
        }
    }

    /**
     * v2.1：记忆检索（评分排序 + token 预算），替代旧的 17 个硬编码关键词 + 固定 4 条。
     * score = 重要度×1.0 + 相关度×3.0 + 新鲜度×1.5 + 命中次数加成（见 [MemoryRetriever]）
     * 候选池 100 条 active 记忆，注入预算 600 token。
     */
    private suspend fun relevantFactsFor(
        userInput: String,
        profile: UserProfileEntity,
        totalBudget: Int,
        nowMs: Long
    ): List<com.mgxd.mirror.data.db.entity.FactMemoryEntity> {
        val all = runCatching { db.factMemoryDao.getActive(100) }.getOrDefault(emptyList())
        if (all.isEmpty()) return emptyList()
        val picked = MemoryRetriever.retrieve(
            candidates = all,
            userInput = userInput,
            profile = profile,
            now = nowMs,
            tokenBudget = ContextAssembler.factsBudget(totalBudget)
        )
        picked.forEach { db.factMemoryDao.markUsed(it.id, nowMs) }
        return picked
    }

    /**
     * v2.1：滚动摘要。当近期对话超出预算被挤出时，把最旧的对话压成结构化摘要存进 chat_summary。
     *
     * 规则：
     * - 只摘要「上一次摘要之后」的消息
     * - 至少积攒 40 条才做，保留最新 20 条留作近期上下文
     * - 单次最多摘要 60 条，避免请求过大
     * - 失败静默（不影响聊天）
     */
    suspend fun maybeRollingSummarize(totalBudget: Int) = withContext(Dispatchers.IO) {
        val profile = getProfile()
        if (profile.personaLocked) return@withContext
        val config = getApiConfig()
        if (config.apiKeyEncrypted.isEmpty() || !NetworkMonitor.isOnline(appContext)) return@withContext

        val latest = runCatching { db.chatSummaryDao.getLatest() }.getOrNull()
        val fromTs = latest?.toTs ?: 0L
        val msgs = runCatching { db.chatMessageDao.getRangeAsc(fromTs, Long.MAX_VALUE, 200) }
            .getOrDefault(emptyList())
            .filter { it.timestamp > fromTs }
        if (msgs.size < 40) return@withContext

        // 保留最新 20 条作为近期对话，其余参与摘要（最多 60 条）
        val candidates = msgs.dropLast(20)
        val target = if (candidates.size > 60) candidates.take(60) else candidates
        if (target.isEmpty()) return@withContext

        val convo = target.joinToString("\n") { m ->
            val who = if (m.sender == "user") "我" else "镜像"
            val stamp = TimeLabels.messageStamp(m.timestamp)
            "[$stamp] $who：${SensitiveDataMasker.mask(m.content).take(100)}"
        }.take(6000)

        val prompt = """
            你是一段对话的摘要助手。请把下面这段「用户与他的数字镜像」的旧聊天压缩成结构化摘要。

            要求（120~260 字，用换行分 4 行，每行以 · 开头）：
            · 话题：聊了哪些事
            · 事实：对话里出现过的、值得长期记住的信息（人名、地点、计划、喜好、身体状况等）
            · 情绪：用户这几轮的情绪状态
            · 未完结：提到但还没聊完/需要以后跟进的事
            只输出这 4 行，不要解释，不要加标题。
        """.trimIndent()

        val summary = try {
            aiRepository.chat(
                config = config,
                systemPrompt = prompt,
                userInput = convo,
                usageTag = com.mgxd.mirror.data.db.entity.UsageLogEntity.SOURCE_SUMMARY
            )
        } catch (e: Exception) {
            return@withContext
        }.trim()
        if (summary.isBlank()) return@withContext

        val first = target.first()
        val last = target.last()
        runCatching {
            db.chatSummaryDao.insert(
                com.mgxd.mirror.data.db.entity.ChatSummaryEntity(
                    fromMsgId = first.id,
                    toMsgId = last.id,
                    fromTs = first.timestamp,
                    toTs = last.timestamp,
                    content = summary.take(800),
                    msgCount = target.size,
                    createdAt = System.currentTimeMillis()
                )
            )
        }
    }

    // ---------- 口吻纠正记录 & 规律总结（v2.1，用户追加需求） ----------

    /**
     * 记录一条「改为我的口吻」纠正：{"o":原句,"c":改写,"t":时间戳}。
     * 兼容旧格式（纯字符串数组），最多保留最近 60 条。
     * @return 规范化后的 JSON 数组字符串
     */
    fun appendSpeechCorrection(profile: UserProfileEntity, original: String, corrected: String): String {
        val list = mutableListOf<org.json.JSONObject>()
        try {
            val arr = org.json.JSONArray(profile.speechCorrections)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i)
                if (obj != null) {
                    list += obj
                } else {
                    val s = arr.optString(i, "")
                    if (s.isNotBlank()) {
                        list += org.json.JSONObject().apply {
                            put("o", "")
                            put("c", s)
                            put("t", 0L)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            // 旧格式：换行/分号分隔
            profile.speechCorrections.split('\n', ';').map { it.trim() }.filter { it.isNotBlank() }.forEach {
                list += org.json.JSONObject().apply {
                    put("o", "")
                    put("c", it)
                    put("t", 0L)
                }
            }
        }
        val dup = list.any { it.optString("o") == original.trim() && it.optString("c") == corrected.trim() }
        if (!dup) {
            list += org.json.JSONObject().apply {
                put("o", original.trim().take(200))
                put("c", corrected.trim().take(200))
                put("t", System.currentTimeMillis())
            }
        }
        return org.json.JSONArray(list.takeLast(60)).toString()
    }

    /**
     * 保存口吻纠正（记录 + 触发规律总结）。
     */
    suspend fun recordSpeechCorrection(original: String, corrected: String) {
        val p = getProfile()
        p.speechCorrections = appendSpeechCorrection(p, original, corrected)
        p.updatedAt = System.currentTimeMillis()
        db.userProfileDao.upsert(p)
        // 只要有 ≥3 条纠正记录，就让 AI 归纳一次说话规律（失败不影响保存）
        runCatching {
            val n = org.json.JSONArray(p.speechCorrections).length()
            if (n >= 3) summarizeSpeechPatterns()
        }
    }

    /**
     * 让 AI 从全部口吻纠正里归纳「用户说话方式的规律」，写入 profile.speechPatterns。
     *
     * 输出 4~6 条短句规律（如「不用句号，用空格断句」「少用书面词」「喜欢用 ho」），
     * 之后每次请求都会作为 <speech_patterns> 注入提示词。
     */
    suspend fun summarizeSpeechPatterns(): String = withContext(Dispatchers.IO) {
        val p = getProfile()
        val list = mutableListOf<String>()
        try {
            val arr = org.json.JSONArray(p.speechCorrections)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i)
                if (obj != null) {
                    val o = obj.optString("o", "").trim()
                    val c = obj.optString("c", "").trim()
                    if (c.isNotBlank()) list += if (o.isNotBlank()) "原句：$o → 应说：$c" else "应说：$c"
                } else {
                    val s = arr.optString(i, "")
                    if (s.isNotBlank()) list += s
                }
            }
        } catch (e: Exception) {
            // ignore
        }
        if (list.isEmpty()) return@withContext p.speechPatterns

        val config = getApiConfig()
        if (config.apiKeyEncrypted.isEmpty() || !NetworkMonitor.isOnline(appContext)) {
            return@withContext p.speechPatterns
        }

        val prompt = """
            你在帮用户总结「ta 自己的说话方式」。下面是用户对 AI 回复的口吻纠正记录（「原句」是 AI 说的，改成「应说」是用户本人的说法）。
            请归纳出用户说话方式的规律，输出 3~6 条短句，每条以「- 」开头，每条不超过 30 字。
            关注点：语气词、字词偏好、句式长短、标点习惯、口头禅、是否用 emoji、称呼方式等。
            只输出这 3~6 条，不要解释，不要复述具体例子。
        """.trimIndent()
        val input = "画像里的语言风格：${p.languageStyle.ifBlank { "未填" }}\n\n纠正记录：\n" +
            list.takeLast(30).joinToString("\n").take(4000)

        val out = try {
            aiRepository.chat(
                config = config,
                systemPrompt = prompt,
                userInput = input,
                usageTag = com.mgxd.mirror.data.db.entity.UsageLogEntity.SOURCE_PROFILE
            )
        } catch (e: Exception) {
            return@withContext p.speechPatterns
        }.trim()
        if (out.isBlank()) return@withContext p.speechPatterns

        val updated = getProfile().apply {
            speechPatterns = out.take(600)
            updatedAt = System.currentTimeMillis()
        }
        db.userProfileDao.upsert(updated)
        out
    }

    // ---------- 未知名词联网搜索（条目 16） ----------

    private val searchSignals = listOf(
        "什么意思", "什么梗", "是啥梗", "什么鬼", "是谁", "新词", "缩写", "这是啥",
        "谁啊", "什么东西", "看不懂", "没听懂"
    )

    /**
     * 聊天里遇到不认识的梗 / 新词 / 陌生人名时联网查一下：
     * 1. 把搜索结果作为补充上下文随本次请求带给 AI（不改变人格提示词）
     * 2. 顺手把结论记进记忆库，下次直接认得
     *
     * 任何失败（无网 / 搜不到 / 超时）都返回空串，静默降级。
     */
    private suspend fun searchUnknownTerm(userInput: String): String {
        val shouldSearch = searchSignals.any { userInput.contains(it) }
        if (!shouldSearch) return ""
        if (!NetworkMonitor.isOnline(appContext)) return ""

        val query = com.mgxd.mirror.util.WebSearch.extractQuery(userInput)
        if (query.length < 2) return ""

        val result = com.mgxd.mirror.util.WebSearch.search(query)
        if (result.isBlank()) return ""

        // 记进记忆库（事件类：什么时候了解过什么）
        try {
            db.factMemoryDao.upsertDedupe(
                com.mgxd.mirror.data.db.entity.FactMemoryEntity(
                    type = com.mgxd.mirror.data.db.entity.FactMemoryEntity.TYPE_EVENT,
                    content = "查过「${query.take(20)}」：${result.take(120)}",
                    fields = org.json.JSONObject().apply {
                        put("time", LocalDate.now().toString())
                        put("feeling", "好奇")
                    }.toString(),
                    source = com.mgxd.mirror.data.db.entity.FactMemoryEntity.SOURCE_CHAT,
                    importance = 2
                )
            )
        } catch (e: Exception) {
            // 记忆写入失败不影响本次回复
        }

        return "关于「${query.take(20)}」的联网搜索结果：\n" + result.take(600)
    }

    // ---------- 学习进度 AI 动态评估（条目 6） ----------

    /** 画像摘要（给评估器看的文本） */
    private fun profileBrief(p: UserProfileEntity): String = buildString {
        append("称呼：").append(p.nickname.ifBlank { "未填" })
        append("\n身份：").append(p.identity.ifBlank { "未填" })
        if (p.identityDetail.isNotBlank()) append("（").append(p.identityDetail).append("）")
        append("\n作息：").append(p.wakeTime).append(" 起 / ").append(p.sleepTime).append(" 睡")
        append("\n性格：").append(p.personality.ifBlank { "未填" })
        append("\n兴趣：").append(p.interests.ifBlank { "未填" })
        append("\n语言风格：").append(p.languageStyle.ifBlank { "未填" })
        append("\n决策习惯：").append(p.decisionStyle.ifBlank { "未填" })
        append("\n情绪模式：").append(p.emotionPattern.ifBlank { "未填" })
        append("\n口头禅：").append(p.catchphrases.ifBlank { "未填" })
    }

    /**
     * 让 AI 评估「对这个人的了解完整度」，并给出待补信息。
     *
     * 替代原先的本地加分规则：进度由 AI 结合画像 + 记忆库数量动态给出 0~100。
     * 无网络 / 未配置 / 人格锁定时直接返回当前值，不做任何变动。
     */
    suspend fun evaluateLearningProgress(): Int = withContext(Dispatchers.IO) {
        val profile = getProfile()
        if (profile.personaLocked) return@withContext profile.learningProgress
        val config = getApiConfig()
        if (config.apiKeyEncrypted.isEmpty()) return@withContext profile.learningProgress
        if (!NetworkMonitor.isOnline(appContext)) return@withContext profile.learningProgress

        val factCount = db.factMemoryDao.count()
        val typeCount = com.mgxd.mirror.data.db.entity.FactMemoryEntity.ALL_TYPES.count { t ->
            db.factMemoryDao.filter(type = t, limit = 1).isNotEmpty()
        }

        val prompt = """
            你是「数字镜像」的学习评估器。根据用户画像和记忆库情况，评估你目前对这个人的了解完整度。

            评分维度（综合给一个 0-100 的整数）：
            - 基础身份与作息（是否清楚 ta 是谁、每天怎么过）
            - 人际关系（是否认识 ta 身边的人）
            - 喜好与习惯（是否知道 ta 喜欢什么、日常习惯）
            - 情绪与性格（是否理解 ta 的说话方式和情绪模式）
            - 记忆丰富度（记忆库里有多少条、覆盖几类）

            严格只输出 JSON，不要解释：
            {"progress": 42, "missing": ["还没了解家庭情况", "不知道平时的朋友有哪些"]}

            missing 里写 2-5 条**具体、可聊出来**的待补信息，不要写"多聊天"这种空话。
        """.trimIndent()

        val input = "画像：\n${profileBrief(profile)}\n\n记忆条数：$factCount，已覆盖类别数：$typeCount/6"

        val raw = try {
            aiRepository.chat(config, prompt, input)
        } catch (e: Exception) {
            return@withContext profile.learningProgress
        }

        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return@withContext profile.learningProgress

        try {
            val obj = org.json.JSONObject(raw.substring(start, end + 1))
            val progress = obj.optInt("progress", profile.learningProgress).coerceIn(0, 100)
            val missingArr = obj.optJSONArray("missing")
            val missing = mutableListOf<String>()
            if (missingArr != null) {
                for (i in 0 until missingArr.length()) {
                    val s = missingArr.optString(i, "").trim()
                    if (s.isNotBlank()) missing += s
                }
            }
            val updated = getProfile().apply {
                learningProgress = progress
                learningEvidence = missing.joinToString("\n").take(600)
                updatedAt = System.currentTimeMillis()
            }
            db.userProfileDao.upsert(updated)
            progress
        } catch (e: Exception) {
            profile.learningProgress
        }
    }

    /** 按当前画像推断默认作息（条目 11：作息与身份绑定） */
    fun defaultScheduleFor(identity: String): Map<String, String> {
        return when {
            identity.contains("学生") -> mapOf(
                "wake" to "06:50", "sleep" to "23:30",
                "commute" to "07:30", "workStart" to "08:00", "workEnd" to "17:30"
            )
            identity.contains("上班") -> mapOf(
                "wake" to "07:20", "sleep" to "23:00",
                "commute" to "08:20", "workStart" to "09:00", "workEnd" to "18:00"
            )
            identity.contains("自由") -> mapOf(
                "wake" to "08:30", "sleep" to "00:30",
                "commute" to "", "workStart" to "10:00", "workEnd" to "19:00"
            )
            else -> mapOf(
                "wake" to "07:00", "sleep" to "23:00",
                "commute" to "08:30", "workStart" to "09:00", "workEnd" to "18:00"
            )
        }
    }

    // ---------- AI 日记（条目 13） ----------

    /**
     * 生成某天的 AI 日记。**当天没有聊天就不生成**（返回 null）。
     * 当天已存在日记时覆盖更新。
     */
    suspend fun generateDiaryForDate(date: LocalDate): com.mgxd.mirror.data.db.entity.DiaryEntity? =
        withContext(Dispatchers.IO) {
            val zone = java.time.ZoneId.systemDefault()
            val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

            val msgs = db.chatMessageDao.getSince(start).filter { it.timestamp < end }
            if (msgs.isEmpty()) return@withContext null // 当天没聊天 → 不写日记

            val config = getApiConfig()
            if (config.apiKeyEncrypted.isEmpty() || !NetworkMonitor.isOnline(appContext)) {
                return@withContext null
            }

            val profile = getProfile()
            val mirrorName = profile.mirrorName.ifBlank { "数字镜像" }
            val convo = msgs.joinToString("\n") { m ->
                // v2.1：日记是"镜像"写的，所以本人发言记作"ta"，镜像发言记作"我"
                val who = if (m.sender == "user") "ta" else "我（镜像）"
                "$who：${SensitiveDataMasker.mask(m.content).take(120)}"
            }.take(4000)

            val prompt = """
                你是「$mirrorName」，用户的数字镜像——就是手机里的那个"另一个 ta"。
                请以**你自己（镜像）的第一人称「我」**来写这一天的日记：对话里的用户是「ta」，不是「我」。

                要求：
                - 120~200 字，3~5 句话，像真的日记，不要分点罗列
                - 用你的视角写：今天 ta 跟我聊了什么、我观察到 ta 的情绪怎么变化、我记住了哪句话
                - 语气要用 ta 平时说话的风格（见画像里的语言风格、口头禅、语气词），自然、口语化，不要书面汇报腔
                - 不要写"今天"开头重复太多次，不要写日期标题，不要编造对话里没有的事
                - 可以用「我」指自己、用「ta」或画像里的称呼指 ta，不要把人称搞混
            """.trimIndent()

            val content = try {
                aiRepository.chat(
                    config = config,
                    systemPrompt = prompt,
                    userInput = "画像：\n${profileBrief(profile)}\n\n当天聊天：\n$convo",
                    usageTag = com.mgxd.mirror.data.db.entity.UsageLogEntity.SOURCE_DIARY
                )
            } catch (e: Exception) {
                return@withContext null
            }.trim()
            if (content.isBlank()) return@withContext null

            val diary = com.mgxd.mirror.data.db.entity.DiaryEntity(
                date = date.toString(),
                content = content
            )
            db.diaryDao.upsert(diary)
            db.diaryDao.getByDate(date.toString())
        }

    suspend fun getDiaries(limit: Int = 200): List<com.mgxd.mirror.data.db.entity.DiaryEntity> {
        return db.diaryDao.getAll(limit)
    }

    suspend fun deleteDiary(id: Long) {
        db.diaryDao.delete(id)
    }

    suspend fun deleteAllDiaries() {
        db.diaryDao.deleteAll()
    }
    // ---------- 全量备份 / 恢复 ----------

    /** 恢复结果 */
    data class RestoreResult(val ok: Boolean, val message: String)

    /**
     * 备份**全部数据**（画像、聊天记录、记忆库、日程、日记、API 配置）为一个 .db 文件。
     *
     * 做法：
     * 1. 先 `wal_checkpoint(FULL)` 把 WAL 内容合并回主库，避免快照缺最新数据
     * 2. 优先用 `VACUUM INTO` 生成一致性快照（SQLite 3.27+ / API 29+）
     * 3. 老系统不支持就直接复制主库文件
     *
     * @return 实际保存位置，例如 `Download/自己-备份-20261214-1640.db`
     */
    suspend fun backupAllData(): String = withContext(Dispatchers.IO) {
        val dbFile = appContext.getDatabasePath(com.mgxd.mirror.data.db.MirrorDbHelper.DB_NAME)
        if (!dbFile.exists()) return@withContext "数据库还没建好，先聊两句再备份吧"

        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.CHINA).format(Date())
        val tmp = File(appContext.cacheDir, "backup-$stamp.db")

        // 1) 合并 WAL，保证主库内容完整
        runCatching {
            android.database.sqlite.SQLiteDatabase
                .openDatabase(dbFile.absolutePath, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE)
                .use { d -> d.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() } }
        }

        // 2) 生成快照
        val vacuumOk = runCatching {
            android.database.sqlite.SQLiteDatabase
                .openDatabase(dbFile.absolutePath, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE)
                .use { d -> d.execSQL("VACUUM INTO '${tmp.absolutePath.replace("'", "''")}'") }
        }.isSuccess

        val bytes = if (vacuumOk && tmp.exists() && tmp.length() > 0) {
            tmp.readBytes()
        } else {
            dbFile.readBytes()
        }
        tmp.delete()

        com.mgxd.mirror.util.FileExporter.saveBytesToDownloads(
            appContext, "自己-备份-$stamp.db", bytes
        )
    }

    /**
     * 从备份文件恢复整库。
     * 恢复前会把当前库另存为 `mirror.db.before-restore-<时间戳>`，万一选错文件还能救回来。
     * 恢复完成后需**重启应用**才会全部生效。
     */
    suspend fun restoreFromBackup(bytes: ByteArray): RestoreResult = withContext(Dispatchers.IO) {
        if (bytes.size < 1024) return@withContext RestoreResult(false, "文件太小，不像是备份文件")
        val header = String(bytes, 0, minOf(15, bytes.size), Charsets.ISO_8859_1)
        if (!header.startsWith("SQLite format3")) {
            return@withContext RestoreResult(false, "不是有效的数据库备份（请选 .db 文件）")
        }

        val dbFile = appContext.getDatabasePath(com.mgxd.mirror.data.db.MirrorDbHelper.DB_NAME)
        try {
            // 1) 先关闭连接，避免覆盖时被占用
            db.closeDatabase()

            // 2) 留一份后悔药
            if (dbFile.exists()) {
                val bak = File(dbFile.parentFile, "mirror.db.before-restore-${System.currentTimeMillis()}")
                dbFile.copyTo(bak, overwrite = true)
            }

            // 3) 清掉 WAL/SHM 再覆盖主库
            File(dbFile.absolutePath + "-wal").delete()
            File(dbFile.absolutePath + "-shm").delete()
            dbFile.parentFile?.mkdirs()
            dbFile.writeBytes(bytes)

            RestoreResult(true, "恢复完成，请重启应用生效")
        } catch (e: Exception) {
            RestoreResult(false, "恢复失败：${e.message ?: e.javaClass.simpleName}")
        }
    }


    /** 导出全部聊天记录为 JSON 文本 */
    suspend fun exportChatHistoryJson(): String = withContext(Dispatchers.IO) {
        val msgs = db.chatMessageDao.getAll()
        val arr = org.json.JSONArray()
        msgs.forEach { m ->
            arr.put(org.json.JSONObject().apply {
                put("sender", m.sender)
                put("content", m.content)
                put("timestamp", m.timestamp)
                put("imagePath", m.imagePath)
                put("status", m.status)
            })
        }
        org.json.JSONObject().apply {
            put("app", "mirror-self")
            put("schema", 1)
            put("exportedAt", System.currentTimeMillis())
            put("count", msgs.size)
            put("messages", arr)
        }.toString(2)
    }

    /** 导入结果：新增 / 跳过（重复）条数 */
    data class ImportResult(val added: Int, val skipped: Int, val error: String? = null)

    /**
     * 导入聊天记录（按 timestamp + content 去重合并）。
     * 兼容两种格式：本 App 导出的 `{messages:[...]}`，以及裸数组 `[...]`。
     */
    suspend fun importChatHistoryJson(raw: String): ImportResult = withContext(Dispatchers.IO) {
        val arr = try {
            val trimmed = raw.trim()
            if (trimmed.startsWith("{")) {
                val idx = trimmed.indexOf("\"messages\"")
                if (idx < 0) return@withContext ImportResult(0, 0, "文件格式不对")
                val start = trimmed.indexOf('[', idx)
                val end = trimmed.lastIndexOf(']')
                if (start < 0 || end <= start) return@withContext ImportResult(0, 0, "文件里没有消息")
                org.json.JSONArray(trimmed.substring(start, end + 1))
            } else {
                org.json.JSONArray(trimmed)
            }
        } catch (e: Exception) {
            return@withContext ImportResult(0, 0, "解析失败：${e.message ?: "格式错误"}")
        }

        // 已有消息的 (timestamp + content) 指纹，用于去重
        val existing = db.chatMessageDao.getAll()
            .map { "${it.timestamp}|${it.content}" }
            .toHashSet()

        var added = 0
        var skipped = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val content = o.optString("content", "")
            if (content.isBlank()) continue
            val ts = o.optLong("timestamp", 0L)
            val fingerprint = "$ts|$content"
            if (fingerprint in existing) {
                skipped++
                continue
            }
            db.chatMessageDao.insert(
                ChatMessageEntity(
                    sender = o.optString("sender", "user").ifBlank { "user" },
                    content = content,
                    timestamp = if (ts > 0) ts else System.currentTimeMillis(),
                    imagePath = o.optString("imagePath", ""),
                    status = ChatMessageEntity.STATUS_SENT
                )
            )
            existing += fingerprint
            added++
        }
        ImportResult(added, skipped)
    }

    // ---------- 人格锁定（条目 17） ----------

    suspend fun setPersonaLocked(locked: Boolean) {
        val p = getProfile()
        p.personaLocked = locked
        p.updatedAt = System.currentTimeMillis()
        db.userProfileDao.upsert(p)
    }

    // ---------- 首次引导对话（条目 8） ----------

    /**
     * 填完 API Key 后，由 AI 主动发起对话式引导（人物关系 / 生活环境 / 日常作息等）。
     * 只在"还没有任何聊天记录"时插入一次，避免重复骚扰。
     */
    suspend fun startOnboardingGuide(): Boolean = withContext(Dispatchers.IO) {
        if (db.chatMessageDao.count() > 0) return@withContext false
        val config = getApiConfig()
        val profile = getProfile()
        val gaps = onboardingGaps(profile)

        // 兜底话术：跟着已知信息走，绝不把已经知道的事再问一遍
        val fallback = when {
            gaps.isEmpty() -> "嘿，我是手机里的另一个你～这会儿在忙啥呢？"
            profile.nickname.isBlank() -> "嘿，我是手机里的另一个你～我该怎么称呼你？"
            else -> "嘿，我是手机里的另一个你～今天过得怎么样？"
        }

        val first = if (config.apiKeyEncrypted.isEmpty() || !NetworkMonitor.isOnline(appContext)) {
            fallback
        } else {
            val prompt = """
                你是用户的「数字镜像」，刚被创建。现在你要主动开口，通过聊天慢慢了解 ta。

                已经知道的信息（**这些绝对不要再问一遍**）：
                ${profileBrief(profile)}

                还没了解的信息（按优先级排序，越靠前越优先）：
                ${if (gaps.isEmpty()) "基本都了解了，随便聊聊日常就好" else gaps.mapIndexed { i, g -> "${i + 1}. $g" }.joinToString("\n")}

                任务：
                - 只针对上面「还没了解的信息」里**最靠前的 1 项**问一句话
                - 如果那一项其实已经在「已经知道的信息」里了，就换成下一项
                - 如果基本都了解了，就不要提问，改成随口聊聊 ta 的日常

                要求：
                - 一句话，口语化，像朋友微信第一句，不要客套开场白
                - 不超过 40 字，可以带一点 ta 画像里的语气
                - 不要用"您好""请问"这种客服腔
                - 一轮只问一个问题，不要连问
            """.trimIndent()
            try {
                aiRepository.chat(config, prompt, "画像：\n${profileBrief(profile)}\n现在开始。")
                    .trim().removeSurrounding("\"").take(80)
                    .ifBlank { fallback }
            } catch (e: Exception) {
                fallback
            }
        }
        saveMessage("mirror", first)
        true
    }

    /**
     * 开场白该问什么：只列**画像里还没有**的信息，按重要性排序。
     * 心理学 9 维度优先补第一个空槽（日常聊天几乎触发不到，得主动问）。
     */
    private fun onboardingGaps(profile: UserProfileEntity): List<String> {
        val gaps = mutableListOf<String>()
        if (profile.nickname.isBlank()) gaps += "怎么称呼 ta"
        if (profile.identity.isBlank()) gaps += "身份（学生还是上班族、具体做什么）"
        if (profile.interests.isBlank()) gaps += "兴趣爱好"
        if (profile.wakeTime.isBlank() || profile.sleepTime.isBlank()) gaps += "作息（大概几点睡、几点起）"
        if (profile.catchphrases.isBlank() && profile.toneWords.isBlank()) gaps += "说话习惯（口头禅、常用语气词）"
        val psychMissing = com.mgxd.mirror.domain.PsychologyProfile
            .fromJson(profile.psychologyProfile).missingLabels()
        if (psychMissing.isNotEmpty()) {
            gaps += "性格侧写：${psychMissing.first()}（可以顺口问问相关的小事）"
        }
        return gaps
    }

    // ---------- 局域网共享聊天（N2） ----------

    /**
     * 访客发消息（局域网共享页面）。
     *
     * 与「人格锁定模式」的记录策略一致：
     * - 消息存本地库（sender = guest / guest_mirror），但**不进** App 内的聊天列表
     * - 不学习画像、不写入记忆库、不更新进度
     * - 提示词里**不含**记忆库与日程隐私，只带性格与说话风格
     */
    suspend fun sendGuestMessage(guestName: String, text: String): String? = withContext(Dispatchers.IO) {
        if (text.isBlank()) return@withContext null
        val profile = getProfile()
        val config = getApiConfig()
        if (config.apiKeyEncrypted.isEmpty() || !NetworkMonitor.isOnline(appContext)) return@withContext null

        val name = guestName.trim().ifBlank { "访客" }.take(12)
        val userMsg = ChatMessageEntity(
            sender = "guest",
            content = "[$name] ${text.take(500)}",
            timestamp = System.currentTimeMillis()
        )
        val userId = db.chatMessageDao.insert(userMsg)

        // 访客上下文：只取访客自己的历史，绝不带本人聊天记录
        val history = db.chatMessageDao.getGuestSince(0, 40)
            .filter { it.id < userId }

        val messages = mutableListOf<com.mgxd.mirror.data.network.ChatMessage>()
        messages += com.mgxd.mirror.data.network.ChatMessage(
            "system",
            guestSystemPrompt(profile, name)
        )
        history.forEach { m ->
            val role = if (m.sender == "guest") "user" else "assistant"
            val content = if (m.sender == "guest") m.content.substringAfter("] ", m.content) else m.content
            if (content.isNotBlank()) {
                messages += com.mgxd.mirror.data.network.ChatMessage(role, content)
            }
        }
        messages += com.mgxd.mirror.data.network.ChatMessage("user", text.take(500))

        // v2.1：访客链路不开启思考/搜索（保持轻量、不浪费额度）
        val reply = try {
            aiRepository.chatStream(
                config = config,
                messages = messages,
                usageTag = com.mgxd.mirror.data.db.entity.UsageLogEntity.SOURCE_OTHER,
                onDelta = {}
            ).text
        } catch (e: Exception) {
            null
        }

        if (!reply.isNullOrBlank()) {
            db.chatMessageDao.insert(
                ChatMessageEntity(
                    sender = "guest_mirror",
                    content = reply.trim(),
                    timestamp = System.currentTimeMillis() + 1
                )
            )
        }
        reply
    }

    /** 访客视角的系统提示词：只有性格与语气，没有任何隐私数据 */
    private fun guestSystemPrompt(profile: UserProfileEntity, guestName: String): String {
        val selfName = profile.mirrorName.ifBlank { profile.nickname.ifBlank { "另一个我" } }
        return """
            <system>
              你是「$selfName」，用户的数字镜像。现在通过局域网和一个客人在聊天，客人自称「$guestName」。
              <rules>
                <rule>以第一人称口语聊天，像真人一样，回复简短（20 字上下）</rule>
                <rule>绝不透露任何隐私：住址、联系方式、单位、家人信息、聊天记录、记忆库内容</rule>
                <rule>被问到隐私就自然岔开话题，不要生硬拒绝</rule>
                <rule>不要承认自己是 AI 或程序</rule>
                <rule>不要主动打听对方隐私</rule>
              </rules>
              <tone>性格：${profile.personality.ifBlank { "随和好聊" }}；说话风格：${profile.languageStyle.ifBlank { "日常口语" }}</tone>
            </system>
        """.trimIndent()
    }

    /** 供局域网页面轮询访客新消息 */
    suspend fun getGuestMessagesSince(afterId: Long): List<ChatMessageEntity> {
        return db.chatMessageDao.getGuestSince(afterId, 30)
    }

    /** 全部访客对话（设置页查看局域网共享记录用） */
    suspend fun getAllGuestMessages(): List<ChatMessageEntity> = db.chatMessageDao.getAllGuest()

    /** 清空访客对话 */
    suspend fun clearGuestMessages(): Int = db.chatMessageDao.deleteAllGuest()

    /** 修改「另一个我」的昵称（局域网共享展示用） */
    suspend fun setMirrorName(name: String) {
        val p = getProfile()
        p.mirrorName = name.trim().take(12).ifBlank { "另一个我" }
        p.updatedAt = System.currentTimeMillis()
        saveProfile(p)
    }

    // ---------- AI 配置 ----------

    suspend fun getApiConfig(): ApiConfigEntity {
        val config = db.apiConfigDao.getConfig() ?: ApiConfigEntity().also {
            db.apiConfigDao.upsert(it)
        }
        // 旧版本默认模型名迁移：deepseek-v4-flash 不是官方模型，会导致 API 400
        if (config.model == "deepseek-v4-flash") {
            config.model = "deepseek-chat"
            db.apiConfigDao.upsert(config)
        }
        // Base URL 归一化：把只填域名的旧配置自动补全接口路径（避免 404）
        val normalizedUrl = AiRepository.normalizeUrl(config.baseUrl)
        if (config.baseUrl != normalizedUrl) {
            config.baseUrl = normalizedUrl
            db.apiConfigDao.upsert(config)
        }
        return config
    }

    /** 测试 AI 连接（委托给网络层） */
    suspend fun testConnection(config: ApiConfigEntity): String {
        return aiRepository.testConnection(config)
    }

    suspend fun saveApiConfig(
        baseUrl: String,
        apiKey: String,
        model: String,
        maxTokens: Int,
        temperature: Float,
        enableFallback: Boolean,
        timeoutSeconds: Int,
        visionModel: String = "",
        thinkingEnabled: Boolean? = null,
        webSearchEnabled: Boolean? = null,
        contextBudget: Int? = null,
        priceHit: Float? = null,
        priceMiss: Float? = null,
        priceOut: Float? = null
    ) {
        val config = getApiConfig()
        // Base URL 智能归一化：填域名也会自动补全 /chat/completions 路径
        config.baseUrl = AiRepository.normalizeUrl(baseUrl)
        // 仅当用户输入了新 Key 才更新；留空表示保持原 Key，避免误覆盖
        if (apiKey.isNotBlank()) {
            config.apiKeyEncrypted = CryptoManager.encrypt(apiKey)
        }
        config.model = model.ifBlank { "deepseek-chat" }
        config.visionModel = visionModel.ifBlank { "deepseek-flash" }
        config.maxTokens = maxTokens
        config.temperature = temperature
        config.enableFallback = enableFallback
        config.timeoutSeconds = timeoutSeconds
        thinkingEnabled?.let { config.thinkingEnabled = it }
        webSearchEnabled?.let { config.webSearchEnabled = it }
        contextBudget?.let { config.contextBudget = it.coerceIn(2000, 1_000_000) }
        priceHit?.let { config.priceHit = it.coerceAtLeast(0f) }
        priceMiss?.let { config.priceMiss = it.coerceAtLeast(0f) }
        priceOut?.let { config.priceOut = it.coerceAtLeast(0f) }
        db.apiConfigDao.upsert(config)
    }

    // ---------- 用量统计（v2.1） ----------

    /** 某个时间点之后的用量汇总（sinceTs=0 表示全部） */
    suspend fun getUsageTotals(sinceTs: Long = 0L): com.mgxd.mirror.data.db.dao.UsageTotals {
        return db.usageLogDao.totals(sinceTs)
    }

    /** 清空用量记录 */
    suspend fun clearUsageLogs() {
        db.usageLogDao.clearAll()
    }

    /** 检测文本是否包含敏感信息 */
    private fun isSensitive(text: String): Boolean {
        return SensitiveDataMasker.mask(text) != text
    }
}

/** v2.1：历史候选上限（真正注入多少由 token 预算决定） */
private const val HISTORY_CANDIDATE_LIMIT = 400