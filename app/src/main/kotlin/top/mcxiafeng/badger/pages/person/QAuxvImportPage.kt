package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import top.mcxiafeng.badger.data.QAuxvConflictAction
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton

@Composable
internal fun QAuxvImportPage(onBack: () -> Unit, viewModel: QAuxvImportViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent(), viewModel::acceptFile)
    QAuxvImportScreen(
        state = state,
        onBack = {
            when (state.stage) {
                QAuxvImportStage.Conflicts -> viewModel.backToSelection()
                QAuxvImportStage.Importing -> Unit
                else -> { viewModel.cancelReading(); onBack() }
            }
        },
        onPickFile = { if (viewModel.requestFile()) launcher.launch("*/*") },
        onToggle = viewModel::toggle,
        onToggleAll = viewModel::toggleAll,
        onContinue = viewModel::continueImport,
        onChooseAction = viewModel::chooseAction,
        onConfirm = viewModel::confirmImport,
    )
}

@Composable
internal fun QAuxvImportScreen(
    state: QAuxvImportUiState,
    onBack: () -> Unit,
    onPickFile: () -> Unit,
    onToggle: (Long) -> Unit,
    onToggleAll: () -> Unit,
    onContinue: () -> Unit,
    onChooseAction: (Long?, QAuxvConflictAction) -> Unit,
    onConfirm: () -> Unit,
) {
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = state.stage == QAuxvImportStage.Conflicts || state.busy,
        onBackCompleted = {
            Log.d("QAuxvImportPageTester", "Back requested at stage=${state.stage}")
            if (state.stage != QAuxvImportStage.Importing) onBack()
        },
    )
    Scaffold(topBar = { QAuxvImportTopBar(state, onBack) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (state.stage) {
                QAuxvImportStage.Selection, QAuxvImportStage.Conflicts ->
                    QAuxvReviewContent(state, onToggle, onToggleAll, onContinue, onChooseAction, onConfirm)
                QAuxvImportStage.Reading, QAuxvImportStage.Importing -> QAuxvImportProgressContent(state)
                else -> QAuxvImportStatusContent(state, onPickFile, onBack)
            }
        }
    }
}

@Composable
private fun QAuxvImportTopBar(state: QAuxvImportUiState, onBack: () -> Unit) {
    val enabled = state.stage != QAuxvImportStage.Importing
    TopAppBar(title = state.pageTitle(), navigationIcon = {
        IconButton(onClick = {
            Log.d("QAuxvImportPageTester", "Toolbar back at stage=${state.stage}")
            onBack()
        }, enabled = enabled,
            modifier = Modifier.semantics(mergeDescendants = true) {
                contentDescription = "返回"
                role = Role.Button
                if (!enabled) disabled()
            },
            minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, null,
                tint = if (enabled) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.disabledOnSecondaryVariant)
        }
    })
}

private fun QAuxvImportUiState.pageTitle(): String = when (stage) {
    QAuxvImportStage.Selection -> "选择好友"
    QAuxvImportStage.Conflicts -> "处理重复 QQ"
    QAuxvImportStage.Importing -> "正在导入"
    else -> "导入 QQ 好友"
}
