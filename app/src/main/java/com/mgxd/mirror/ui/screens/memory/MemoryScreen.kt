package com.mgxd.mirror.ui.screens.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mgxd.mirror.data.db.entity.FactMemoryEntity
import com.mgxd.mirror.domain.FactFields
import com.mgxd.mirror.ui.MainViewModel
import java.util.Calendar
import java.util.Locale

/**
 * 记忆库（条目 2 / 20 / N1 / 15）。
 *
 * - 六类固定分类，字段可选填
 * - 支持手动新增、编辑、删除（删除二次确认）
 * - 支持按类别 / 关键词筛选
 * - 支持一键「AI 整理」：去重合并、补全归类，结果先预览再落库
 */
@Composable
fun MemoryScreen(viewModel: MainViewModel, modifier: Modifier = Modifier, onBack: () -> Unit) {
    val facts by viewModel.facts.collectAsStateWithLifecycle()
    val organizing by viewModel.organizing.collectAsStateWithLifecycle()
    val preview by viewModel.organizePreview.collectAsStateWithLifecycle()
    val message by viewModel.memoryMessage.collectAsStateWithLifecycle()
    val filterType by viewModel.factFilterType.collectAsStateWithLifecycle()
    val keyword by viewModel.factKeyword.collectAsStateWithLifecycle()

    var editing by remember { mutableStateOf<FactMemoryEntity?>(null) }
    var creating by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<FactMemoryEntity?>(null) }

    LaunchedEffect(Unit) { viewModel.setFactFilter(null, "") }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("记忆库", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "共 ${facts.size} 条 · 仅存本地",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = { viewModel.organizeFacts() }, enabled = !organizing) {
                if (organizing) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(4.dp))
                Text("AI 整理")
            }
            IconButton(onClick = { creating = true }) {
                Icon(Icons.Filled.Add, contentDescription = "添加记忆")
            }
        }

        // 搜索框
        OutlinedTextField(
            value = keyword,
            onValueChange = { viewModel.setFactKeyword(it) },
            placeholder = { Text("搜索记忆内容…") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            singleLine = true,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        )

        // 类别筛选
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item {
                FilterChip(
                    selected = filterType == null,
                    onClick = { viewModel.setFactFilter(null) },
                    label = { Text("全部") }
                )
            }
            items(FactMemoryEntity.ALL_TYPES) { type ->
                FilterChip(
                    selected = filterType == type,
                    onClick = { viewModel.setFactFilter(type) },
                    label = { Text(type) }
                )
            }
        }

        message?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }

        if (facts.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "还没有这一类记忆～\n多聊两句，或者点右上角 + 手动添加",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            // 防御：AI 整理后万一出现重复 id，LazyColumn 的 key 冲突会直接崩溃，这里先去重
            val safeFacts = remember(facts) { facts.distinctBy { it.id } }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(safeFacts, key = { it.id }) { fact ->
                    FactCard(
                        fact = fact,
                        onClick = { editing = fact },
                        onDelete = { pendingDelete = fact }
                    )
                }
            }
        }
    }

    // 新增 / 编辑弹窗
    if (creating) {
        EditFactDialog(
            fact = FactMemoryEntity(type = FactMemoryEntity.TYPE_EVENT, source = FactMemoryEntity.SOURCE_MANUAL),
            isNew = true,
            onDismiss = { creating = false },
            onSave = {
                viewModel.saveFact(it)
                creating = false
            }
        )
    }
    editing?.let { fact ->
        EditFactDialog(
            fact = fact,
            isNew = false,
            onDismiss = { editing = null },
            onSave = {
                viewModel.saveFact(it)
                editing = null
            }
        )
    }

    // 删除二次确认（条目 15），已设置 PIN 时需先输入
    pendingDelete?.let { fact ->
        var pin by remember { mutableStateOf("") }
        var pinError by remember { mutableStateOf(false) }
        val pinRequired = !viewModel.profile.value?.lockPin.isNullOrBlank()
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除这条记忆？") },
            text = {
                Column {
                    Text("「${fact.content}」\n\n删除后「另一个我」就不记得这件事了，无法恢复。")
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
                        viewModel.deleteFactConfirmed(fact.id)
                        pendingDelete = null
                    } else {
                        pinError = true
                    }
                }) {
                    Text("确认删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            }
        )
    }

    // AI 整理预览（条目 2：先看差异再落库）
    preview?.let { p ->
        OrganizePreviewDialog(
            preview = p,
            onConfirm = { viewModel.applyOrganize() },
            onDismiss = { viewModel.dismissOrganize() }
        )
    }
}

