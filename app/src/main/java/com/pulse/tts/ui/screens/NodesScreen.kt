package com.pulse.tts.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulse.tts.data.ApiVersion
import com.pulse.tts.data.CallMode
import com.pulse.tts.data.TtsNode
import com.pulse.tts.data.exportNodesJson
import com.pulse.tts.data.knownGroups
import com.pulse.tts.data.orderedAutoQueueIds
import com.pulse.tts.data.selectAutoCandidates
import com.pulse.tts.data.selectGroupOrder
import com.pulse.tts.ui.LocalAppSettings
import com.pulse.tts.ui.components.LocalAppHaptics
import com.pulse.tts.ui.appViewModel
import com.pulse.tts.ui.components.AddNodeSheet
import com.pulse.tts.ui.components.BatchAddSheet
import com.pulse.tts.ui.components.BatchBar
import com.pulse.tts.ui.components.EditNodeSheet
import com.pulse.tts.ui.components.EmptyState
import com.pulse.tts.ui.components.HealthTile
import com.pulse.tts.ui.components.HeaderIcon
import com.pulse.tts.ui.components.NodeBadge
import com.pulse.tts.ui.components.NodeDetailSheet
import com.pulse.tts.ui.components.NodeSelectBox
import com.pulse.tts.ui.components.PulseIconTile
import com.pulse.tts.ui.components.PulseMainHeader
import com.pulse.tts.ui.theme.MonoTextStyle
import com.pulse.tts.ui.theme.LocalStatusColors
import com.pulse.tts.ui.util.BadgeTone
import com.pulse.tts.ui.util.cardMeta
import com.pulse.tts.ui.util.nodeBadges
import com.pulse.tts.ui.util.nodeSummary
import com.pulse.tts.ui.util.sortNodesForSelection
import com.pulse.tts.ui.util.uiState
import com.pulse.tts.ui.util.validateNodeDraft
import com.pulse.tts.viewmodel.NodesViewModel
import java.time.Instant
import kotlinx.coroutines.delay

