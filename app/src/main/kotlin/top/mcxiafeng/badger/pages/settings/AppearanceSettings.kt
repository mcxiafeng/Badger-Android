package top.mcxiafeng.badger.pages.settings

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import top.mcxiafeng.badger.ui.components.BadgerColorHexState
import top.mcxiafeng.badger.ui.components.BadgerColorPicker
import top.mcxiafeng.badger.ui.components.DialogButtonRow
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

private const val TAG = "AppearanceSettingsTester"

/** 纯 UI：外观状态与写入回调由宿主 ViewModel 提供；深浅模式由「我的」页顶栏按钮切换。 */
@Composable
internal fun AppearanceSettings(
    state: AppearanceUiState,
    onAccentChange: (Long) -> Unit,
) {
    var showAccentDialog by rememberSaveable { mutableStateOf(false) }
    Card(insideMargin = PaddingValues()) {
        ArrowPreference(title = "强调色", startAction = { AppearanceIcon(Icons.Filled.ColorLens) }, onClick = {
            Log.d(TAG, "打开强调色选项")
            showAccentDialog = true
        })
        state.errorMessage?.let { message ->
            Text(
                text = message,
                modifier = Modifier.padding(BadgerSpacing.md),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
            )
        }
    }
    if (showAccentDialog) {
        AppearanceAccentDialog(state.appearance.accent, onAccentChange) {
            Log.d(TAG, "关闭强调色选项")
            showAccentDialog = false
        }
    }
}

@Composable
private fun AppearanceAccentDialog(
    current: Long,
    onAccentChange: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(Unit) {
        Log.d(TAG, "外观选项：强调色")
    }
    val draft = remember { BadgerColorHexState(Color(current)) }
    WindowDialog(show = true, title = "强调色", onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
            BadgerColorPicker(state = draft)
            DialogButtonRow(
                negativeText = "取消",
                positiveText = "确定",
                positiveEnabled = draft.isValid,
                onNegative = onDismiss,
                onPositive = {
                    Log.d(TAG, "确认强调色：${draft.color.toArgbLong()}")
                    onAccentChange(draft.color.toArgbLong())
                    onDismiss()
                },
            )
        }
    }
}

@Composable
private fun AppearanceIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.padding(end = BadgerSpacing.md),
        tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
    )
}