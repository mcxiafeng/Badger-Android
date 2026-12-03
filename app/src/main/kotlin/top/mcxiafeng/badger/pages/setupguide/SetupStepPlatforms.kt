package top.mcxiafeng.badger.pages.setupguide

import android.util.Log
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.pages.person.contact.AddEditMode
import top.mcxiafeng.badger.pages.person.contact.AddPlatformWindowDialog
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SetupStepPlatforms(
    state: SetupGuideUiState,
    onAdd: () -> Unit,
    onEdit: (SetupPlatform?) -> Unit,
    onSave: (String, PlatformEntry) -> Unit,
) {
    SetupStepContent(title = "添加社交账号", scrollable = state.platforms.isNotEmpty()) {
        if (state.platforms.isEmpty()) {
            Text(if (state.isLoaded) "还没有添加平台" else "正在读取资料…",
                style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues()) {
            state.platforms.forEach { platform ->
                ArrowPreference(title = platform.title,
                    summary = platform.entry.value?.takeIf(String::isNotBlank) ?: platform.entry.jumpLink,
                    enabled = state.canContinue,
                    onClick = { onEdit(platform) })
            }
            ArrowPreference(title = "添加平台", enabled = state.canContinue, onClick = {
                Log.d("SetupStepPlatformsTester", "打开添加平台页面")
                onAdd()
            })
        }
    }
    if (!state.isSyncing) state.editingPlatform?.let { platform ->
        AddPlatformWindowDialog(show = true, mode = AddEditMode.EDIT,
            editingEntry = platform.key to platform.entry,
            onDismiss = { onEdit(null) }, onConfirm = onSave)
    }
}
