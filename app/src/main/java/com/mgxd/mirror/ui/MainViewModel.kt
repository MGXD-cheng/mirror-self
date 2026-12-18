package com.mgxd.mirror.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mgxd.mirror.data.db.entity.ChatMessageEntity
import com.mgxd.mirror.data.db.entity.FactMemoryEntity
import com.mgxd.mirror.data.db.entity.ScheduleEventEntity
import com.mgxd.mirror.data.db.entity.UserProfileEntity
import com.mgxd.mirror.data.repository.MirrorRepository
import com.mgxd.mirror.data.repository.OrganizePreview
import com.mgxd.mirror.worker.MirrorRepositoryProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 主 ViewModel：承载聊天、日程、画像、设置四大模块的 UI 状态。
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: MirrorRepository =
        MirrorRepositoryProvider.get(app)

    /**
     * 协程异常兜底：View 层的任何后台任务都不应该让进程闪退。
     * 未捕获异常统一转成可读提示（显示在对应页面的提示条里）。
     */
    private val crashGuard = kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        val msg = (e.message ?: e.javaClass.simpleName).take(100)
        _dataMessage.value = "操作失败：$msg"
        _chatNotice.value = "出了点问题：$msg"
        // 数据库异常同时让界面感知（避免静默无反应）
        if (e is android.database.SQLException) {
            _initError.value = "数据库异常：$msg"
        }
    }

    /** 带异常兜底的 launch：替代 viewModelScope.launch 用于"用户直接触发的写操作" */
    private fun safeLaunch(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) =
        viewModelScope.launch(crashGuard, block = block)

    // ---- 导航状态 ----
    val screen = MutableStateFlow(AppScreen.CHAT)

    // ---- 画像 ----
    private val _profile = MutableStateFlow<UserProfileEntity?>(null)
    val profile: StateFlow<UserProfileEntity?> = _profile.asStateFlow()

    // ---- 聊天 ----
    private val _messages = MutableStateFlow<List<ChatMessageEntity>>(emptyList())
    val messages: StateFlow<List<ChatMessageEntity>> = _messages.asStateFlow()

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    /** 流式文本：null=当前没有在生成；""=已开始但还没吐字（界面显示"正在输入中…"） */
    private val _streamingText = MutableStateFlow<String?>(null)
    val streamingText: StateFlow<String?> = _streamingText.asStateFlow()

    /** v2.1：服务端联网搜索状态提示（如「正在搜索：xxx」） */
    private val _searchStatus = MutableStateFlow<String?>(null)
    val searchStatus: StateFlow<String?> = _searchStatus.asStateFlow()

    /** v2.1：思考模式下的思考内容预览（reasoning_content，最多 200 字） */
    private val _thinkingText = MutableStateFlow<String?>(null)
    val thinkingText: StateFlow<String?> = _thinkingText.asStateFlow()

    /** 是否还有更早的历史（分页） */
    private val _hasMoreHistory = MutableStateFlow(false)
    val hasMoreHistory: StateFlow<Boolean> = _hasMoreHistory.asStateFlow()

    private val _loadingOlder = MutableStateFlow(false)
    val loadingOlder: StateFlow<Boolean> = _loadingOlder.asStateFlow()

    /** 聊天页顶部提示（离线 / 接口错误等），界面可关闭 */
    private val _chatNotice = MutableStateFlow<String?>(null)
    val chatNotice: StateFlow<String?> = _chatNotice.asStateFlow()

    /** 当前是否有网络（Wi-Fi 或流量均可）。无网时输入框提示"另一个我当前不在线哦~"，
     *  同时驱动聊天页右上角的在线状态（有网=在线，断网=离线）。 */
    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online.asStateFlow()

    fun refreshOnline() {
        _online.value = com.mgxd.mirror.util.NetworkMonitor.isOnline(getApplication())
    }

    // ---- AI 连接自检 ----
    private val _testResult = MutableStateFlow<String?>(null)
    val testResult: StateFlow<String?> = _testResult.asStateFlow()

    /** 启动阶段的致命错误（如数据库结构异常），用于展示错误页而不是闪退 */
    private val _initError = MutableStateFlow<String?>(null)
    val initError: StateFlow<String?> = _initError.asStateFlow()

    // ---- 日程 ----
    private val _todayEvents = MutableStateFlow<List<ScheduleEventEntity>>(emptyList())
    val todayEvents: StateFlow<List<ScheduleEventEntity>> = _todayEvents.asStateFlow()

    private val _upcomingEvents = MutableStateFlow<List<ScheduleEventEntity>>(emptyList())
    val upcomingEvents: StateFlow<List<ScheduleEventEntity>> = _upcomingEvents.asStateFlow()

    private val _selectedDate = MutableStateFlow(LocalDate.now())
    val selectedDate: StateFlow<LocalDate> = _selectedDate.asStateFlow()

    // ---- 学习记录 ----
    private val _learnLog = MutableStateFlow<String>("")
    val learnLog: StateFlow<String> = _learnLog.asStateFlow()

    // ---- API 配置表单 ----
    private val _apiConfigState = MutableStateFlow(ApiConfigUiState())
    val apiConfigState: StateFlow<ApiConfigUiState> = _apiConfigState.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val p = repository.getProfile()
                _profile.value = p
                if (p.onboardingDone) {
                    refreshAll()
                }
            } catch (e: Throwable) {
                // 数据库异常不应该让应用闪退：转成可读错误页
                _initError.value = (e.message ?: e.javaClass.simpleName).take(200)
            }
        }
    }

    /** 错误页的"重试"：重新初始化 */
    fun retryInit() {
        _initError.value = null
        viewModelScope.launch {
            try {
                val p = repository.getProfile()
                _profile.value = p
                if (p.onboardingDone) refreshAll()
                else _initError.value = null
            } catch (e: Throwable) {
                _initError.value = (e.message ?: e.javaClass.simpleName).take(200)
            }
        }
    }

    /** 节流：距上次评估超过 6 小时才重新让 AI 评估学习进度 */
    private fun maybeEvaluateProgress() {
        val last = _profile.value?.updatedAt ?: 0L
        val sixHours = 6 * 60 * 60 * 1000L
        if (System.currentTimeMillis() - last > sixHours) {
            refreshLearningProgress()
        }
    }

    fun navigate(screen: AppScreen) {
        this.screen.value = screen
    }

    /** 刷新所有数据（进入主界面后调用） */
    fun refreshAll() {
        viewModelScope.launch {
            try {
                _profile.value = repository.getProfile()
                // 满足条件时"另一个我"主动发来消息（记忆事件/日程/兴趣/时段/回访/随机）
                repository.proactiveMessage()
                loadLatestMessages()
                _facts.value = repository.getFacts()
                val today = LocalDate.now()
                _todayEvents.value = repository.ensureScheduleForDate(today)
                _upcomingEvents.value = repository.getUpcomingEvents(30)
                loadApiConfig()
                // 首次进入（还没有聊天记录）→ 由 AI 主动发起引导对话（条目 8）
                startOnboardingGuideIfNeeded()
                // 学习进度按需评估（条目 6）：超过 6 小时才重新请求，避免浪费额度
                maybeEvaluateProgress()
            } catch (e: Throwable) {
                _initError.value = (e.message ?: e.javaClass.simpleName).take(200)
            }
        }
    }

    // ---- 细节记忆 ----

    private val _facts = MutableStateFlow<List<FactMemoryEntity>>(emptyList())
    val facts: StateFlow<List<FactMemoryEntity>> = _facts.asStateFlow()

    fun loadFacts() {
        viewModelScope.launch {
            _facts.value = repository.getFacts()
        }
    }

    fun deleteFact(id: Long) {
        viewModelScope.launch {
            repository.deleteFact(id)
            _facts.value = repository.getFacts()
        }
    }

    fun clearFacts() {
        viewModelScope.launch {
            repository.clearFacts()
            _facts.value = emptyList()
        }
    }

    // ---- 记忆库筛选 / 编辑 / AI 整理 ----

    private val _factFilterType = MutableStateFlow<String?>(null)
    val factFilterType: StateFlow<String?> = _factFilterType.asStateFlow()

    private val _factKeyword = MutableStateFlow("")
    val factKeyword: StateFlow<String> = _factKeyword.asStateFlow()

    private val _organizing = MutableStateFlow(false)
    val organizing: StateFlow<Boolean> = _organizing.asStateFlow()

    private val _organizePreview = MutableStateFlow<OrganizePreview?>(null)
    val organizePreview: StateFlow<OrganizePreview?> = _organizePreview.asStateFlow()

    private val _memoryMessage = MutableStateFlow<String?>(null)
    val memoryMessage: StateFlow<String?> = _memoryMessage.asStateFlow()

    /** 按类别 / 关键词重新筛选记忆库 */
    fun setFactFilter(type: String?, keyword: String? = null) {
        _factFilterType.value = type
        if (keyword != null) _factKeyword.value = keyword
        viewModelScope.launch {
            _facts.value = repository.filterFacts(_factFilterType.value, _factKeyword.value)
        }
    }

    fun setFactKeyword(keyword: String) {
        _factKeyword.value = keyword
        viewModelScope.launch {
            _facts.value = repository.filterFacts(_factFilterType.value, keyword)
        }
    }

    /** 手动新增或保存编辑后的记忆 */
    fun saveFact(fact: FactMemoryEntity) {
        safeLaunch {
            if (fact.id > 0) repository.updateFact(fact) else repository.addFact(fact)
            _facts.value = repository.filterFacts(_factFilterType.value, _factKeyword.value)
            _memoryMessage.value = if (fact.id > 0) "已保存修改" else "已添加一条记忆"
        }
    }

    /** 删除单条记忆（界面需先二次确认） */
    fun deleteFactConfirmed(id: Long) {
        safeLaunch {
            repository.deleteFact(id)
            _facts.value = repository.filterFacts(_factFilterType.value, _factKeyword.value)
            _memoryMessage.value = "已删除"
        }
    }

    /** 触发一次 AI 整理（结果先进预览） */
    fun organizeFacts() {
        if (_organizing.value) return
        safeLaunch {
            _organizing.value = true
            _memoryMessage.value = null
            try {
                val preview = repository.organizeFacts()
                _organizePreview.value = preview
                _memoryMessage.value = preview.errorMessage
            } catch (e: Exception) {
                _memoryMessage.value = "整理失败：${e.message ?: "未知错误"}"
            } finally {
                _organizing.value = false
            }
        }
    }

    /** 确认应用整理结果（写库阶段，失败只提示不闪退） */
    fun applyOrganize() {
        val preview = _organizePreview.value ?: return
        safeLaunch {
            _organizing.value = true
            try {
                val error = repository.applyOrganize(preview)
                _organizePreview.value = null
                _facts.value = repository.filterFacts(_factFilterType.value, _factKeyword.value)
                _memoryMessage.value = error ?: "整理完成，记忆已更新"
            } catch (e: Exception) {
                _memoryMessage.value = "整理写入失败：${e.message ?: "未知错误"}"
            } finally {
                _organizing.value = false
            }
        }
    }

    fun dismissOrganize() {
        _organizePreview.value = null
    }

    fun clearMemoryMessage() {
        _memoryMessage.value = null
    }

    /** 调整主动消息程度（0=关闭 1=低 2=中 3=高） */
    fun setActiveLevel(level: Int) {
        viewModelScope.launch {
            val p = repository.getProfile()
            p.activeLevel = level
            repository.saveProfile(p)
            _profile.value = repository.getProfile()
        }
    }

    /** 主动追问开关（听到陌生细节时主动追问并记住） */
    fun setAskEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val p = repository.getProfile()
            p.askEnabled = enabled
            repository.saveProfile(p)
            _profile.value = repository.getProfile()
        }
    }

    /** 保存用户手动编辑的数字画像 */
    fun saveProfile(profile: UserProfileEntity) {
        viewModelScope.launch {
            repository.saveProfile(profile)
            _profile.value = repository.getProfile()
        }
    }

    // ---- 聊天 ----

    /**
     * 发送消息（乐观上屏 + 流式回复）。
     *
     * 1. 用户消息立刻显示在列表里（不等接口）
     * 2. 顶部状态条显示"正在输入中…"
     * 3. AI 回复通过 SSE 流式逐字填充，按句自动分段
     * 4. 失败：该条消息标红，界面提供"重发"
     */
    fun sendMessage(text: String, imagePath: String = "") {
        if ((text.isBlank() && imagePath.isBlank()) || _sending.value) return
        viewModelScope.launch {
            _sending.value = true
            _streamingText.value = ""
            _chatNotice.value = null
            _searchStatus.value = null
            _thinkingText.value = null

            // 乐观上屏：先插一条临时消息（负 id 占位，落库后由刷新替换）
            val temp = ChatMessageEntity(
                id = -System.currentTimeMillis(),
                sender = "user",
                content = text.trim(),
                timestamp = System.currentTimeMillis(),
                imagePath = imagePath
            )
            _messages.value = _messages.value + temp

            try {
                val result = repository.sendUserMessage(
                userInput = text.trim(),
                imagePath = imagePath,
                onDelta = { delta ->
                    _streamingText.value = (_streamingText.value ?: "") + delta
                },
                onThinkingDelta = { t ->
                    // 思考过程只在还没开始输出正文时展示（前 200 字足够看）
                    val cur = _thinkingText.value ?: ""
                    if (cur.length < 200) _thinkingText.value = (cur + t).take(200)
                },
                onSearchEvent = { status ->
                    _searchStatus.value = status
                }
            )
                _streamingText.value = null
                loadLatestMessages()
                _profile.value = repository.getProfile()
                if (!result.ok) {
                    _chatNotice.value = result.errorMessage
                }
            } catch (e: Exception) {
                _streamingText.value = null
                _chatNotice.value = e.message ?: "出了点问题，重发试试？"
                loadLatestMessages()
            } finally {
                _sending.value = false
                _streamingText.value = null
                _searchStatus.value = null
                _thinkingText.value = null
            }
        }
    }

    /**
     * 发送图片消息（条目 1）：压缩落到本地 → 以视觉模型请求 → 气泡里显示图片。
     */
    fun sendImage(uri: android.net.Uri) {
        if (_sending.value) return
        viewModelScope.launch {
            val path = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.mgxd.mirror.util.ImageUtil.copyCompressed(getApplication(), uri)
            }
            if (path == null) {
                _chatNotice.value = "图片读取失败，换一张试试"
                return@launch
            }
            sendMessage("", path)
        }
    }

    /** 重发一条失败的消息（删除原记录后重新发送） */
    fun resendMessage(message: ChatMessageEntity) {
        if (_sending.value) return
        viewModelScope.launch {
            if (message.id > 0) {
                repository.deleteMessage(message.id)
            }
            _messages.value = _messages.value.filterNot { it.id == message.id }
            sendMessage(message.content, message.imagePath)
        }
    }

    /** 删除单条消息（条目 3） */
    fun deleteMessage(id: Long) {
        viewModelScope.launch {
            if (id > 0) repository.deleteMessage(id)
            _messages.value = _messages.value.filterNot { it.id == id }
        }
    }

    /** 加载最近一页（默认 50 条），并判断是否还有更早的记录 */
    private suspend fun loadLatestMessages() {
        val page = repository.getRecentMessages(PAGE_SIZE)
        _messages.value = page
        _hasMoreHistory.value = page.size >= PAGE_SIZE
    }

    /** 上滑/下拉加载更早的一页（每次 50 条，条目 12） */
    fun loadOlderMessages() {
        if (_loadingOlder.value || !_hasMoreHistory.value) return
        val oldestTs = _messages.value.firstOrNull()?.timestamp ?: return
        viewModelScope.launch {
            _loadingOlder.value = true
            try {
                val older = repository.getMessagesBefore(oldestTs, PAGE_SIZE)
                if (older.isEmpty()) {
                    _hasMoreHistory.value = false
                } else {
                    _messages.value = older + _messages.value
                    if (older.size < PAGE_SIZE) _hasMoreHistory.value = false
                }
            } finally {
                _loadingOlder.value = false
            }
        }
    }

    /** 关闭聊天页提示 */
    fun clearChatNotice() {
        _chatNotice.value = null
    }

    /**
     * 口吻纠正（条目 14）：长按 AI 消息 →「改为我的口吻」。
     * 把"为什么不对 + 应该怎么说"作为一条纠正记录写入画像，随后立即生效。
     */
    fun correctSpeech(originalReply: String, correctedText: String) {
        viewModelScope.launch {
            try {
                // v2.1：结构化记录 {原句, 改写, 时间}，≥3 条时自动让 AI 归纳说话规律（speechPatterns）
                repository.recordSpeechCorrection(originalReply, correctedText)
                _profile.value = repository.getProfile()
                _chatNotice.value = null
            } catch (e: Exception) {
                _chatNotice.value = "口吻已记下，但保存失败：${e.message ?: "未知错误"}"
            }
        }
    }

    /** 手动让 AI 重新归纳一次「说话规律」（设置/画像页可用） */
    fun resummarizeSpeechPatterns() {
        viewModelScope.launch {
            try {
                repository.summarizeSpeechPatterns()
                _profile.value = repository.getProfile()
                _dataMessage.value = "说话规律已更新"
            } catch (e: Exception) {
                _dataMessage.value = "总结失败：${e.message ?: "未知错误"}"
            }
        }
    }

    /** 手动添加一条口吻纠正（不带原句） */
    fun addSpeechCorrection(text: String) {
        if (text.isBlank()) return
        correctSpeech("", text)
    }

    // ---- AI 日记（条目 13） ----

    private val _diaries = MutableStateFlow<List<com.mgxd.mirror.data.db.entity.DiaryEntity>>(emptyList())
    val diaries: StateFlow<List<com.mgxd.mirror.data.db.entity.DiaryEntity>> = _diaries.asStateFlow()

    private val _diaryBusy = MutableStateFlow(false)
    val diaryBusy: StateFlow<Boolean> = _diaryBusy.asStateFlow()

    fun loadDiaries() {
        viewModelScope.launch { _diaries.value = repository.getDiaries() }
    }

    /** 生成今天（或指定日期）的日记；当天没有聊天则不会生成 */
    fun generateDiary(date: LocalDate = LocalDate.now()) {
        if (_diaryBusy.value) return
        viewModelScope.launch {
            _diaryBusy.value = true
            try {
                val diary = repository.generateDiaryForDate(date)
                _diaries.value = repository.getDiaries()
                _dataMessage.value = if (diary == null) "当天没有聊天，所以没有日记" else "日记已生成"
            } finally {
                _diaryBusy.value = false
            }
        }
    }

    fun deleteDiary(id: Long) {
        viewModelScope.launch {
            repository.deleteDiary(id)
            _diaries.value = repository.getDiaries()
            _dataMessage.value = "日记已删除"
        }
    }

    // ---- 学习进度 AI 评估（条目 6） ----

    private val _evaluating = MutableStateFlow(false)
    val evaluating: StateFlow<Boolean> = _evaluating.asStateFlow()

    fun refreshLearningProgress() {
        if (_evaluating.value) return
        viewModelScope.launch {
            _evaluating.value = true
            try {
                repository.evaluateLearningProgress()
                _profile.value = repository.getProfile()
            } finally {
                _evaluating.value = false
            }
        }
    }

    // ---- 数据管理：导出 / 导入 / 人格锁定 / PIN ----

    private val _dataMessage = MutableStateFlow<String?>(null)
    val dataMessage: StateFlow<String?> = _dataMessage.asStateFlow()

    fun clearDataMessage() {
        _dataMessage.value = null
    }

    /** 导出全部聊天记录到 Download（失败则退回到应用私有目录） */
    fun exportChats() {
        viewModelScope.launch {
            try {
                val json = repository.exportChatHistoryJson()
                val path = com.mgxd.mirror.util.FileExporter.saveToDownloads(
                    getApplication(), "mirror-chat-${System.currentTimeMillis()}.json", json
                )
                _dataMessage.value = "已导出：$path"
            } catch (e: Exception) {
                _dataMessage.value = "导出失败：${e.message ?: "未知错误"}"
            }
        }
    }

    /** 导入聊天记录（去重合并） */
    fun importChats(json: String) {
        viewModelScope.launch {
            val result = repository.importChatHistoryJson(json)
            _dataMessage.value = when {
                result.error != null -> result.error
                else -> "导入完成：新增 ${result.added} 条，跳过重复 ${result.skipped} 条"
            }
            loadLatestMessages()
        }
    }

    /** 人格锁定开关（要求学习进度 ≥ 80） */
    fun setPersonaLocked(locked: Boolean) {
        viewModelScope.launch {
            val p = repository.getProfile()
            if (locked && p.learningProgress < 80) {
                _dataMessage.value = "学习进度到 80% 才能锁定人格（当前 ${p.learningProgress}%）"
                return@launch
            }
            repository.setPersonaLocked(locked)
            _profile.value = repository.getProfile()
            _dataMessage.value = if (locked) "人格已锁定：不再学习、不写记忆库" else "人格已解锁，恢复学习"
        }
    }

    // ---- 全量备份 / 恢复 ----

    /** 备份全部数据（数据库整库）到 Download */
    fun backupAllData() {
        viewModelScope.launch {
            _dataMessage.value = "正在备份…"
            try {
                val path = repository.backupAllData()
                _dataMessage.value = "✅ 已备份：$path"
            } catch (e: Exception) {
                _dataMessage.value = "备份失败：${e.message ?: "未知错误"}"
            }
        }
    }

    /** 从 .db 备份恢复全部数据（完成后需重启） */
    fun restoreFromBackup(bytes: ByteArray) {
        viewModelScope.launch {
            _dataMessage.value = "正在恢复…"
            val result = repository.restoreFromBackup(bytes)
            _dataMessage.value = if (result.ok) "✅ ${result.message}" else "❌ ${result.message}"
            if (result.ok) {
                // 画像/消息可能整体换了，刷新一次界面状态
                runCatching { _profile.value = repository.getProfile() }
                runCatching { loadLatestMessages() }
            }
        }
    }

    /** 设置 / 清除隐私锁 PIN（4 位数字，空字符串表示关闭） */
    fun setLockPin(pin: String) {
        viewModelScope.launch {
            val p = repository.getProfile()
            p.lockPin = pin.trim()
            repository.saveProfile(p)
            _profile.value = repository.getProfile()
            _dataMessage.value = if (pin.isBlank()) "已关闭隐私锁" else "隐私锁已开启"
        }
    }

    /** 校验 PIN（删除 / 重置前的二次校验）。未设置 PIN 时直接通过 */
    fun verifyPin(input: String): Boolean {
        val pin = _profile.value?.lockPin.orEmpty()
        return pin.isBlank() || pin == input.trim()
    }

    /** 首次引导：AI 主动开口（仅在还没有聊天记录时生效） */
    fun startOnboardingGuideIfNeeded() {
        viewModelScope.launch {
            val started = repository.startOnboardingGuide()
            if (started) loadLatestMessages()
        }
    }

    // ---- 局域网共享（N2） ----

    private val _lanRunning = MutableStateFlow(false)
    val lanRunning: StateFlow<Boolean> = _lanRunning.asStateFlow()

    fun refreshLanState() {
        _lanRunning.value = com.mgxd.mirror.network.LanChatService.isRunning()
    }

    // ---- 局域网共享：昵称 & 访客记录 ----

    /** 访客对话记录（设置在「设置 → 局域网共享」下查看） */
    private val _guestMessages = MutableStateFlow<List<ChatMessageEntity>>(emptyList())
    val guestMessages: StateFlow<List<ChatMessageEntity>> = _guestMessages.asStateFlow()

    fun loadGuestMessages() {
        viewModelScope.launch {
            _guestMessages.value = runCatching { repository.getAllGuestMessages() }.getOrDefault(emptyList())
        }
    }

    fun clearGuestMessages() {
        viewModelScope.launch {
            val n = runCatching { repository.clearGuestMessages() }.getOrDefault(0)
            loadGuestMessages()
            _dataMessage.value = "已清空访客聊天记录（$n 条）"
        }
    }

    /** 修改「另一个我」的昵称（局域网共享时展示给访客） */
    fun setMirrorName(name: String) {
        viewModelScope.launch {
            repository.setMirrorName(name)
            _profile.value = repository.getProfile()
        }
    }

    /** 局域网共享聊天的访问地址 */
    fun lanAddress(): String {
        val ip = com.mgxd.mirror.util.NetUtils.localIpAddress() ?: "未连接局域网"
        return "http://$ip:${com.mgxd.mirror.network.LanChatServer.DEFAULT_PORT}"
    }

    fun toggleLanShare(enable: Boolean) {
        try {
            val ctx = getApplication<Application>()
            if (enable) {
                com.mgxd.mirror.network.LanChatService.start(ctx)
                _dataMessage.value = "局域网共享已开启：" + lanAddress()
            } else {
                com.mgxd.mirror.network.LanChatService.stop(ctx)
                _dataMessage.value = "局域网共享已关闭"
            }
            _lanRunning.value = enable
        } catch (e: Exception) {
            _dataMessage.value = "操作失败：${e.message ?: "未知错误"}"
        }
    }

    // ---- 日程 ----

    fun selectDate(date: LocalDate) {
        _selectedDate.value = date
        viewModelScope.launch {
            _todayEvents.value = repository.ensureScheduleForDate(date)
        }
    }

    fun regenerateToday() {
        viewModelScope.launch {
            repository.regenerateDate(LocalDate.now())
            _todayEvents.value = repository.getEventsForDate(LocalDate.now())
        }
    }

    // ---- 设置 ----

    fun loadApiConfig() {
        viewModelScope.launch {
            val config = repository.getApiConfig()
            _apiConfigState.value = ApiConfigUiState(
                baseUrl = config.baseUrl,
                model = config.model,
                visionModel = config.visionModel,
                maxTokens = config.maxTokens,
                temperature = config.temperature,
                enableFallback = config.enableFallback,
                thinkingEnabled = config.thinkingEnabled,
                webSearchEnabled = config.webSearchEnabled,
                contextBudget = config.contextBudget,
                priceHit = config.priceHit,
                priceMiss = config.priceMiss,
                priceOut = config.priceOut
            )
        }
    }

    fun saveApiConfig(
        baseUrl: String,
        apiKey: String,
        model: String,
        maxTokens: Int,
        temperature: Float,
        enableFallback: Boolean,
        visionModel: String = "",
        thinkingEnabled: Boolean? = null,
        webSearchEnabled: Boolean? = null,
        contextBudget: Int? = null,
        priceHit: Float? = null,
        priceMiss: Float? = null,
        priceOut: Float? = null
    ) {
        viewModelScope.launch {
            repository.saveApiConfig(
                baseUrl = baseUrl,
                apiKey = apiKey,
                model = model,
                maxTokens = maxTokens,
                temperature = temperature,
                enableFallback = enableFallback,
                timeoutSeconds = 30,
                visionModel = visionModel,
                thinkingEnabled = thinkingEnabled,
                webSearchEnabled = webSearchEnabled,
                contextBudget = contextBudget,
                priceHit = priceHit,
                priceMiss = priceMiss,
                priceOut = priceOut
            )
            loadApiConfig()
        }
    }

    // ---- 用量统计（v2.1） ----

    private val _usageToday = MutableStateFlow(com.mgxd.mirror.data.db.dao.UsageTotals())
    val usageToday: StateFlow<com.mgxd.mirror.data.db.dao.UsageTotals> = _usageToday.asStateFlow()

    private val _usageWeek = MutableStateFlow(com.mgxd.mirror.data.db.dao.UsageTotals())
    val usageWeek: StateFlow<com.mgxd.mirror.data.db.dao.UsageTotals> = _usageWeek.asStateFlow()

    private val _usageAll = MutableStateFlow(com.mgxd.mirror.data.db.dao.UsageTotals())
    val usageAll: StateFlow<com.mgxd.mirror.data.db.dao.UsageTotals> = _usageAll.asStateFlow()

    /** 刷新用量统计（今天 / 近 7 天 / 全部） */
    fun loadUsageStats() {
        viewModelScope.launch {
            try {
                val now = System.currentTimeMillis()
                val zone = java.time.ZoneId.systemDefault()
                val todayStart = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli()
                val weekStart = LocalDate.now().minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli()
                _usageToday.value = repository.getUsageTotals(todayStart)
                _usageWeek.value = repository.getUsageTotals(weekStart)
                _usageAll.value = repository.getUsageTotals(0L)
            } catch (e: Exception) {
                // 统计失败不影响主流程
            }
        }
    }

    /** 清空用量记录 */
    fun clearUsageStats() {
        viewModelScope.launch {
            runCatching { repository.clearUsageLogs() }
            loadUsageStats()
            _dataMessage.value = "用量统计已清空"
        }
    }

    /** 用当前配置测试 AI 连接，结果写入 [testResult] */
    fun testConnection() {
        viewModelScope.launch {
            _testResult.value = "测试中，请稍候…"
            val config = repository.getApiConfig()
            _testResult.value = repository.testConnection(config)
        }
    }

    // ---- Onboarding ----

    fun completeOnboarding(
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
        viewModelScope.launch {
            repository.completeOnboarding(
                identity, wake, sleep, commute, workStart, workEnd,
                personality, interests, catchphrases, toneWords, psychologyJson
            )
            refreshAll()
            navigate(AppScreen.CHAT)
        }
    }
}

enum class AppScreen {
    CHAT, SCHEDULE, PROFILE, SETTINGS
}

/** 聊天分页大小：初次加载 50 条，每次向前多加载 50 条 */
private const val PAGE_SIZE = 50

data class ApiConfigUiState(
    val baseUrl: String = "https://api.deepseek.com/v1/chat/completions",
    val model: String = "deepseek-chat",
    val visionModel: String = "deepseek-flash",
    val maxTokens: Int = 1024,
    val temperature: Float = 0.8f,
    val enableFallback: Boolean = true,
    // v2.1
    val thinkingEnabled: Boolean = true,
    val webSearchEnabled: Boolean = true,
    val contextBudget: Int = 32000,
    val priceHit: Float = 0f,
    val priceMiss: Float = 0f,
    val priceOut: Float = 0f
)