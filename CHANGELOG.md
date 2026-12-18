# 更新记录

本文件记录「自己」（`com.mgxd.mirror`）每个版本的改动。
格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循语义化版本。

> 说明：2.0.6 及更早版本未做留档，此处从 2.0.7 开始记录。

## [2.1.0] - 2026-12-18

> 上下文 / 记忆 / 用量 / 联网搜索四大升级。数据库 v7 → v8。

### 新增 · 分层上下文引擎
- 新增 `ContextAssembler`：按 token 预算分层组装上下文
  （L1 稳定前缀 → L2 滚动摘要 → L3 长期记忆 → L4 近期对话 → L5 当前输入 + 回复预留）
- 新增 `TokenEstimator`：CJK≈1 token/字、ASCII≈4 字符/token 的轻量估算
- 配置新增「上下文预算」（默认 32000 tokens，设置页可改）
- 历史消息不再按固定 4/8/15 轮截断，而是按 token 预算从新往旧装填，超预算自动后台摘要

### 新增 · 对话时间上下文
- 新增 `TimeLabels`：每条历史消息前注入时间戳（`[今天 22:45]` / `[昨天 09:12]` / `[12月16日 08:30]`）
- system 动态段新增 `<time_context>`：当前时间（含星期）+「距上一条消息已过去 N 天」

### 新增 · 记忆检索升级
- 新增 `MemoryRetriever`：评分排序（重要度×1.0 + 相关度×3.0 + 新鲜度×1.5 + 命中次数），
  大模型二元组重合率 + 画像兴趣/口头禅命中，候选池 30 → 100 条，按 600 token 预算截断
- 过滤垃圾记忆（纯问句/过短/无内容条目）
- `fact_memory` 新增 `usedCount`（命中次数，随 `markUsed` 累加）

### 新增 · 滚动摘要分块
- 新表 `chat_summary`：摘要按消息区间分块保存（fromMsgId/toMsgId/时间/内容）
- 历史被挤出预算时后台自动把最旧的对话压成结构化摘要（话题/事实/情绪/未完结的事）
- 提示词动态段注入 `<earlier_chat_summaries>`（最近 3 块，按预算截断）

### 新增 · 用量统计（DeepSeek）
- 新表 `usage_log`：每次调用记录 模型/来源/缓存命中/未命中/输出/思考 tokens/搜索次数/费用
- 流式请求加 `stream_options.include_usage`，解析 `usage.prompt_cache_hit_tokens` 等字段
- 新增 `DeepSeekPricing`：官方价表（高峰/空闲自动区分，模型名含 pro 走 v4-pro 价）
- 设置页「用量统计」区块：今日 / 近 7 天 / 累计 的缓存命中率、tokens、费用，可刷新/清空
- 设置页可填「自定义计价」（元/百万 tokens），留空走内置价

### 新增 · DeepSeek 服务端联网搜索 + 思考模式
- `thinking: {"type":"enabled"}`（默认开，设置页可关）
- `tools: [{"type":"deepseek_web_search"}]`（默认开，仅 deepseek-flash 生效）
  - 思考开 = 深度思考搜索；思考关 = 普通联网搜索；是否搜由模型判断
- 流式解析 `reasoning_content`（思考预览）与 `server_tool_event`（搜索/阅读状态）
- 聊天页显示「正在搜索：xxx」状态条与 2 行思考预览
- 引用来源随回复写入 `chat_message.sourcesJson`，气泡下方可展开「参考 N 篇」
- 旧 DuckDuckGo `WebSearch` 保留，作为非 DeepSeek 模型的降级方案

### 新增 · 口吻纠正记录与规律总结
- 「改为我的口吻」记录改为结构化 JSON：`{"o":原句,"c":改写,"t":时间戳}`（兼容旧纯字符串），最多 60 条
- 新增 `profile.speechPatterns`：纠正记录 ≥ 3 条时 AI 自动归纳说话规律（3~6 条短句）
- 提示词注入 `<speech_patterns>`，优先级高于单条 `<speech_corrections>`

### 变更
- **AI 日记改为镜像的口吻**：以「我（镜像）」为第一人称写，对话里用户为「ta」，用用户的语言风格
- 数据库 **v7 → v8**：新表 `usage_log`、`chat_summary`；`chat_message.sourcesJson`、
  `fact_memory.usedCount`、`user_profile.speechPatterns`、`api_config` 新增 6 列
