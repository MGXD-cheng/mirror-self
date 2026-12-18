package com.mgxd.mirror.ui.screens.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mgxd.mirror.data.db.entity.ChatMessageEntity
import com.mgxd.mirror.ui.MainViewModel
import kotlinx.coroutines.delay
import java.util.Calendar
import java.util.Locale

/**
 * 聊天界面：用户与「另一个我」对话。
 *
 * v2.0 体验改动：
 * - 顶部状态条显示「正在输入中…」（不再用气泡里的转圈）
 * - 用户消息立刻上屏；AI 回复流式逐字写入，按句自动分段冒出来
 * - 每条消息带时间戳，跨天自动插入日期分隔
 * - 全量记录 + 分页：初始 50 条，上滑加载更早的 50 条
 * - 无网络 / 接口失败：消息标红，可一键重发
 * - 长按消息：删除；长按 AI 消息还可「改为我的口吻」让 ta 学习
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val streaming by viewModel.streamingText.collectAsStateWithLifecycle()
    val sending by viewModel.sending.collectAsStateWithLifecycle()
    val notice by viewModel.chatNotice.collectAsStateWithLifecycle()
    val online by viewModel.online.collectAsStateWithLifecycle()
    val hasMore by viewModel.hasMoreHistory.collectAsStateWithLifecycle()
    val loadingOlder by viewModel.loadingOlder.collectAsStateWithLifecycle()
    // v2.1：服务端联网搜索状态 / 思考预览
    val searchStatus by viewModel.searchStatus.collectAsStateWithLifecycle()
    val thinking by viewModel.thinkingText.collectAsStateWithLifecycle()

    var input by remember { mutableStateOf("") }
    var correctTarget by remember { mutableStateOf<ChatMessageEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<ChatMessageEntity?>(null) }
    val listState = rememberLazyListState()

    // 防御：临时消息/重发可能造成 id 冲突，LazyColumn key 重复会直接崩溃
    val safeMessages = remember(messages) { messages.distinctBy { it.id } }

    // 选图（条目 1）
    val imagePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) viewModel.sendImage(uri) }

    // 联网状态定期刷新
    DisposableEffect(Unit) {
        viewModel.refreshOnline()
        onDispose { }
    }
    LaunchedEffect(messages.size, sending) {
        viewModel.refreshOnline()
    }

    // 新消息 / 生成结束时滚到底部
    LaunchedEffect(messages.size, streaming != null) {
        if (messages.isNotEmpty() && streaming == null) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    // 滑到顶部附近 → 自动加载更早的 50 条
    val shouldLoadMore by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex <= 2 &&
                hasMore && !loadingOlder && !sending
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) viewModel.loadOlderMessages()
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶部：名字 + 学习进度 + 在线状态（有网即在线，Wi-Fi / 流量都算）
        val appContext = androidx.compose.ui.platform.LocalContext.current
        DisposableEffect(Unit) {
            viewModel.refreshOnline()
            val unregister = com.mgxd.mirror.util.NetworkMonitor.observe(appContext) {
                viewModel.refreshOnline()
            }
            onDispose { unregister() }
        }
        profile?.let { p ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${p.mirrorName.ifBlank { "另一个我" }} · 学习 ${p.learningProgress}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                if (p.personaLocked) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "人格已锁定",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
                Spacer(Modifier.weight(1f))
                OnlineBadge(online = online)
            }
        }

        // 顶部「正在输入中…」状态条（条目 18）
        AnimatedVisibility(visible = streaming != null, enter = fadeIn(), exit = fadeOut()) {
            TypingStatusBar()
        }

        // v2.1：思考模式预览（最多 2 行）
        if (!thinking.isNullOrBlank()) {
            Text(
                text = thinking.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }

        // v2.1：服务端联网搜索状态（「正在搜索：xxx」）
        if (!searchStatus.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = "🔍 " + searchStatus.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        // 离线 / 接口错误提示条（可关闭）
        notice?.let { msg ->
            NoticeBar(message = msg, onClose = { viewModel.clearChatNotice() })
        }

        // 消息列表
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 顶部：加载更早
            item(key = "load_more") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        loadingOlder -> CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        hasMore -> Text(
                            text = "上滑加载更早的消息",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        messages.size > 0 -> Text(
                            text = "— 这是全部记录了 —",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 防御：临时消息/重发可能造成 id 冲突，LazyColumn key 重复会直接崩溃
            itemsIndexed(safeMessages, key = { _, m -> m.id }) { index, msg ->
                // 跨天插入日期分隔
                val showDate = index == 0 || !isSameDay(safeMessages[index - 1].timestamp, msg.timestamp)
                if (showDate) {
                    DateDivider(msg.timestamp)
                }
                MessageBubble(
                    message = msg,
                    onDelete = { deleteTarget = msg },
                    onRetry = { viewModel.resendMessage(msg) },
                    onCorrect = { correctTarget = msg }
                )
            }

            // 流式回复：按句分段逐条冒出
            if (streaming != null) {
                val parts = splitForStreaming(streaming ?: "")
                itemsIndexed(parts) { i, part ->
                    val isLast = i == parts.lastIndex
                    StreamingBubble(text = part, showCursor = isLast)
                }
            }
        }

        // 输入栏
        InputBar(
            input = input,
            onInputChange = { input = it },
            online = online,
            sending = sending,
            onPickImage = { imagePicker.launch("image/*") },
            onSend = {
                val text = input
                if (text.isNotBlank() || online) {
                    viewModel.sendMessage(text)
                    input = ""
                }
            }
        )
    }

    // 口吻纠正对话框（条目 14）
    correctTarget?.let { target ->
        CorrectSpeechDialog(
            original = target.content,
            onDismiss = { correctTarget = null },
            onConfirm = { corrected ->
                viewModel.correctSpeech(target.content, corrected)
                correctTarget = null
            }
        )
    }

    // 删除单条消息的二次确认（条目 15）：设置过 PIN 时需校验
    deleteTarget?.let { target ->
        var pin by remember { mutableStateOf("") }
        var pinError by remember { mutableStateOf(false) }
        val pinRequired = !profile?.lockPin.isNullOrBlank()
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除这条消息？") },
            text = {
                Column {
                    Text("删除后无法恢复，也不会再发送给 AI。")
                    if (pinRequired) {
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = pin,
                            onValueChange = { pin = it.filter { c -> c.isDigit() }.take(4); pinError = false },
                            label = { Text("输入 4 位隐私锁 PIN") },
                            isError = pinError,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (pinError) {
                            Text(
                                "PIN 不对",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (viewModel.verifyPin(pin)) {
                        viewModel.deleteMessage(target.id)
                        deleteTarget = null
                    } else {
                        pinError = true
                    }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }
}

// ---------------- 组件 ----------------

/** 顶部「正在输入中…」，三个点依次跳动 */
@Composable
private fun TypingStatusBar() {
    val transition = rememberInfiniteTransition(label = "typing")
    val dot1 by transition.animateFloat(
        initialValue = 0.3f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "d1"
    )
    val dot2 by transition.animateFloat(
        initialValue = 0.3f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(600, delayMillis = 200), RepeatMode.Reverse), label = "d2"
    )
    val dot3 by transition.animateFloat(
        initialValue = 0.3f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(600, delayMillis = 400), RepeatMode.Reverse), label = "d3"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "正在输入中",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(2.dp))
        listOf(dot1, dot2, dot3).forEach { alpha ->
            Box(
                modifier = Modifier
                    .padding(horizontal = 1.dp)
                    .size(3.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
            )
        }
    }
}