// ---------------- 组件 ----------------

@Composable
private fun FactCard(
    fact: FactMemoryEntity,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val fieldDesc = FactFields.describe(fact.type, fact.fields)
    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = fact.type,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "★".repeat(fact.importance.coerceIn(1, 5)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = sourceLabel(fact.source) + " · " + formatDate(fact.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(text = fact.content, style = MaterialTheme.typography.bodyMedium)
                if (fieldDesc.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = fieldDesc,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "删除",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/** 新增 / 编辑记忆对话框：字段按类别动态显示，全部可选填 */
@Composable
private fun EditFactDialog(
    fact: FactMemoryEntity,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (FactMemoryEntity) -> Unit
) {
    var type by remember { mutableStateOf(fact.type) }
    var content by remember { mutableStateOf(fact.content) }
    var importance by remember { mutableStateOf(fact.importance.coerceIn(1, 5)) }
    val fieldValues = remember {
        mutableStateMapOf<String, String>().apply {
            FactFields.parse(fact.fields).forEach { (k, v) -> put(k, v) }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "添加记忆" else "编辑记忆") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // 类别
                Text("分类", style = MaterialTheme.typography.labelMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(FactMemoryEntity.ALL_TYPES) { t ->
                        FilterChip(
                            selected = type == t,
                            onClick = { type = t },
                            label = { Text(t) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("内容（一句话）") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3
                )
                Spacer(Modifier.height(8.dp))
                // 动态字段（可选填）
                FactFields.fieldsOf(type).forEach { field ->
                    OutlinedTextField(
                        value = fieldValues[field.key] ?: "",
                        onValueChange = { fieldValues[field.key] = it },
                        label = { Text("${field.label}（可选）") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text("重要度", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..5).forEach { level ->
                        FilterChip(
                            selected = importance == level,
                            onClick = { importance = level },
                            label = { Text("★$level") }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = content.isNotBlank(),
                onClick = {
                    onSave(
                        fact.copy(
                            type = type,
                            content = content.trim(),
                            importance = importance,
                            fields = FactFields.toJson(fieldValues.toMap()),
                            source = if (isNew) FactMemoryEntity.SOURCE_MANUAL else fact.source
                        )
                    )
                }
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** AI 整理结果预览：确认后才落库 */
@Composable
private fun OrganizePreviewDialog(
    preview: com.mgxd.mirror.data.repository.OrganizePreview,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val updates = preview.items.count { it.id > 0 }
    val newOnes = preview.items.count { it.id == 0L }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("整理预览") },
        text = {
            Column(modifier = Modifier.heightIn(max = 380.dp)) {
                Text(
                    text = "更新 $updates 条 · 新增 $newOnes 条 · 删除 ${preview.removedIds.size} 条",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(8.dp))
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    preview.items.forEach { item ->
                        Text(
                            text = "· ${item.type}｜${item.content}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                    if (preview.removedIds.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "将删除 ${preview.removedIds.size} 条重复或无价值的记录",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("应用整理") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

private fun sourceLabel(source: String): String = when (source) {
    FactMemoryEntity.SOURCE_CHAT -> "聊天"
    FactMemoryEntity.SOURCE_MANUAL -> "手动"
    FactMemoryEntity.SOURCE_GUIDE -> "引导"
    FactMemoryEntity.SOURCE_REPAIR -> "AI整理"
    else -> "聊天"
}

private fun formatDate(ts: Long): String {
    if (ts <= 0) return "—"
    val cal = Calendar.getInstance().apply { timeInMillis = ts }
    return String.format(
        Locale.getDefault(), "%d/%d",
        cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH)
    )
}