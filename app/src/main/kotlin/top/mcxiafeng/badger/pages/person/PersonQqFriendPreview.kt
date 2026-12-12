package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.mcxiafeng.badger.data.repository.QqPreviewContact
import top.mcxiafeng.badger.ui.components.BadgerTextAction
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowBottomSheet

private const val TAG = "PersonQqFriendPreviewTester"
private const val PREVIEW_TITLE = "加 QQ 好友预览"

@Composable
internal fun PersonQqPreviewAction(viewModel: PersonViewModel, selection: PersonSelectionState, enabled: Boolean) {
    val available by viewModel.qqPreviewAvailable.collectAsStateWithLifecycle(initialValue = false)
    if (!available) return
    // 预览只属于这一次明确选择。关闭、权限变化或离开页面后不从保存状态恢复个人账号。
    var openedFor by remember(viewModel, selection, enabled) { mutableStateOf<PersonSelectionState?>(null) }
    BadgerTextAction(
        text = "预览加 QQ 好友",
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().windowInsetsPadding(
            WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
        ),
        onClick = {
            openedFor = selection.takeIf { enabled && viewModel.canPreviewQqFriends(it) }
            Log.d(TAG, "请求预览所选联系人，允许=${openedFor != null}")
        },
    )
    // 不保留退场窗口。选择或权限变化时，整棵预览树和正在读取的协程一起离开组合。
    if (!enabled || openedFor !== selection) return
    val dismiss: () -> Unit = {
        openedFor = null
        Log.d(TAG, "关闭 QQ 预览，保留联系人选择")
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { dismiss() }
    BackHandler(onBack = dismiss)
    QqPreviewSheet(viewModel, selection, dismiss)
}

@Composable
private fun QqPreviewSheet(viewModel: PersonViewModel, selection: PersonSelectionState, dismiss: () -> Unit) {
    var state by remember(viewModel, selection) { mutableStateOf<QqFriendPreviewState>(QqFriendPreviewState.Loading) }
    if (state == QqFriendPreviewState.Loading) {
        LaunchedEffect(viewModel, selection) {
            val result = viewModel.loadQqFriendPreview(selection)
            if (result == QqFriendPreviewState.Dismissed) dismiss() else state = result
        }
    }
    // 长名单也要给面板上方留出可点按的遮罩，避免关闭按钮贴到系统栏。
    val maxHeight = LocalWindowInfo.current.containerDpSize.height - BadgerSize.minimumTouchTarget
    WindowBottomSheet(show = true, modifier = Modifier.heightIn(max = maxHeight.coerceAtLeast(BadgerSize.minimumTouchTarget)),
        onDismissRequest = dismiss) {
        Column(Modifier.fillMaxWidth().semantics { paneTitle = PREVIEW_TITLE }
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
            // 标题与关闭按钮分别占位，避免大字号时居中标题盖住右侧操作。
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(PREVIEW_TITLE, Modifier.weight(1f).semantics { heading() }, style = MiuixTheme.textStyles.title4)
                IconButton(onClick = dismiss, minWidth = BadgerSize.minimumTouchTarget,
                    minHeight = BadgerSize.minimumTouchTarget) {
                    Icon(Icons.Default.Close, contentDescription = "关闭 QQ 预览")
                }
            }
            QqPreviewList(state, retry = { state = QqFriendPreviewState.Loading })
        }
    }
}

@Composable
private fun QqPreviewList(state: QqFriendPreviewState, retry: () -> Unit) {
    val announce = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(top = BadgerSpacing.scrollContentTopGap),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
        item {
            Text("仅查看本机记录，不会发送好友申请。", style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        when (state) {
            QqFriendPreviewState.Loading -> item { Text("正在读取 QQ 号…", announce) }
            QqFriendPreviewState.Failed -> item {
                Text("无法读取所选联系人的 QQ 号", announce)
                BadgerTextAction("重试", onClick = retry)
            }
            is QqFriendPreviewState.Ready -> {
                item {
                    Text("已选 ${state.contacts.size} 位联系人，${state.withNumber} 位有 QQ 号", announce,
                        style = MiuixTheme.textStyles.subtitle)
                }
                items(state.contacts, key = { it.id }) { QqPreviewRow(it) }
            }
            QqFriendPreviewState.Dismissed -> Unit
        }
    }
}

@Composable
private fun QqPreviewRow(contact: QqPreviewContact) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = BadgerSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
        if (contact.name == null) {
            Text("联系人已不存在", style = MiuixTheme.textStyles.body1)
            return@Column
        }
        Text(contact.name.ifBlank { "未命名联系人" }, style = MiuixTheme.textStyles.body1)
        val accounts = if (contact.numbers.isEmpty()) "暂无可用的 QQ 号" else "QQ 号 ${contact.numbers.joinToString("、")}"
        Text(accounts, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}
