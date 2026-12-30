package com.pulse.tts.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun BatchBar(
    selectedCount: Int,
    allSelected: Boolean,
    showClearCooldown: Boolean,
    showExportAction: Boolean,
    onSelectAll: () -> Unit,
    onInvert: () -> Unit,
    onExit: () -> Unit,
    onTest: () -> Unit,
    onSpeed: () -> Unit,
    onClearCooldown: () -> Unit,
    onDisable: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalAppHaptics.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "已选 $selectedCount 个",
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.weight(1f))
                BarTextButton(
                    text = if (allSelected) "取消全选" else "全选",
                    onClick = onSelectAll,
                    enabled = true,
                )
                BarTextButton(text = "反选", onClick = onInvert, enabled = true)
                IconButton(onClick = {
                    haptics.tap()
                    onExit()
                }, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "退出多选",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            val enabled = selectedCount > 0
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    BarIconAction("测延迟", Icons.Rounded.Refresh, onTest, enabled, tint = MaterialTheme.colorScheme.primary)
                    BarIconAction("测速", Icons.Rounded.Speed, onSpeed, enabled, tint = MaterialTheme.colorScheme.primary)
                    BarIconAction("停用", Icons.Rounded.Pause, onDisable, enabled)
                    if (showClearCooldown) {
                        BarIconAction("解除冷却", Icons.Rounded.Schedule, onClearCooldown, enabled)
                    }
                    if (showExportAction) {
                        BarIconAction("导出", Icons.Rounded.FileDownload, onExport, enabled)
                    }
                }
                Box(
                    Modifier
                        .padding(horizontal = 6.dp)
                        .width(1.dp)
                        .height(34.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
                BarIconAction("删除", Icons.Rounded.Delete, onDelete, enabled, tint = MaterialTheme.colorScheme.error, risk = true)
            }
        }
    }
}

@Composable
private fun BarAction(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    risk: Boolean = false,
) {
    val haptics = LocalAppHaptics.current
    Surface(
        onClick = {
            if (risk) haptics.longPress() else haptics.tap()
            onClick()
        },
        modifier = modifier,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
    ) {
        Row(
            modifier = Modifier.padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun BarIconAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    enabled: Boolean,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    risk: Boolean = false,
) {
    val haptics = LocalAppHaptics.current
    val alpha = if (enabled) 1f else 0.4f
    Surface(
        onClick = {
            if (risk) haptics.longPress() else haptics.tap()
            onClick()
        },
        enabled = enabled,
        modifier = Modifier.width(58.dp),
        shape = RoundedCornerShape(11.dp),
        color = Color.Transparent,
        contentColor = tint.copy(alpha = alpha),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.height(4.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun BarTextButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean,
) {
    val haptics = LocalAppHaptics.current
    Surface(
        onClick = {
            haptics.tap()
            onClick()
        },
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.primary,
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/** 日志多选栏：只保留导出相关动作，样式与节点批量栏一致。 */
@Composable
fun LogsSelectionBar(
    selectedCount: Int,
    allSelected: Boolean,
    onSelectAll: () -> Unit,
    onInvert: () -> Unit,
    onExport: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalAppHaptics.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "已选 $selectedCount 条",
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.weight(1f))
                BarTextButton(
                    text = if (allSelected) "取消全选" else "全选",
                    onClick = onSelectAll,
                    enabled = true,
                )
                BarTextButton(text = "反选", onClick = onInvert, enabled = true)
                IconButton(onClick = {
                    haptics.tap()
                    onExit()
                }, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "退出多选",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(Modifier.size(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BarAction(
                    "导出",
                    onExport,
                    selectedCount > 0,
                    Modifier.weight(1f),
                )
            }
        }
    }
}
