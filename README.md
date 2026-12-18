# 自己 · MirrorSelf

> 你的数字镜像

一款 Android 应用：通过日常对话逐步学习你的表达习惯、事实记忆与情绪模式，长出一个「另一个我」。
它陪你聊天、替你写日记、帮你排日程，甚至能在日程时间点主动给你发消息。

| 项目 | 值 |
|---|---|
| 包名 | `com.mgxd.mirror` |
| 版本 | 2.1.0（versionCode 21） |
| 平台 | Android 7.0+（minSdk 24），targetSdk 35 |
| 构建产物 | `/sdcard/Download/自己_v{version}.apk` |

---

## 功能

### 聊天
- 流式逐字回复，按句自动分段冒出（`StreamMarkerFilter` 处理分段标记）
- 每条消息带时间戳，跨天自动插入日期分隔
- 全量记录 + 分页：初始 50 条，上滑加载更早的 50 条
- 无网络 / 接口失败：消息标红，可一键重发
- 长按消息删除；长按 AI 消息可「改为我的口吻」让 ta 学习
- 支持发送图片（`ImageUtil` 压缩）
- 顶部状态条显示「正在输入中…」，右上角显示在线状态（有网即在线）
- **思考模式**（v2.1，默认开）：`thinking={"type":"enabled"}`，思考预览显示在顶部（2 行）
- **DeepSeek 服务端联网搜索**（v2.1，默认开）：声明 `deepseek_web_search`
  - 思考开 = 深度思考搜索；思考关 = 普通联网搜索；模型自行判断是否搜索
  - 搜索过程显示「正在搜索：xxx」；回答的引用来源挂在消息上（可展开「参考 N 篇」）
  - 仅 `deepseek-flash` 生效；旧 DuckDuckGo `WebSearch` 保留作为非 DeepSeek 模型降级

### 上下文与记忆（v2.1）

**分层上下文（`ContextAssembler`）**——按 token 预算分配：

| 层 | 内容 | 预算 |
|---|---|---|
| L1 稳定前缀 | 角色 / 风格 / 画像 / 日程（永不变，命中缓存） | 固定 |
| L2 滚动摘要 | `chat_summary` 最近 3 块 | 10%，上限 800 |
| L3 长期记忆 | 相关 fact | 15%，上限 600 |
| L4 近期对话 | 带时间戳的真实消息 | 占剩余 |
| L5 当前输入 | 用户这句话 + 回复预留 + 安全余量 | 固定 |

- 总预算默认 **32000 tokens**（设置页可改）；放得下就一条不丢，超出从最旧的消息开始丢
- **对话时间**：每条历史消息前注入 `[今天 22:45]` / `[昨天 09:12]` / `[12月16日 08:30]`；
  system 动态段带 `<time_context>`（当前时间 + 距上一条消息多久）
- **记忆检索（`MemoryRetriever`）**：`score = 重要度×1.0 + 相关度×3.0 + 新鲜度×1.5 + 命中次数加成`
  - 相关度 = 字符二元组重合率 + 画像兴趣/口头禅命中；新鲜度 = `exp(-天数/30)`
  - 候选池 100 条，按 600 token 预算截断；过滤纯问句/过短等垃圾记忆
  - 命中后回写 `lastUsedAt` 与 `usedCount`
- **滚动摘要**：历史超出预算时，后台把最旧的对话压成结构化摘要块（话题/事实/情绪/未完结），
  存进 `chat_summary` 表，下次请求以 `<earlier_chat_summaries>` 注入
- **token 估算（`TokenEstimator`）**：CJK≈1/字、ASCII≈4 字符/token

### 用量与费用（v2.1）

- 每次 AI 调用（聊天 / 摘要 / 日记 / 记忆整理…）的 `usage` 全部落库 `usage_log`
- 字段：模型、来源、`prompt_cache_hit_tokens`、`prompt_cache_miss_tokens`、输出、思考 tokens、搜索次数、估算费用
- 设置页「用量统计」：今日 / 近 7 天 / 累计 的 **缓存命中率**、tokens、**费用**，可刷新、清空
- 计价（`DeepSeekPricing`，元/百万 tokens）：

| 模型 | 空闲时段 | 高峰时段 |
|---|---|---|
| deepseek-flash | 0.02 / 1 / 4 | 0.04 / 2 / 8 |
| deepseek-v4-pro | 0.15 / 4.5 / 13.5 | 0.30 / 9 / 27 |

  高峰 = 北京时间工作日 9:00-12:00、14:00-18:00，其余（含周末）空闲半价；设置页可填自定义计价覆盖