- `api_config` 新增 `thinkingEnabled` / `webSearchEnabled` / `contextBudget` / `priceHit` / `priceMiss` / `priceOut`

## [2.0.9] - 2025

### 变更
- **聊天页在线状态改为「有网即在线」**：去掉只认 Wi-Fi 的限制，Wi-Fi 与移动数据都算在线。
  - 判定：`activeNetwork` 存在且具备 `NET_CAPABILITY_INTERNET`
  - 状态显示与「无网不回复」逻辑复用同一个 `online` 状态，避免两处判断不一致
- 移除 `NetworkMonitor.isWifiConnected()`（伴随 2.0.8 引入、2.0.9 废弃的冗余判断）
- 移除 `MainViewModel.mirrorOnline`，统一使用 `online`

### 修复
- Kotlin 把 `registerNetworkCallback(...)` 后换行的 lambda 误解析为 trailing lambda 参数，显式声明返回类型后修正

## [2.0.8] - 2025

### 新增
- **聊天页右上角「另一个我」在线状态**
  - 在线：翠绿色圆点 `#00C853` + 「在线」文字 `#00A846`
  - 离线：灰色圆点 `#9E9E9E` + 「离线」文字 `#757575`
  - 7dp 圆点，与顶栏细条风格一致
- `NetworkMonitor.observe()`：基于 `ConnectivityManager.NetworkCallback` 监听网络变化
  （`onAvailable` / `onLost` / `onCapabilitiesChanged`），状态实时刷新，不用轮询
- `ChatScreen` 在 `DisposableEffect` 中注册监听，`onDispose` 自动注销，避免泄漏

### 变更
- 聊天页顶栏左侧名称由硬编码「另一个我」改为读取 `profile.mirrorName`，与自定义昵称联动

### 修复
- 修正 `NetworkMonitor.observe()` 返回值类型声明（`() -> Unit` 显式标注）

## [2.0.7] - 2025

### 新增
- **「另一个我」昵称可编辑**（设置 → 局域网共享 → 昵称 + 保存，最多 12 字）
  - 访客网页标题、顶栏、对方气泡署名同步使用该昵称
  - AI 提示词 `guestSystemPrompt` 中的自称同步改为该昵称
  - 网页通过 `__MIRROR_NAME__` 占位符注入并做 HTML 转义，昵称含符号也不会破坏页面
- **设置页可查看局域网共享聊天记录**（新增 `GuestChatScreen`）
  - 访客对话（`sender` 为 `guest` / `guest_mirror`）单独展示，左右气泡区分
  - 每条带访客昵称与 `MM-dd HH:mm` 时间
  - 支持整体清空（二次确认，不影响用户自己的聊天记录）
- 应用图标更新（自适应图标 + monochrome 单色图层）

### 变更
- 数据库 **v6 → v7**：`user_profile` 表新增 `mirrorName` 列
  - 迁移注册表新增 `migrateTo7`
  - `REQUIRED_COLUMNS` 列级自愈同步补充
  - `TABLE_CREATE` 建表语句同步补充（`lockPin` 也一并补进建表语句）
- `MemoryScreen` / `DiaryScreen` 签名新增 `modifier` 参数

### 修复
- **记忆库、AI 日记页面顶栏被状态栏遮挡**
  - 根因：两页从 `ProfileScreen` 内以全屏子页方式 `return` 渲染时，未接收外层传入的 `modifier`
    （其中含 `Scaffold` 的 `innerPadding`，即状态栏与底部导航栏高度），根容器使用
    `Modifier.fillMaxSize()` 直接铺满导致顶栏压到状态栏下
  - 修复：签名改为 `(viewModel, modifier, onBack)`，根 `Column` 改用 `modifier.fillMaxSize()`

### 数据接口新增
- `ChatMessageDao.getAllGuest()` / `deleteAllGuest()`
- `MirrorRepository.getAllGuestMessages()` / `clearGuestMessages()` / `setMirrorName()`
- `MainViewModel.guestMessages` / `loadGuestMessages()` / `clearGuestMessages()` / `setMirrorName()`
