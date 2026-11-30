package top.mcxiafeng.badger.ui.components

import androidx.compose.runtime.Composable
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun TextEditingWindowDialog(
    show: Boolean,
    title: String,
    summary: String? = null,
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    WindowDialog(show = show, title = title, summary = summary, onDismissRequest = onDismissRequest) {
        ProvideTextEditingToolbar(content = content)
    }
}