### 口吻纠正与规律（v2.1）

- 「改为我的口吻」记录为结构化 JSON：`{"o":原句,"c":改写,"t":时间戳}`，最多 60 条
- 纠正 ≥ 3 条时 AI 自动归纳 `speechPatterns`（3~6 条说话规律，短句）
- 提示词注入 `<speech_patterns>` + `<speech_corrections>`

### 记忆
- **事实记忆**（`fact_memory`）：从对话中抽取的关于你的事实，按类型归类（`FactExtractor` / `FactFields`）
- **实体问答**（`entity_ask`）：对同一个人/事反复追问的记录，驱动 `EntityCuriosity` 主动发问
- **记忆库页面**：分类浏览、删除

### AI 日记
- 基于当天对话自动生成日记（`diary_entry`），按日期归档

### 画像
- 学习进度百分比、人格锁定开关
- 心理学档案（`PsychologyProfile` / `ProfileAnalyzer`），由 `ProfileRefreshWorker` 定期刷新

### 日程
- 输入一段话，AI 解析成结构化日程（`ScheduleGenerator`）
- 到点提醒：`ScheduleCheckWorker` 检查 + 通知渠道「镜像日程提醒」
- 开机自恢复：`BootReceiver` 重新注册 Worker

### 主动消息
- `MirrorActiveWorker` 在合适的时间主动发来消息（`ActiveGreetings` / `ActiveMessenger`）

### 局域网共享
- `LanChatService` 起一个内嵌 HTTP 服务（默认端口 **8080**），同一 Wi-Fi 下用浏览器就能访问
- 访客身份独立（`guest` / `guest_mirror`），与你自己聊天记录互不干扰
- 「另一个我」的昵称可自定义（最多 12 字），网页标题、顶栏、气泡署名、AI 提示词自称全部联动
- 访客记录可在「设置 → 查看局域网共享聊天记录」中查看、清空

### 设置
- 自配 AI 接口：`baseUrl` + API Key（Key 经 `CryptoManager` 加密存储）
- 4 位隐私锁 PIN
- 数据导出（`FileExporter`）

### 隐私与容错
- API Key 加密落库，日志输出经 `SensitiveDataMasker` 脱敏
- `CrashHandler` 全局崩溃捕获
- 启动阶段数据库异常不闪退，走错误页（`initError`）

---

## 技术栈

| 类别 | 选型 |
|---|---|
| 语言 / UI | Kotlin 2.3.10 + Jetpack Compose（BOM 2026.01.01）+ Material 3 |
| 构建 | AGP 9.0.0 / Gradle 9.1.0 / JDK 17 |
| 本地存储 | 手写 SQLite（`SQLiteOpenHelper`），无 Room，`mirror.db` **v8** |
| 网络 | Retrofit 2.9 + OkHttp 4.12 + Gson |
| 异步 | Coroutines 1.7.3 + StateFlow |
| 后台任务 | WorkManager 2.9 |
| 架构 | 单 Activity + Compose 状态屏 + `MainViewModel`（StateFlow 驱动的 MVVM） |

> Release 当前 **未开启 R8/混淆**（`isMinifyEnabled = false`）。

---

## 目录结构

```
app/src/main/java/com/mgxd/mirror/
├── MainActivity.kt              # 唯一 Activity，Compose 入口
├── MirrorApp.kt                 # Application，初始化 DB / CrashHandler / Worker
├── data/
│   ├── db/
│   │   ├── MirrorDbHelper.kt    # 建表语句唯一来源 TABLE_CREATE + 迁移注册表
│   │   ├── AppDatabase.kt       # 单例封装
│   │   ├── dao/                 # 7 个 DAO（手写 SQL）
│   │   └── entity/              # 5 个实体
│   ├── network/                 # AiApiService / AiModels / AiRepository
│   └── repository/MirrorRepository.kt   # 业务数据汇总入口
├── domain/                      # 纯逻辑：提示词、事实抽取、画像分析、日程生成
│   ├── PromptBuilder.kt         # 提示词拼装（含访客版 guestSystemPrompt）
│   ├── FactExtractor.kt / FactFields.kt
│   ├── ProfileAnalyzer.kt / PsychologyProfile.kt
│   ├── ScheduleGenerator.kt
│   ├── ActiveGreetings.kt / ActiveMessenger.kt
│   ├── EntityCuriosity.kt
│   └── FallbackReplies.kt
├── network/
│   ├── LanChatServer.kt         # 内嵌 HTTP 服务 + 聊天网页（纯原生 JS 轮询）
│   └── LanChatService.kt        # 前台服务托管
├── ui/
│   ├── MainViewModel.kt         # 全部状态（StateFlow）
│   ├── screens/
│   │   ├── chat/                # 聊天页
│   │   ├── memory/              # 记忆库
│   │   ├── diary/               # AI 日记
│   │   ├── schedule/            # 日程
│   │   ├── profile/             # 画像（含记忆库/日记子页入口）
│   │   ├── settings/            # 设置 + GuestChatScreen（访客记录）
│   │   └── onboarding/          # 首启引导
│   └── theme/
├── util/                        # CryptoManager / CrashHandler / NetworkMonitor / WebSearch ...
└── worker/                      # 3 个 Worker + BootReceiver + WorkerScheduler
```

