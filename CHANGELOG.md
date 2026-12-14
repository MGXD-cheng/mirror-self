# 更新记录

本文件记录「自己」（`com.mgxd.mirror`）每个版本的改动。
格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循语义化版本。

> 说明：2.0.6 及更早版本未做留档，此处从 2.0.7 开始记录。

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
