package top.mcxiafeng.badger.pages.search

import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.nav.core.LocalNavTransitionScope
import top.mcxiafeng.badger.ui.components.BadgerSearchField
import top.mcxiafeng.badger.ui.components.BadgerTextAction
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.glass.Scaffold

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchPage(
    title: String, label: String, query: String, onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit, onCancel: () -> Unit,
    selectionHeader: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.(dismissKeyboard: () -> Unit, openResult: (() -> Unit) -> Unit) -> Unit,
) {
    var focusOnEntry by rememberSaveable { mutableStateOf(true) }
    var returningFromResult by rememberSaveable { mutableStateOf(false) }
    val cancelFocus = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = { focus.clearFocus(); keyboard?.hide(); Unit }
    val entered = searchEntryHasSettled(title)
    // 列表直接避让键盘的较大端点，不随输入法动画逐帧更改视口和组合更多行。
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        .union(WindowInsets.imeAnimationSource).union(WindowInsets.imeAnimationTarget)
    Scaffold(modifier = Modifier.fillMaxSize().semantics { paneTitle = title },
        contentWindowInsets = insets, topEffects = false) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            if (selectionHeader != null) selectionHeader() else {
                Row(Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.lg),
                    verticalAlignment = Alignment.CenterVertically) {
                    BadgerSearchField(query, onQueryChange, { onSubmit(); dismissKeyboard() }, label,
                        focusOnEntry = entered && focusOnEntry, onFocusRequested = { focusOnEntry = false },
                        modifier = Modifier.weight(1f))
                    BadgerTextAction("取消", modifier = Modifier.focusRequester(cancelFocus), onClick = {
                        dismissKeyboard()
                        Log.d("SearchPageTester", "取消全屏搜索：$title")
                        onCancel()
                    })
                    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                        if (returningFromResult) {
                            // 导航恢复时不要让排在首位的编辑框重新唤起输入法。
                            cancelFocus.requestFocus()
                            returningFromResult = false
                            Log.d("SearchPageTester", "从结果返回，保留查询且不重新唤起键盘")
                        }
                    }
                }
            }
            if (entered) content(dismissKeyboard) { navigate ->
                returningFromResult = true
                dismissKeyboard()
                navigate()
            }
        }
    }
}

/** 只看历史、最近联系人时不建立第二套结果订阅；输入过的页面保留模型以处理清空和返回。 */
@Composable
internal fun <T : ViewModel> searchResultsAfterFirstQuery(term: String, model: @Composable () -> T): T? {
    var requested by rememberSaveable { mutableStateOf(false) }
    if (!requested) {
        if (term.isEmpty()) return null
        SideEffect {
            requested = true
            Log.d("SearchPageTester", "首次查询，启用结果数据")
        }
    }
    return model()
}

/** 搜索框随页面展开，列表在到位后按可用高度首次排版；退场与详情返回保持原内容。 */
@Composable
private fun searchEntryHasSettled(title: String): Boolean {
    var entered by rememberSaveable { mutableStateOf(false) }
    val transition = LocalNavTransitionScope.current
    LaunchedEffect(transition) {
        Log.d("SearchPageTester", "打开全屏搜索：$title")
        if (!entered) {
            snapshotFlow { transition.relativeDepth == 0f && !transition.isRunning }.first { it }
            entered = true
            Log.d("SearchPageTester", "搜索入口已展开，显示结果区")
        }
    }
    return entered
}