资源：`app/src/main/res/`（自适应图标 `mipmap-anydpi-v26` + 5 档 webp + monochrome 单色图层）

---

## 构建

### 环境准备

```bash
chmod +x ./setup_android_env.sh
./setup_android_env.sh
```

脚本会把 ARM64 版 `aapt2` 替换进 SDK build-tools 35.0.0 与 Gradle 缓存
（官方 aapt2 在 ARM64 Linux 下不可用）。来源与校验值见脚本内注释。

### 打包 Release

```bash
./build_release.sh 2.1.0
# → /sdcard/Download/自己_v2.1.0.apk
```

脚本流程：

1. `assembleRelease`
2. **校验资源是否真的进了 APK** —— AGP 9.0 在 ARM64/proot 下 `packageRelease` 会谎报成功，
   实际 `resources.arsc` / `AndroidManifest.xml` 缺失
3. 如果缺失：把 `linked-resources-binary-format-release.ap_` 里的资源合并进 APK，再用 `apksigner` 重新签名
4. 拷贝到 `/sdcard/Download/`

> 版本号一致性：脚本会对比传入的 `VERSION` 与 `app/build.gradle.kts` 中的 `versionName`，
> 并检查 `CHANGELOG.md` 是否已有对应条目，不一致会给出警告。

### 发版清单

1. `app/build.gradle.kts` 改 `versionCode` / `versionName`
2. `CHANGELOG.md` 补上该版本的改动
3. `./build_release.sh <versionName>`
4. 校验产物：`unzip -l` 看条目数、`apksigner verify --print-certs` 看签名

---

## 数据库

`mirror.db`，当前 **v8**，9 张表：

| 表 | 用途 |
|---|---|
| `user_profile` | 画像、学习进度、人格锁、PIN、`mirrorName`、`speechPatterns`（v2.1） |
| `schedule_event` | 日程条目 |
| `chat_message` | 聊天消息（含访客 `guest` / `guest_mirror`）；v2.1 加 `sourcesJson`（联网引用） |
| `api_config` | AI 接口地址与加密后的 Key；v2.1 加思考/搜索/预算/计价字段 |
| `fact_memory` | 事实记忆；v2.1 加 `usedCount` |
| `entity_ask` | 实体追问记录 |
| `diary_entry` | AI 日记（v2.1 起为镜像口吻） |
| `usage_log` | **v2.1** AI 用量：缓存命中/未命中/输出/思考 tokens、搜索次数、费用 |
| `chat_summary` | **v2.1** 滚动摘要块：消息区间 + 内容 |

结构维护约定：

- **建表语句只写一处**：`MirrorDbHelper.TABLE_CREATE`，`onCreate` 与迁移共用，避免结构漂移
- 迁移按版本号注册（`migrateToN`），逐个顺序执行
- `REQUIRED_COLUMNS` 做列级自愈：老库缺列时自动 `ALTER TABLE` 补齐

---

## 签名

- Keystore：`keystore/release.jks`，alias `mirror`
- 证书：`CN=MirrorSelf, OU=Mirror, O=LingxiTech, L=Beijing, ST=Beijing, C=CN`
- SHA-256：`d5a3803eff2f0efefb41f92177d6a4e020e11a5cf3e89fa36970a9054e684fa5`

> ⚠️ Keystore 密码当前以明文写在 `app/build.gradle.kts` 与 `build_release.sh` 中，
> 本仓库不适合直接公开。若要开源，请先改为 `local.properties` 或环境变量读取。

---

## 已知问题

- `wakeRegex` 会把「7:40 就上课了」误判成起床时间
- 记忆库会存下问句类脏数据（用户提问被当成事实）
- Release 未开启 R8，APK 体积未优化

---

## 更新记录

见 [CHANGELOG.md](CHANGELOG.md)。
