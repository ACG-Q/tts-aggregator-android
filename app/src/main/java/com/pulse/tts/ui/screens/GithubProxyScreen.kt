package com.pulse.tts.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pulse.tts.data.BUILT_IN_GITHUB_PROXIES
import com.pulse.tts.data.MAX_GITHUB_PROXIES
import com.pulse.tts.data.ProxyProbe
import com.pulse.tts.data.hostOf
import com.pulse.tts.data.normalizeGithubProxy
import com.pulse.tts.ui.appViewModel
import com.pulse.tts.ui.components.AppTextField
import com.pulse.tts.ui.components.PulseSubHeader
import com.pulse.tts.ui.components.SettingConfirmSheet
import com.pulse.tts.ui.components.SettingDivider
import com.pulse.tts.ui.components.SettingPickerSheet
import com.pulse.tts.ui.components.SettingRowLayout
import com.pulse.tts.ui.components.SettingSection
import com.pulse.tts.ui.components.SettingSheetOption
import com.pulse.tts.viewmodel.GithubProxyViewModel

/**
 * GitHub 加速地址管理：有序多地址、内置源快捷添加、手动测速。
 *
 * 测速结果不落盘，离开页面即丢弃；顺序由用户手动控制，失败不自动拉黑。
 */
@Composable
fun GithubProxyScreen(
    onBack: () -> Unit,
    onToast: (String) -> Unit,
) {
    val vm: GithubProxyViewModel = appViewModel {
        GithubProxyViewModel(it.updateClient, it.settings, it.networkMonitor)
    }
    val appSettings by vm.appSettings.collectAsState()
    val probes by vm.probes.collectAsState()
    val testing by vm.testing.collectAsState()
    val proxies = appSettings.githubProxies

    var draft by remember { mutableStateOf("") }
    var draftError by remember { mutableStateOf<String?>(null) }
    var actionTarget by remember { mutableStateOf<String?>(null) }
    var showClear by remember { mutableStateOf(false) }

    fun submit(raw: String) {
        when (vm.add(raw)) {
            GithubProxyViewModel.AddResult.ADDED -> {
                draft = ""
                draftError = null
            }
            GithubProxyViewModel.AddResult.INVALID ->
                draftError = "地址必须以 http:// 或 https:// 开头"
            GithubProxyViewModel.AddResult.DUPLICATE ->
                draftError = "这个地址已经在列表里"
            GithubProxyViewModel.AddResult.FULL ->
                draftError = "最多添加 $MAX_GITHUB_PROXIES 个地址"
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            PulseSubHeader(
                title = "GitHub 加速",
                subtitle = "按顺序尝试，失败自动换下一个",
                onBack = onBack,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.Top,
        ) {
            Text(
                "启用后先走加速地址，全部失败再直连。Release 列表（全部版本渠道）优先直连，" +
                    "因为多数加速源不代理 api.github.com。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp),
            )

            SettingSection("已添加") {
                if (proxies.isEmpty()) {
                    SettingRowLayout(
                        icon = Icons.Rounded.Cloud,
                        title = "当前仅直连",
                        subtitle = "从下方快捷添加或输入自定义地址",
                        onClick = null,
                    )
                } else {
                    proxies.forEachIndexed { index, url ->
                        if (index > 0) SettingDivider()
                        SettingRowLayout(
                            icon = Icons.Rounded.Cloud,
                            title = hostOf(url) ?: url,
                            subtitle = url.removeSuffix("/"),
                            onClick = { actionTarget = url },
                            trailing = { ProbeBadge(probes[url]) },
                        )
                    }
                    SettingDivider()
                    SettingRowLayout(
                        icon = Icons.Rounded.Cloud,
                        title = if (testing) "正在测速…" else "测速全部",
                        subtitle = if (testing) "请稍候" else "请求清单文件，能下载才代表可用",
                        onClick = { vm.testAll()?.let(onToast) },
                    )
                    SettingDivider()
                    SettingRowLayout(
                        icon = Icons.Rounded.DeleteSweep,
                        title = "清空列表",
                        subtitle = "改为仅直连",
                        tint = MaterialTheme.colorScheme.error,
                        onClick = { showClear = true },
                    )
                }
            }

            SettingSection("快捷添加") {
                BUILT_IN_GITHUB_PROXIES.forEachIndexed { index, source ->
                    if (index > 0) SettingDivider()
                    val added = proxies.any { normalizeGithubProxy(source.url) == it }
                    SettingRowLayout(
                        icon = Icons.Rounded.Cloud,
                        title = hostOf(source.url) ?: source.url,
                        subtitle = source.note,
                        onClick = null,
                        trailing = {
                            TextButton(
                                onClick = { submit(source.url) },
                                enabled = !added && proxies.size < MAX_GITHUB_PROXIES,
                            ) {
                                Text(if (added) "已添加" else "添加")
                            }
                        },
                    )
                }
            }

            SettingSection("自定义添加") {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    AppTextField(
                        value = draft,
                        onValueChange = {
                            draft = it
                            draftError = null
                        },
                        placeholder = "https://example.com/",
                        isError = draftError != null,
                    )
                    draftError?.let { error ->
                        Text(
                            error,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            onClick = { submit(draft) },
                            enabled = draft.isNotBlank() && proxies.size < MAX_GITHUB_PROXIES,
                        ) { Text("添加") }
                    }
                }
            }

            Text(
                "第三方服务，不保证长期可用；下载的安装包会校验 SHA-256。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 14.dp),
            )
        }
    }

    val target = actionTarget
    if (target != null) {
        val index = proxies.indexOf(target)
        SettingPickerSheet(
            title = hostOf(target) ?: target,
            description = target.removeSuffix("/"),
            options = listOf(
                SettingSheetOption(id = "up", label = "上移", description = "优先尝试"),
                SettingSheetOption(id = "down", label = "下移", description = "降低优先级"),
                SettingSheetOption(id = "probe", label = "测速此项"),
                SettingSheetOption(id = "delete", label = "删除", description = "只删除这一条"),
            ),
            onSelect = { id ->
                actionTarget = null
                when (id) {
                    "up" -> if (index > 0) vm.move(target, -1)
                    "down" -> if (index < proxies.lastIndex) vm.move(target, 1)
                    "probe" -> vm.testOne(target)
                    "delete" -> vm.remove(target)
                }
            },
            onDismiss = { actionTarget = null },
        )
    }

    if (showClear) {
        SettingConfirmSheet(
            title = "清空加速地址？",
            message = "将删除全部 ${proxies.size} 个地址，改为仅直连。",
            note = "之后可以重新添加。",
            confirmLabel = "清空",
            destructive = true,
            onDismiss = { showClear = false },
            onConfirm = {
                vm.clear()
                showClear = false
            },
        )
    }
}

@Composable
private fun ProbeBadge(probe: ProxyProbe?) {
    val (text, color) = when (probe) {
        null -> "未测试" to MaterialTheme.colorScheme.outline
        ProxyProbe.Testing -> "测试中…" to MaterialTheme.colorScheme.onSurfaceVariant
        is ProxyProbe.Ok -> "${probe.ms} ms" to MaterialTheme.colorScheme.primary
        is ProxyProbe.Failed -> probe.reason to MaterialTheme.colorScheme.error
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        maxLines = 1,
        modifier = Modifier.padding(start = 8.dp),
    )
}
