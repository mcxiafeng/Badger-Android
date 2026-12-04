package top.mcxiafeng.badger.pages.person

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import top.mcxiafeng.badger.data.QAuxvConflictAction
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val PROGRESS_AVATAR_COUNT = 3
private val ImportStatusSymbolSize = 80.dp
private val EmptyGraphicMinHeight = 320.dp

@Composable
internal fun QAuxvImportCounts(inserted: Int, replaced: Int, skipped: Int, failed: Int = 0) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
        QAuxvCount(inserted, "新增", QAuxvConflictAction.InsertAnyway.icon())
        QAuxvCount(replaced, "替换", QAuxvConflictAction.Replace.icon())
        QAuxvCount(skipped, "跳过", QAuxvConflictAction.Skip.icon())
        if (failed > 0) QAuxvCount(failed, "失败", Icons.Outlined.ErrorOutline)
    }
}

@Composable
private fun QAuxvCount(count: Int, label: String, icon: ImageVector) {
    Column(Modifier.padding(horizontal = BadgerSpacing.md).semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
            Icon(icon, null, Modifier.size(BadgerRadius.icon), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Text(count.toString(), style = MiuixTheme.textStyles.title3)
        }
        Text(label, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
internal fun QAuxvImportProgressContent(state: QAuxvImportUiState) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(BadgerSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Row(horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md),
            modifier = Modifier.padding(bottom = BadgerSpacing.xl)) {
            if (state.stage == QAuxvImportStage.Reading) CircularProgressIndicator()
            else state.selectedEntries.filter { state.actions[it.uin] != QAuxvConflictAction.Skip }.take(PROGRESS_AVATAR_COUNT).forEach {
                QAuxvFriendAvatar(it, state.avatarUrls[it.uin])
            }
        }
        Text(if (state.stage == QAuxvImportStage.Reading) "正在读取好友文件" else state.progress?.displayLabel() ?: "准备导入",
            style = MiuixTheme.textStyles.title3, textAlign = TextAlign.Center)
        val progress = state.progress
        if (progress != null && progress.total > 0) {
            LinearProgressIndicator(progress = { progress.current.toFloat() / progress.total },
                modifier = Modifier.padding(top = BadgerSpacing.xl))
            Text("已处理 ${progress.current} / ${progress.total}",
                modifier = Modifier.padding(top = BadgerSpacing.md), style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        } else if (state.stage == QAuxvImportStage.Importing) {
            LinearProgressIndicator(modifier = Modifier.padding(top = BadgerSpacing.xl))
        }
    }
}

@Composable
internal fun QAuxvImportStatusContent(state: QAuxvImportUiState, onPickFile: () -> Unit, onDone: () -> Unit) {
    if (state.stage == QAuxvImportStage.Empty) {
        QAuxvEmptyContent(onPickFile)
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(BadgerSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        QAuxvStatusSymbol(state.statusIcon(), state.stage == QAuxvImportStage.WriteError ||
            state.stage == QAuxvImportStage.ReadError || (state.result?.failed ?: 0) > 0)
        Text(state.statusTitle(), style = MiuixTheme.textStyles.title3, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = BadgerSpacing.xl).semantics { liveRegion = LiveRegionMode.Polite })
        if (state.stage == QAuxvImportStage.Finished) {
            val result = requireNotNull(state.result)
            Box(Modifier.padding(vertical = BadgerSpacing.xl)) {
                QAuxvImportCounts(result.inserted, result.replaced, result.skipped, result.failed)
            }
            if (result.failed > 0) QAuxvStatusSummary("${result.failed} 条处理失败，可能已保存部分内容，请返回联系人核对。")
        } else QAuxvStatusSummary(state.statusSummary())
        val done = state.stage == QAuxvImportStage.Finished || state.stage == QAuxvImportStage.WriteError
        TextButton(
            text = if (done) "返回联系人" else if (state.stage == QAuxvImportStage.File) "选择文件" else "重新选择文件",
            onClick = if (done) onDone else onPickFile,
            modifier = Modifier.fillMaxWidth().padding(top = BadgerSpacing.xl),
            colors = ButtonDefaults.textButtonColorsPrimary(),
        )
    }
}

@Composable
private fun QAuxvEmptyContent(onPickFile: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(BadgerSpacing.lg)) {
        val showGraphic = maxHeight >= EmptyGraphicMinHeight &&
            LocalDensity.current.fontScale <= IMPORT_LARGE_FONT_SCALE
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                if (showGraphic) {
                    QAuxvStatusSymbol(Icons.Outlined.PeopleOutline, false)
                }
                Text("未找到好友", style = MiuixTheme.textStyles.title3, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = BadgerSpacing.md))
                if (showGraphic) QAuxvStatusSummary("文件中没有可导入的 QQ 好友")
            }
            TextButton(text = "重新选择文件", onClick = onPickFile, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

@Composable
private fun QAuxvStatusSymbol(icon: ImageVector, error: Boolean) {
    Box(Modifier.size(ImportStatusSymbolSize)
        .background(MiuixTheme.colorScheme.surfaceContainer, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(BadgerSize.minimumTouchTarget),
            tint = if (error) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary)
    }
}

@Composable
private fun QAuxvStatusSummary(text: String) {
    Text(text, Modifier.padding(top = BadgerSpacing.md), style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary, textAlign = TextAlign.Center)
}

private fun QAuxvImportUiState.statusIcon(): ImageVector = when (stage) {
    QAuxvImportStage.Finished -> if ((result?.failed ?: 0) > 0) Icons.Outlined.ErrorOutline else Icons.Outlined.CheckCircle
    QAuxvImportStage.ReadError, QAuxvImportStage.WriteError -> Icons.Outlined.ErrorOutline
    QAuxvImportStage.Empty -> Icons.Outlined.PeopleOutline
    else -> Icons.Outlined.FolderOpen
}

private fun QAuxvImportUiState.statusTitle(): String = when (stage) {
    QAuxvImportStage.Finished -> when {
        (result?.failed ?: 0) > 0 && result?.inserted == 0 && result.replaced == 0 -> "导入未完成"
        (result?.failed ?: 0) > 0 -> "部分条目处理失败"
        result?.inserted == 0 && result.replaced == 0 -> "已跳过所选好友"
        else -> "导入完成"
    }
    QAuxvImportStage.Empty -> "未找到好友"
    QAuxvImportStage.ReadError -> "无法准备导入"
    QAuxvImportStage.WriteError -> "导入未正常完成"
    else -> "选择好友文件"
}

private fun QAuxvImportUiState.statusSummary(): String = when (stage) {
    QAuxvImportStage.Empty -> "文件中没有可导入的 QQ 好友"
    QAuxvImportStage.ReadError -> "尚未写入联系人，请重新选择文件或稍后再试。"
    QAuxvImportStage.WriteError -> "可能已保存部分内容，请返回联系人核对后再操作。"
    else -> "支持 QAuxiliary 导出的 JSON、CSV 文件"
}