/**
 * 节点一级页：品牌头部 + 调度概览 + 模式分段器 + 健康卡片。
 * 卡片信息层级对齐 Pulse 原型：健康图标 / 名称与徽章 / 延迟与测试时间 / 地址。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NodesScreen(
    onToast: (String) -> Unit,
) {
    val vm: NodesViewModel = appViewModel {
        NodesViewModel(it.nodeRepository, it.settings, it.logStore, it.networkMonitor)
    }
    val context = LocalContext.current
    val appSettings = LocalAppSettings.current
    val haptics = LocalAppHaptics.current
    val nodes by vm.nodes.collectAsState()
    val online by vm.online.collectAsState()
    val groups = remember(nodes) { knownGroups(nodes) }
    val config by vm.poolConfig.collectAsState()
    val adding by vm.adding.collectAsState()
    val importing by vm.importing.collectAsState()
    val busyNodeIds by vm.busyNodeIds.collectAsState()
    val speedBusyIds by vm.speedBusyIds.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    var showBatchAdd by remember { mutableStateOf(false) }
    var detailId by remember { mutableStateOf<String?>(null) }
    var editNodeId by remember { mutableStateOf<String?>(null) }
    var deleteNodeId by remember { mutableStateOf<String?>(null) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    var selectMode by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingExport by remember { mutableStateOf<List<TtsNode>>(emptyList()) }

    fun exitSelection() {
        selectMode = false
        selected = emptySet()
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val export = pendingExport
        pendingExport = emptyList()
        if (uri != null && export.isNotEmpty()) {
            runCatching {
                val stream = context.contentResolver.openOutputStream(uri)
                    ?: error("无法写入文件")
                stream.bufferedWriter().use {
                    it.write(exportNodesJson(export, appSettings, Instant.now().toString()))
                }
            }.onSuccess {
                onToast("已导出 ${export.size} 个节点（不含密钥）")
                exitSelection()
            }.onFailure {
                onToast("导出失败：${it.message ?: "未知错误"}")
            }
        }
    }

    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }

    val summary = nodes.nodeSummary(now)
    val primaryId = remember(nodes, config, now) {
        when (config.mode) {
            CallMode.AUTO -> selectAutoCandidates(nodes, config.autoQueue.orEmpty(), now)
                .firstOrNull()?.id
            CallMode.GROUP -> selectGroupOrder(nodes, config.groupIds, config.groupLastId, now)
                .firstOrNull()?.id
            CallMode.MANUAL -> config.manualId
        }
    }

    val allSelected = nodes.isNotEmpty() && selected.containsAll(nodes.map { it.id })
    val autoQueue = config.autoQueue.orEmpty()
    val autoPositions = remember(nodes, autoQueue) {
        orderedAutoQueueIds(nodes, autoQueue).withIndex().associate { (i, id) -> id to i + 1 }
    }
    val selectNodes = remember(nodes) { sortNodesForSelection(nodes) }
    val displayNodes = if (selectMode) selectNodes else nodes

    BackHandler(enabled = selectMode) { exitSelection() }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            NodesHeader(
                count = nodes.size,
                selectMode = selectMode,
                onSelect = {
                    if (selectMode) exitSelection() else selectMode = true
                },
                onAdd = { showAdd = true },
                onLongAdd = {
                    haptics.longPress()
                    showBatchAdd = true
                },
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = 2.dp,
                    bottom = if (selectMode) 260.dp else 96.dp,
                ),
            ) {
                if (!selectMode) {
                    item {
                        Hero(config.mode)
                    }
                    item {
                        NetworkStatusRow(online = online)
                    }
                    item {
                        SummaryRow(summary.available, summary.cooling, summary.disabled)
                    }
                    item {
                        ModeSegmented(
                            mode = config.mode,
                            onMode = vm::setMode,
                            modifier = Modifier.padding(top = 16.dp, bottom = 14.dp),
                        )
                    }
                } else {
                    item {
                        SelectSortTip()
                    }
                }

                if (nodes.isEmpty()) {
                    item {
                        EmptyState(
                            "还没有节点。点右上角 + 添加第一个 TTS 接口。",
                            Modifier.padding(bottom = 4.dp),
                        )
                    }
                } else {
                    items(displayNodes, key = { it.id }) { node ->
                        val badges = nodeBadges(
                            mode = config.mode,
                            node = node,
                            primaryId = primaryId,
                            manualId = config.manualId,
                            groupIds = config.groupIds,
                            now = now,
                        )
                        fun toggleCheck() {
                            selected = if (node.id in selected) selected - node.id
                            else selected + node.id
                        }
                        NodeCard(
                            node = node,
                            isPrimary = node.id == primaryId,
                            statusBadge = badges.status,
                            statusTone = badges.statusTone,
                            roleBadge = badges.role,
                            now = now,
                            selectMode = selectMode,
                            checked = node.id in selected,
                            inAutoQueue = node.id in autoQueue,
                            autoPosition = autoPositions[node.id],
                            inGroup = node.id in config.groupIds,
                            isManual = node.id == config.manualId,
                            onClick = {
                                if (selectMode) toggleCheck() else detailId = node.id
                            },
                            onLongClick = {
                                haptics.longPress()
                                if (selectMode) {
                                    toggleCheck()
                                } else {
                                    selectMode = true
                                    selected = setOf(node.id)
                                }
                            },
                            onToggleCheck = { toggleCheck() },
                            onToggleAuto = { vm.toggleAutoQueueMember(node.id) },
                            onToggleGroup = { vm.toggleGroupMember(node.id) },
                            onToggleManual = { vm.setManual(node.id) },
                            modifier = Modifier.animateItemPlacement(),
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                }

                if (!selectMode) {
                    item {
                        Spacer(Modifier.height(2.dp))
                        AddNodeButton(
                            onClick = { showAdd = true },
                            onLongClick = {
                                haptics.longPress()
                                showBatchAdd = true
                            },
                        )
                        Spacer(Modifier.height(12.dp))
                        HintRow()
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }

        if (selectMode) {
            BatchBar(
                selectedCount = selected.size,
                allSelected = allSelected,
                showClearCooldown = nodes.any { it.id in selected && it.isCoolingDown(now) },
                showExportAction = true,
                onSelectAll = {
                    selected = if (allSelected) emptySet() else nodes.map { it.id }.toSet()
                },
                onInvert = { selected = nodes.map { it.id }.toSet() - selected },
                onExit = { exitSelection() },
                onTest = {
                    vm.testNodes(selected) { message ->
                        onToast(message)
                    }
                },
                onSpeed = {
                    vm.testSpeed(selected) { message ->
                        onToast(message)
                    }
                },
                onClearCooldown = {
                    vm.clearCooldown(selected) { message ->
                        onToast(message)
                        exitSelection()
                    }
                },
                onDisable = {
                    val anyEnabled = nodes.any { it.id in selected && !it.disabled }
                    vm.setDisabledBatch(selected, anyEnabled) { message ->
                        onToast(message)
                        exitSelection()
                    }
                },
                onExport = {
                    val export = nodes.filter { it.id in selected && !it.builtin }
                    if (export.isEmpty()) {
                        onToast("内置节点不参与导出")
                    } else {
                        pendingExport = export
                        exportLauncher.launch("tts-nodes.json")
                    }
                },
                onDelete = {
                    val targets = nodes.filter { it.id in selected && !it.builtin }
                    if (targets.isEmpty()) onToast("内置节点不可删除") else confirmBatchDelete = true
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = 12.dp, end = 12.dp, bottom = 72.dp),
            )
        }
    }

    if (showAdd) {
        AddNodeSheet(
            adding = adding,
            groups = groups,
            onDismiss = { if (!adding) showAdd = false },
            onSave = { url, label, apiKey, group ->
                vm.addNode(url, label, apiKey, group) { message ->
                    showAdd = false
                    onToast(message)
                }
            },
        )
    }

    if (showBatchAdd) {
        BatchAddSheet(
            adding = importing,
            groups = groups,
            onDismiss = { if (!importing) showBatchAdd = false },
            onImport = { raw, group, autoTest ->
                vm.importNodes(raw, group, autoTest) { message ->
                    showBatchAdd = false
                    onToast(message)
                }
            },
        )
    }

    if (confirmBatchDelete) {
        val targets = nodes.filter { it.id in selected && !it.builtin }.map { it.id }
        val count = targets.size
        AlertDialog(
            onDismissRequest = { confirmBatchDelete = false },
            title = { Text("删除 $count 个节点？") },
            text = { Text("将删除 $count 个节点，并从自动队列与轮询池中移除。此操作不可撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmBatchDelete = false
                        vm.deleteNodes(targets) { message ->
                            onToast(message)
                            exitSelection()
                        }
                    },
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchDelete = false }) { Text("取消") }
            },
        )
    }

    val detailNode = nodes.firstOrNull { it.id == detailId }
    if (detailNode != null) {
        val detailBadges = nodeBadges(
            mode = config.mode,
            node = detailNode,
            primaryId = primaryId,
            manualId = config.manualId,
            groupIds = config.groupIds,
            now = now,
        )
        NodeDetailSheet(
            node = detailNode,
            badges = detailBadges,
            now = now,
            testing = detailNode.id in busyNodeIds && detailNode.id !in speedBusyIds,
            speeding = detailNode.id in speedBusyIds,
            onDismiss = { detailId = null },
            onTest = { vm.testNode(detailNode.id, onToast) },
            onSpeed = { vm.testSpeed(listOf(detailNode.id), onToast) },
            onClearCooldown = { vm.clearCooldown(listOf(detailNode.id), onToast) },
            onToggleDisabled = {
                vm.setDisabled(detailNode.id, !detailNode.disabled, onToast)
            },
            onEdit = {
                detailId = null
                editNodeId = detailNode.id
            },
            onDelete = { deleteNodeId = detailNode.id },
        )
    }

    val editNode = nodes.firstOrNull { it.id == editNodeId && !it.builtin }
    if (editNode != null) {
        EditNodeSheet(
            node = editNode,
            groups = groups,
            onDismiss = { editNodeId = null },
            onSave = { label, apiKey, group ->
                vm.updateNodeMeta(editNode.id, label, apiKey, group)
                editNodeId = null
                onToast("节点信息已保存")
            },
        )
    }

    val deleteNode = nodes.firstOrNull { it.id == deleteNodeId && !it.builtin }
    if (deleteNode != null) {
        AlertDialog(
            onDismissRequest = { deleteNodeId = null },
            title = { Text("删除节点？") },
            text = { Text("将删除「${deleteNode.label.ifBlank { deleteNode.baseUrl }}」，此操作不可撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.deleteNode(deleteNode.id) { message ->
                            deleteNodeId = null
                            if (detailId == deleteNode.id) detailId = null
                            onToast(message)
                        }
                    },
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteNodeId = null }) { Text("取消") }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NodesHeader(
    count: Int,
    selectMode: Boolean,
    onSelect: () -> Unit,
    onAdd: () -> Unit,
    onLongAdd: () -> Unit,
) {
    PulseMainHeader(
        title = if (selectMode) "多选节点" else "节点",
        subtitle = if (selectMode) "共 $count 个 · 按延迟从低到高" else "$count 个节点",
        leading = { PulseIconTile(Icons.Rounded.Dns, size = 38, shape = CircleShape) },
        actions = {
            HeaderIcon(
                icon = Icons.Rounded.Checklist,
                description = "多选",
                active = selectMode,
                onClick = onSelect,
            )
            if (!selectMode) {
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(MaterialTheme.shapes.small)
                        .combinedClickable(onClick = onAdd, onLongClick = onLongAdd),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = "添加节点",
                        modifier = Modifier.size(21.dp),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        },
    )
}

@Composable
private fun Hero(mode: CallMode) {
    val eyebrow = when (mode) {
        CallMode.AUTO -> "自动调度"
        CallMode.GROUP -> "轮询调度"
        CallMode.MANUAL -> "手选节点"
    }
    val description = when (mode) {
        CallMode.AUTO -> "自动队列按延迟从低到高依次尝试，失败自动切换；连续失败 3 次冷却 10 分钟，到点自动回到原位。"
        CallMode.GROUP -> "在勾选的轮询池内按顺序轮流调用，单节点失败自动切换。"
        CallMode.MANUAL -> "只使用选定的节点，连续失败 3 次后停止调用，重新测试成功可恢复。"
    }
    Column(Modifier.padding(top = 14.dp, bottom = 18.dp)) {
        Text(
            eyebrow,
            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.5.sp),
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "声音从哪里来。",
            style = MaterialTheme.typography.headlineMedium,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NetworkStatusRow(online: Boolean) {
    val status = LocalStatusColors.current
    val color = if (online) status.ok else status.warn
    val text = if (online) {
        "网络正常 · 节点调度可用"
    } else {
        "网络不可用 · 暂停节点切换，不消耗冷却"
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp),
        shape = RoundedCornerShape(10.dp),
        color = color.copy(alpha = 0.10f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color),
            )
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = color,
            )
        }
    }
}

@Composable
private fun SummaryRow(available: Int, cooling: Int, disabled: Int) {
    val status = LocalStatusColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SummaryCell("$available", "可用", status.ok, Modifier.weight(1f))
        SummaryCell("$cooling", "冷却中", status.warn, Modifier.weight(1f))
        SummaryCell("$disabled", "已停用", status.muted, Modifier.weight(1f))
    }
}

@Composable
private fun SummaryCell(value: String, label: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 11.dp)) {
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                color = color,
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ModeSegmented(
    mode: CallMode,
    onMode: (CallMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = listOf(
        CallMode.AUTO to "自动",
        CallMode.GROUP to "轮询",
        CallMode.MANUAL to "手选",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (value, label) ->
            val selected = mode == value
            Surface(
                onClick = { onMode(value) },
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp),
                shape = MaterialTheme.shapes.extraSmall,
                color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                contentColor = if (selected) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant,
                shadowElevation = if (selected) 1.dp else 0.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectSortTip() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(
            Icons.Rounded.SwapVert,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(14.dp),
        )
        Text(
            "先测延迟，延迟低的排在前面；没测过的排最后",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NodeCard(
    node: TtsNode,
    isPrimary: Boolean,
    statusBadge: String?,
    statusTone: BadgeTone?,
    roleBadge: String?,
    now: Long,
    selectMode: Boolean,
    checked: Boolean,
    inAutoQueue: Boolean,
    autoPosition: Int?,
    inGroup: Boolean,
    isManual: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleCheck: () -> Unit,
    onToggleAuto: () -> Unit,
    onToggleGroup: () -> Unit,
    onToggleManual: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = node.uiState(now)
    val meta = node.cardMeta(now)
    val addressText = if (node.builtin) "直连微软语音 · 需联网" else node.baseUrl
    val highlighted = if (selectMode) checked else isPrimary

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (highlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant,
        ),
        shadowElevation = if (highlighted) 2.dp else 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(
                start = 14.dp,
                end = 14.dp,
                top = 14.dp,
                bottom = if (selectMode) 10.dp else 14.dp,
            ),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                if (selectMode) {
                    NodeSelectBox(checked = checked, onClick = onToggleCheck)
                } else {
                    HealthTile(state)
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            node.label.ifBlank { node.baseUrl },
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        statusBadge?.let { text ->
                            Spacer(Modifier.width(6.dp))
                            NodeBadge(text, tone = statusTone ?: BadgeTone.OK)
                        }
                        roleBadge?.let { text ->
                            Spacer(Modifier.width(6.dp))
                            NodeBadge(text, role = true)
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        addressText,
                        style = MonoTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (!selectMode) {
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(start = 6.dp, top = 4.dp)
                            .size(18.dp),
                    )
                }
            }

            if (selectMode) {
                Spacer(Modifier.height(9.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
                Spacer(Modifier.height(9.dp))
                QueueChipRow(
                    node = node,
                    inAutoQueue = inAutoQueue,
                    autoPosition = autoPosition,
                    inGroup = inGroup,
                    isManual = isManual,
                    onToggleAuto = onToggleAuto,
                    onToggleGroup = onToggleGroup,
                    onToggleManual = onToggleManual,
                )
            }
        }
    }
}

@Composable
private fun QueueChipRow(
    node: TtsNode,
    inAutoQueue: Boolean,
    autoPosition: Int?,
    inGroup: Boolean,
    isManual: Boolean,
    onToggleAuto: () -> Unit,
    onToggleGroup: () -> Unit,
    onToggleManual: () -> Unit,
) {
    val enabled = !node.disabled
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        QueueChip(
            label = if (node.builtin) "自动兜底 · 固定最后" else "自动",
            active = !node.builtin && inAutoQueue,
            enabled = enabled && !node.builtin,
            locked = node.builtin,
            dimmed = node.disabled,
            showCheck = !node.builtin && inAutoQueue,
            badge = if (node.builtin) null else autoPosition,
            onClick = onToggleAuto,
            modifier = if (node.builtin) Modifier.wrapContentWidth() else Modifier.weight(1f),
        )
        QueueChip(
            label = "轮询池",
            active = inGroup,
            enabled = enabled,
            dimmed = node.disabled,
            showCheck = inGroup,
            onClick = onToggleGroup,
            modifier = Modifier.weight(1f),
        )
        QueueChip(
            label = "手选",
            active = isManual,
            enabled = enabled,
            dimmed = node.disabled,
            showCheck = isManual,
            onClick = onToggleManual,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun QueueChip(
    label: String,
    active: Boolean,
    enabled: Boolean,
    locked: Boolean = false,
    dimmed: Boolean = false,
    showCheck: Boolean = false,
    badge: Int? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val color = MaterialTheme.colorScheme
    val background = when {
        locked -> color.surfaceVariant
        active -> color.primary.copy(alpha = 0.12f)
        else -> color.surface
    }
    val content = when {
        locked -> color.onSurfaceVariant
        active -> color.primary
        else -> color.onSurfaceVariant
    }
    val borderColor = when {
        locked -> color.outline.copy(alpha = 0.6f)
        active -> color.primary.copy(alpha = 0.32f)
        else -> color.outlineVariant
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(30.dp).alpha(if (dimmed) 0.45f else 1f),
        shape = RoundedCornerShape(9.dp),
        color = background,
        contentColor = content,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (showCheck) {
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = content,
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (badge != null) {
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(15.dp)
                        .clip(CircleShape)
                        .background(if (active) color.primary else color.outlineVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "$badge",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                        color = if (active) color.onPrimary else color.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AddNodeButton(onClick: () -> Unit, onLongClick: () -> Unit) {
    val outline = MaterialTheme.colorScheme.outline
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .drawBehind {
                drawRoundRect(
                    color = outline,
                    style = Stroke(
                        width = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(
                            floatArrayOf(6.dp.toPx(), 4.dp.toPx()),
                        ),
                    ),
                    cornerRadius = CornerRadius(16.dp.toPx()),
                )
            }
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.Add,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            "添加节点",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun HintRow() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.Link,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "节点只保存地址与密钥；文本不会写入日志。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
