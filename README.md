# 自己 · MirrorSelf

> 你的数字镜像

一款 Android 应用：通过日常对话逐步学习你的表达习惯、事实记忆与情绪模式，长出一个「另一个我」。
它陪你聊天、替你写日记、帮你排日程，甚至能在日程时间点主动给你发消息。

| 项目 | 值 |
|---|---|
| 包名 | `com.mgxd.mirror` |
| 版本 | 2.0.9（versionCode 20） |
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
| 本地存储 | 手写 SQLite（`SQLiteOpenHelper`），无 Room，`mirror.db` **v7** |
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
./build_release.sh 2.0.9
# → /sdcard/Download/自己_v2.0.9.apk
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

`mirror.db`，当前 **v7**，7 张表：

| 表 | 用途 |
|---|---|
| `user_profile` | 画像、学习进度、人格锁、PIN、`mirrorName` |
| `schedule_event` | 日程条目 |
| `chat_message` | 聊天消息（含访客 `guest` / `guest_mirror`） |
| `api_config` | AI 接口地址与加密后的 Key |
| `fact_memory` | 事实记忆 |
| `entity_ask` | 实体追问记录 |
| `diary_entry` | AI 日记 |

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
