package top.mcxiafeng.badger.pages.person

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import top.mcxiafeng.badger.R
import top.mcxiafeng.badger.data.QqImportAction
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqImportReceipt
import top.mcxiafeng.badger.data.QqImportResultRow
import top.mcxiafeng.badger.domain.QqEnrichmentProgress
import top.mcxiafeng.badger.ui.components.BadgerTextAction
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun QqNotice(text: String) {
    Text(text, Modifier.padding(vertical = BadgerSpacing.sm).semantics { liveRegion = LiveRegionMode.Polite },
        color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.body2)
}

@Composable
internal fun QqProgress(text: String) {
    Column(Modifier.fillMaxSize().padding(BadgerSpacing.lg), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md, Alignment.CenterVertically)) {
        CircularProgressIndicator()
        Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            textAlign = TextAlign.Center, style = MiuixTheme.textStyles.title4)
    }
}

@Composable
internal fun QqFileContent(state: QAuxvImportUiState, onPickFile: () -> Unit, resume: (QqImportDraft) -> Unit) {
    val draft = state.draft
    val invalid = state.stage == QAuxvImportStage.Invalidated
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = BadgerSpacing.xl), contentAlignment = Alignment.Center) {
        val artHeight = maxHeight / 3
        Column(Modifier.widthIn(max = BadgerSize.contentMaxWidth / 2).fillMaxWidth()
            .verticalScroll(rememberScrollState()).padding(vertical = BadgerSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
            if (!invalid && artHeight >= BadgerSize.coverIconSize && state.notice == null) {
                Image(painterResource(R.drawable.qq_import_envelope), contentDescription = null,
                    modifier = Modifier.heightIn(max = artHeight))
            }
            if (state.notice != null) QqNotice(state.notice)
            if (invalid) return@Column
            if (draft == null) {
                Text("从文件导入", style = MiuixTheme.textStyles.title2)
                Text("支持 QQ 邮箱通讯录响应（TXT、JSON）、QAuxv 好友文件和带 QQ 号的 CSV、JSON 文件。",
                    style = MiuixTheme.textStyles.body2, textAlign = TextAlign.Center,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            } else {
                Text(draft.source.fileName, style = MiuixTheme.textStyles.title3, textAlign = TextAlign.Center)
                QqSummary("已选 ${draft.selectedUins.size} / ${draft.source.entries.size}")
            }
            val label = when {
                draft != null -> "继续选择好友"
                state.notice != null -> "重新选择文件"
                else -> "选择文件"
            }
            TextButton(label, { if (draft == null) onPickFile() else resume(draft) },
                Modifier.fillMaxWidth().padding(top = BadgerSpacing.md), minHeight = BadgerSize.minimumTouchTarget,
                colors = ButtonDefaults.textButtonColorsPrimary())
            if (draft != null) BadgerTextAction("重新选择文件", onPickFile)
        }
    }
}

@Composable
internal fun QqResult(
    receipt: QqImportReceipt, progress: QqEnrichmentProgress?, notice: String?,
    onRestart: () -> Unit, onContact: (Long) -> Unit,
) {
    val saved = receipt.counts.hasWrites
    QqReviewList(receipt.counts, rememberLazyListState(), action = "开始新一批导入", onAction = onRestart) {
        item(key = "result") {
            Row(Modifier.fillMaxWidth().padding(top = BadgerSpacing.lg, bottom = BadgerSpacing.sm)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                if (saved) Icon(Icons.Outlined.CheckCircle, null, tint = MiuixTheme.colorScheme.primary)
                Text(if (saved) "已存本机" else "已跳过全部好友", style = MiuixTheme.textStyles.title4)
            }
            if (notice != null || progress != null) QqEnrichmentStatus(progress, notice)
            QqSummary("处理明细", Modifier.padding(top = BadgerSpacing.sm))
        }
        itemsIndexed(receipt.rows, key = { _, item -> item.row.entry.uin }) { index, item ->
            QqPanelPart(first = index == 0, last = index == receipt.rows.lastIndex) {
                QqResultRow(item, onContact)
            }
        }
    }
}

@Composable
private fun QqEnrichmentStatus(progress: QqEnrichmentProgress?, notice: String?) {
    val terminal = notice != null || progress?.finished == true
    Text(notice ?: requireNotNull(progress).summary(), Modifier.fillMaxWidth().semantics {
        if (terminal) liveRegion = LiveRegionMode.Polite
    }, textAlign = TextAlign.Center, style = MiuixTheme.textStyles.body2,
        color = if (notice != null) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

private fun QqEnrichmentProgress.summary(): String {
    if (!cancelled && total == 0) return "没有可补全的资料"
    if (!cancelled && !finished) {
        val failures = if (failed > 0) " · 失败 $failed 位" else ""
        return "正在补全资料 $processed/$total$failures"
    }
    val unchanged = processed - updated - failed
    return buildList {
        if (cancelled) add("资料补全已停止（$processed/$total）")
        if (updated > 0) add("已补全 $updated 位")
        if (unchanged > 0) add(if (updated == 0) "$unchanged 位资料无变化" else "无变化 $unchanged 位")
        if (failed > 0) add(if (updated == 0) "$failed 位补全失败" else "失败 $failed 位")
    }.joinToString(" · ")
}

@Composable
private fun QqResultRow(item: QqImportResultRow, onContact: (Long) -> Unit) {
    val row = item.row
    val id = item.contactId?.takeIf { it > 0 && row.action != QqImportAction.SKIP }
    val target = row.target?.takeIf { id != null }
    val name = target?.name ?: row.entry.displayName
    val hint = remember(row) {
        when {
            row.skipReason != null -> row.skipReason.label()
            row.linked -> "已关联${row.entry.displayName}的 QQ"
            row.action == QqImportAction.CREATE -> row.addedNickname?.let { "QQ 昵称 · $it" } ?: "QQ ${row.entry.uin}"
            row.addedNickname != null -> "已补入 QQ 昵称"
            else -> "已更新名片夹或标签"
        }
    }
    val link = if (id != null) Modifier.clickable(role = Role.Button, onClickLabel = "查看联系人") { onContact(id) }
        else Modifier.semantics(mergeDescendants = true) {}
    Row(Modifier.fillMaxWidth().then(link).padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.md),
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm), verticalAlignment = Alignment.CenterVertically) {
        QqAvatar(name, target?.avatarPath)
        Column(Modifier.weight(1f)) {
            Text(name, style = MiuixTheme.textStyles.body1)
            QqSummary(hint)
        }
        QqActionLabel(row.action)
        if (id != null) QqChevron()
    }
}
