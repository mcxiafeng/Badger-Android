package top.mcxiafeng.badger.pages.person

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.mcxiafeng.badger.ui.components.DialogButtonRow
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun PersonDeleteDialog(count: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    WindowDialog(show = true, title = "删除联系人",
        summary = "确定要删除选中的 $count 个联系人吗？此操作不可撤销。", onDismissRequest = onDismiss) {
        DialogButtonRow(positiveText = "删除", onNegative = onDismiss, onPositive = onConfirm, isDestructive = true)
    }
}

@Composable
internal fun PersonContactDeleteDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    WindowDialog(show = true, title = "删除联系人",
        summary = "确定要删除「$name」吗？此操作不可撤销。", onDismissRequest = onDismiss) {
        DialogButtonRow(positiveText = "删除", onNegative = onDismiss, onPositive = onConfirm, isDestructive = true)
    }
}

@Composable
internal fun PersonSelectionFeedback(viewModel: PersonViewModel) {
    val context = LocalContext.current
    val message by viewModel.message.collectAsStateWithLifecycle()
    LaunchedEffect(message) {
        message?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.consumeMessage()
        }
    }
}
