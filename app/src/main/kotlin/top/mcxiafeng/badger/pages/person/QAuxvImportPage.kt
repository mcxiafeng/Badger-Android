package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import top.mcxiafeng.badger.ui.components.BadgerTextAction
import top.mcxiafeng.badger.ui.components.DialogButtonRow
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.mcxiafeng.badger.ui.glass.TopBarTitleWeight
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import java.util.UUID

@Composable
internal fun QAuxvImportPage(
    onBack: () -> Unit,
    onContact: (Long) -> Unit,
    viewModel: QAuxvImportViewModel = hiltViewModel(),
) {
    // Bind each callback to the request that launched it, even if the activity is recreated.
    var nextId by rememberSaveable { mutableStateOf(UUID.randomUUID().toString()) }
    val id = nextId
    val launcher = key(id) {
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            viewModel.acceptFile(id, uri)
            if (nextId == id) nextId = UUID.randomUUID().toString()
        }
    }
    QAuxvImportScreen(viewModel, onBack, onContact) {
        if (id == nextId && viewModel.requestFile(id)) {
            try {
                launcher.launch("*/*")
            } catch (failure: RuntimeException) {
                Log.e("QAuxvImportPageTester", "文件选择器启动失败，类型=${failure.javaClass.simpleName}")
                viewModel.acceptFile(id, null, launchFailed = true)
                nextId = UUID.randomUUID().toString()
            }
        }
    }
}

@Composable
internal fun QAuxvImportScreen(
    viewModel: QAuxvImportViewModel,
    onBack: () -> Unit,
    onContact: (Long) -> Unit,
    onPickFile: () -> Unit,
) {
    val screen = viewModel.state.collectAsStateWithLifecycle()
    val state by screen
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = state.handlesBack,
        onBackCompleted = viewModel::back,
    )
    Scaffold(topBar = {
        QAuxvImportTopBar(state, onCancel = viewModel::askDiscard) {
            if (state.handlesBack) viewModel.back() else onBack()
        }
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
            contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = BadgerSize.contentMaxWidth).fillMaxSize()) {
                key(state.draft?.source?.batchId) {
                    QAuxvImportBody(state, viewModel, onContact, onPickFile, onDone = onBack)
                }
            }
        }
        QqImportSheet(screen, viewModel)
        if (state.discarding) {
            WindowDialog(show = true, title = "取消本次导入？", summary = "本批选择、关联和归属设置将被清除。",
                onDismissRequest = viewModel::back) {
                DialogButtonRow(negativeText = "继续", positiveText = "放弃", onNegative = viewModel::back,
                    onPositive = viewModel::discard, isDestructive = true)
            }
        }
    }
}

@Composable
private fun QAuxvImportBody(
    state: QAuxvImportUiState,
    viewModel: QAuxvImportViewModel,
    onContact: (Long) -> Unit,
    onPickFile: () -> Unit,
    onDone: () -> Unit,
) {
    val selectionScroll = rememberLazyListState()
    val previewScroll = rememberLazyListState()
    when (state.stage) {
        QAuxvImportStage.File, QAuxvImportStage.Invalidated -> QqFileContent(state, onPickFile, viewModel::resume)
        QAuxvImportStage.Reading -> QqProgress("正在读取好友文件")
        QAuxvImportStage.Selection -> QqSelection(state, viewModel, selectionScroll)
        QAuxvImportStage.Preview -> QqReview(state, viewModel, previewScroll)
        QAuxvImportStage.Saving -> QqProgress("正在核对并保存联系人")
        QAuxvImportStage.Finished -> {
            val receipt = requireNotNull(state.receipt)
            QqResult(receipt, state.notice, onRestart = { viewModel.newBatch(receipt) }, onDone = onDone) { id ->
                if (viewModel.canOpen(receipt, id)) onContact(id)
            }
        }
    }
}

@Composable
private fun QAuxvImportTopBar(state: QAuxvImportUiState, onCancel: () -> Unit, onBack: () -> Unit) {
    val enabled = state.stage != QAuxvImportStage.Saving
    val canCancel = state.stage == QAuxvImportStage.Selection || state.stage == QAuxvImportStage.Preview
    val separateTitle = canCancel && useStackedQqLayout()
    TopAppBar(title = if (separateTitle) "" else state.stage.title, navigationIcon = {
        if (state.stage != QAuxvImportStage.Finished) {
            IconButton(onClick = onBack, enabled = enabled,
                modifier = Modifier.semantics(mergeDescendants = true) {
                    contentDescription = "返回"
                    role = Role.Button
                    if (!enabled) disabled()
                },
                minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null,
                    tint = if (enabled) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.disabledOnSecondaryVariant)
            }
        }
    }, actions = {
        if (canCancel) {
            BadgerTextAction("取消", onCancel, enabled = !state.checking, style = MiuixTheme.textStyles.body2)
        }
    }, bottomContent = {
        if (separateTitle) {
            Text(state.stage.title, Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.lg),
                style = MiuixTheme.textStyles.title3, fontWeight = TopBarTitleWeight, textAlign = TextAlign.Center)
        }
    })
}

@Composable
internal fun QqImportFooter(
    text: String, enabled: Boolean = true, onClick: () -> Unit, done: (() -> Unit)? = null,
) {
    HorizontalDivider()
    if (done == null) {
        TextButton(text, onClick, enabled = enabled, minHeight = BadgerSize.minimumTouchTarget,
            modifier = Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.sm),
            colors = ButtonDefaults.textButtonColorsPrimary())
    } else {
        // 结果页双按钮：开始新一批为次要操作，完成并退出导入为主要操作。
        Box(Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.sm)) {
            DialogButtonRow(negativeText = text, positiveText = "完成",
                positiveEnabled = enabled, onNegative = onClick, onPositive = done)
        }
    }
}