/** 离线 / 接口错误提示条 */
@Composable
private fun NoticeBar(message: String, onClose: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "关闭",
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/** 在线状态徽标：有网络（Wi-Fi 或流量）→ 翠绿色圆点「在线」，断网 → 灰色圆点「离线」 */
@Composable
private fun OnlineBadge(online: Boolean) {
    val dotColor = if (online) Color(0xFF00C853) else Color(0xFF9E9E9E)
    val textColor = if (online) Color(0xFF00A846) else Color(0xFF757575)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = if (online) "在线" else "离线",
            style = MaterialTheme.typography.labelSmall,
            color = textColor
        )
    }
}

/** 日期分隔（今天 / 昨天 / M月d日） */
@Composable
private fun DateDivider(timestamp: Long) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = formatDayLabel(timestamp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                .padding(horizontal = 10.dp, vertical = 3.dp)
        )
    }
}

/** 已落库消息气泡 */
@Composable
private fun MessageBubble(
    message: ChatMessageEntity,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    onCorrect: () -> Unit
) {
    val isUser = message.sender == "user"
    val failed = message.status == ChatMessageEntity.STATUS_FAILED
    var menuOpen by remember { mutableStateOf(false) }

    val bg = when {
        failed -> MaterialTheme.colorScheme.errorContainer
        isUser -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val textColor = when {
        failed -> MaterialTheme.colorScheme.onErrorContainer
        isUser -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurface
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Column(
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Box {
                Box(
                    modifier = Modifier
                        .clip(bubbleShape(isUser))
                        .background(bg)
                        .combinedClickable(
                            onClick = { },
                            onLongClick = { menuOpen = true }
                        )
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    Column {
                        // 图片消息（条目 1）
                        if (message.imagePath.isNotBlank()) {
                            val bitmap = remember(message.imagePath) {
                                com.mgxd.mirror.util.ImageUtil.loadBitmap(message.imagePath)
                            }
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap.asImageBitmap(),
                                    contentDescription = "图片",
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier
                                        .widthIn(max = 220.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                                if (message.content.isNotBlank()) {
                                    Spacer(Modifier.height(6.dp))
                                }
                            }
                        }
                        if (message.content.isNotBlank()) {
                            Text(
                                text = message.content,
                                color = textColor,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isUser) FontWeight.Medium else FontWeight.Normal
                            )
                        }
                    }
                }

                // 长按菜单：删除 / 改为我的口吻
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("删除这条") },
                        onClick = { menuOpen = false; onDelete() }
                    )
                    if (!isUser) {
                        DropdownMenuItem(
                            text = { Text("改为我的口吻") },
                            onClick = { menuOpen = false; onCorrect() }
                        )
                    }
                }
            }

            // 时间戳 + 失败重发
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatTime(message.timestamp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp)
                )
                if (failed) {
                    TextButton(onClick = onRetry, modifier = Modifier.height(28.dp)) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(2.dp))
                        Text("重发", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            // v2.1：联网搜索引用来源（可展开）
            if (message.sourcesJson.isNotBlank()) {
                SourceStrip(message.sourcesJson)
            }
        }
    }
}

