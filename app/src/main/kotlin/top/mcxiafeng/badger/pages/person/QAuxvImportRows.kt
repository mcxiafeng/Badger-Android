package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import coil3.compose.AsyncImage
import top.mcxiafeng.badger.data.QAuxvConflictAction
import top.mcxiafeng.badger.data.QAuxvFriendEntry
import top.mcxiafeng.badger.ui.components.ContactAvatar
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.DropdownDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.popup.WindowDropdownPopup
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal const val IMPORT_LARGE_FONT_SCALE = 1.3f
private const val FRIEND_AVATAR_SIZE = 48
private const val MUTUAL_FRIEND_STATUS = 4
private val NarrowFriendRowWidth = 360.dp
internal val ImportActions = listOf(QAuxvConflictAction.Skip, QAuxvConflictAction.Replace, QAuxvConflictAction.InsertAnyway)

@Composable
internal fun QAuxvFriendAvatar(entry: QAuxvFriendEntry, avatarUrl: String?) {
    var failed by remember(avatarUrl) { mutableStateOf(false) }
    Box {
        ContactAvatar(name = entry.displayName, size = FRIEND_AVATAR_SIZE)
        if (avatarUrl != null && !failed) AsyncImage(
            model = avatarUrl, contentDescription = null,
            modifier = Modifier.size(BadgerSize.minimumTouchTarget).clip(CircleShape),
            contentScale = ContentScale.Crop,
            onError = {
                failed = true
                Log.d("QAuxvImportRowsTester", "Preview avatar unavailable; using name fallback")
            },
        )
    }
}

@Composable
internal fun QAuxvSelectionRow(
    entry: QAuxvFriendEntry, avatarUrl: String?, checked: Boolean, existing: Boolean, onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md),
    ) {
        QAuxvFriendAvatar(entry, avatarUrl)
        QAuxvFriendIdentity(entry, existing, Modifier.weight(1f))
        Checkbox(state = if (checked) ToggleableState.On else ToggleableState.Off, onClick = null)
    }
}

@Composable
internal fun QAuxvConflictRow(
    entry: QAuxvFriendEntry, avatarUrl: String?, action: QAuxvConflictAction,
    canReplace: Boolean,
    onChoose: (QAuxvConflictAction) -> Unit,
) {
    val largeText = LocalDensity.current.fontScale > IMPORT_LARGE_FONT_SCALE ||
        LocalWindowInfo.current.containerDpSize.width < NarrowFriendRowWidth
    Row(
        Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md),
    ) {
        QAuxvFriendAvatar(entry, avatarUrl)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
            QAuxvFriendIdentity(entry, false)
            if (largeText) QAuxvActionPicker(action, "处理 QQ ${entry.uin}", canReplace = canReplace, onChoose = onChoose)
        }
        if (!largeText) QAuxvActionPicker(action, "处理 QQ ${entry.uin}", canReplace = canReplace, onChoose = onChoose)
    }
}

@Composable
private fun QAuxvFriendIdentity(entry: QAuxvFriendEntry, existing: Boolean, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
        Text(entry.displayName, style = MiuixTheme.textStyles.body1)
        Text("QQ ${entry.uin}${if (existing) " · 已存在" else ""}${if (entry.status != MUTUAL_FRIEND_STATUS) " · ${entry.statusLabel}" else ""}", style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
internal fun QAuxvActionPicker(
    action: QAuxvConflictAction?,
    description: String,
    label: String = action?.label() ?: "批量设置",
    canReplace: Boolean = true,
    onChoose: (QAuxvConflictAction) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val onChooseState = rememberUpdatedState(onChoose)
    val entry = remember(action, canReplace) {
        DropdownEntry(ImportActions.map { candidate ->
            DropdownItem(text = candidate.label(), selected = candidate == action,
                enabled = canReplace || candidate != QAuxvConflictAction.Replace,
                summary = if (!canReplace && candidate == QAuxvConflictAction.Replace) "本人名片不支持替换，可逐项处理其他好友" else candidate.explanation(),
                icon = { modifier -> Icon(candidate.icon(), null, modifier) },
                onClick = { onChooseState.value(candidate) })
        })
    }
    Box {
        Button(
            onClick = { expanded = true },
            modifier = Modifier.heightIn(min = BadgerSize.minimumTouchTarget).semantics {
                contentDescription = description
                stateDescription = action?.label() ?: "逐项设置"
            },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
                Text(label, style = MiuixTheme.textStyles.body2)
                Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(BadgerRadius.icon))
            }
        }
        WindowDropdownPopup(entry, expanded, onDismiss = { expanded = false }, maxHeight = null,
            dropdownColors = DropdownDefaults.dropdownColors())
    }
}

internal fun QAuxvConflictAction.label(): String = when (this) {
    QAuxvConflictAction.Skip -> "跳过"
    QAuxvConflictAction.Replace -> "替换"
    QAuxvConflictAction.InsertAnyway -> "仍新增"
}

internal fun QAuxvConflictAction.explanation(): String = when (this) {
    QAuxvConflictAction.Skip -> "保留已有联系人，不导入此条"
    QAuxvConflictAction.Replace -> "更新名称和 QQ 信息；头像获取成功后更新"
    QAuxvConflictAction.InsertAnyway -> "保留已有联系人，另建一位联系人"
}

internal fun QAuxvConflictAction.icon(): ImageVector = when (this) {
    QAuxvConflictAction.Skip -> Icons.Default.Remove
    QAuxvConflictAction.Replace -> Icons.Default.SwapHoriz
    QAuxvConflictAction.InsertAnyway -> Icons.Default.Add
}