/** v2.1：联网搜索的引用来源（折叠展示：参考 N 篇） */
@Composable
private fun SourceStrip(sourcesJson: String) {
    var expanded by remember { mutableStateOf(false) }
    val sources = remember(sourcesJson) {
        runCatching {
            val arr = org.json.JSONArray(sourcesJson)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("url", "").trim()
                if (url.isBlank()) null else (o.optString("title", url).trim() to url)
            }
        }.getOrDefault(emptyList())
    }
    if (sources.isEmpty()) return
    Column(modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp)) {
        Text(
            text = if (expanded) "▾ 参考 ${sources.size} 篇" else "▸ 参考 ${sources.size} 篇",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .combinedClickable(onClick = { expanded = !expanded }, onLongClick = { })
                .padding(horizontal = 4.dp, vertical = 2.dp)
        )
        if (expanded) {
            sources.forEach { (title, url) ->
                Text(
                    text = "· $title\n  $url",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
    }
}

/** 流式回复气泡（最后一段带闪烁光标） */
@Composable
private fun StreamingBubble(text: String, showCursor: Boolean) {
    var cursorOn by remember { mutableStateOf(true) }
    if (showCursor) {
        LaunchedEffect(Unit) {
            while (true) {
                delay(500)
                cursorOn = !cursorOn
            }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(bubbleShape(false))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            Text(
                text = if (showCursor && cursorOn) "$text▌" else text,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyLarge
            )
        }
    }
}

/** 输入栏：无网时提示「另一个我当前不在线哦~」 */
@Composable
private fun InputBar(
    input: String,
    onInputChange: (String) -> Unit,
    online: Boolean,
    sending: Boolean,
    onPickImage: () -> Unit,
    onSend: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (!online) {
            Text(
                text = "另一个我当前不在线哦~",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onPickImage, enabled = !sending) {
                Icon(
                    Icons.Filled.Image,
                    contentDescription = "发送图片",
                    modifier = Modifier.size(22.dp)
                )
            }
            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                placeholder = {
                    Text(if (online) "和另一个自己聊聊…" else "网络断了，等一下再发～")
                },
                modifier = Modifier.weight(1f),
                maxLines = 4,
                shape = RoundedCornerShape(20.dp)
            )
            Spacer(Modifier.width(6.dp))
            IconButton(
                onClick = onSend,
                enabled = !sending && input.isNotBlank()
            ) {
                if (sending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
                }
            }
        }
    }
}

/** 口吻纠正对话框 */
@Composable
private fun CorrectSpeechDialog(
    original: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("改成你的口吻") },
        text = {
            Column {
                Text(
                    text = "原句：$original",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("你会怎么说？") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "「另一个我」会记住这个表达习惯，以后这么说",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) {
                Text("记住")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

// ---------------- 工具 ----------------

private fun bubbleShape(isUser: Boolean): RoundedCornerShape =
    if (isUser) {
        RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp)
    } else {
        RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp)
    }

/** 流式文本 → 气泡分段：按句末标点切开，最后一段保留未完成内容 */
private fun splitForStreaming(text: String): List<String> {
    if (text.isBlank()) return listOf("")
    val parts = text.split(Regex("(?<=[。！？!?…\\n])"))
        .map { it.trim() }
        .filter { it.isNotBlank() }
    return parts.ifEmpty { listOf(text) }
}

private fun formatTime(ts: Long): String {
    val cal = Calendar.getInstance().apply { timeInMillis = ts }
    return String.format(
        Locale.getDefault(), "%02d:%02d",
        cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE)
    )
}

private fun formatDayLabel(ts: Long): String {
    val cal = Calendar.getInstance().apply { timeInMillis = ts }
    val now = Calendar.getInstance()
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    return when {
        isSameDay(cal.timeInMillis, now.timeInMillis) -> "今天"
        isSameDay(cal.timeInMillis, yesterday.timeInMillis) -> "昨天"
        cal.get(Calendar.YEAR) == now.get(Calendar.YEAR) ->
            "${cal.get(Calendar.MONTH) + 1}月${cal.get(Calendar.DAY_OF_MONTH)}日"
        else ->
            "${cal.get(Calendar.YEAR)}年${cal.get(Calendar.MONTH) + 1}月${cal.get(Calendar.DAY_OF_MONTH)}日"
    }
}

private fun isSameDay(a: Long, b: Long): Boolean {
    val ca = Calendar.getInstance().apply { timeInMillis = a }
    val cb = Calendar.getInstance().apply { timeInMillis = b }
    return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) &&
        ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
}