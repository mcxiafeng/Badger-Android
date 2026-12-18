package top.mcxiafeng.badger.pages.person.contact

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.data.repository.RegionNode
import top.mcxiafeng.badger.data.repository.RegionRow
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.mcxiafeng.badger.ui.glass.scrollTopFade
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BreadcrumbBar
import top.yukonga.miuix.kmp.basic.BreadcrumbItem
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.preference.ArrowPreference

private const val DISTRICT_TAG = "DistrictPickerTester"
private const val PATH_SEPARATOR = " / "
private const val SEARCH_LABEL = "搜索行政区划"
private const val PAGE_TITLE = "选择省 / 市 / 州"
private const val CONFIRM_DESCRIPTION = "选择这一地区"
private const val LEAF_MESSAGE = "已是最后一级"
private const val NO_RESULT_MESSAGE = "没有找到匹配的行政区划"
private const val LOADING_DESCRIPTION = "正在加载行政区划"
private val LOADING_INDICATOR_SIZE = 32.dp

/**
 * 按行政区划逐级选择地区，是编辑地区页下面的一层页面，全部使用现有的 Miuix 组件。
 *
 * 搜索框下方是 Miuix 面包屑导航显示的当前路径：点前面的任一级可以退回那一级，最后一级高亮显示当前选中的地区。
 * 列表里的条目带进入指示，点一下进入并选中它；没有下级的条目点一下即选中。
 * 搜索会查找这个国家之下所有已获取的区划，结果显示完整路径，用来区分同名的地方。
 * 右上角的对勾把当前选中的地区交回编辑页，返回箭头放弃这次选择。
 */
@Composable
internal fun DistrictPickerPage(
    state: RegionPickerState,
    onQueryChange: (String) -> Unit,
    onPick: (RegionRow) -> Unit,
    onBackTo: (Int) -> Unit,
    onPickResult: (List<RegionNode>) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onConfirm: () -> Unit,
) {
    // 搜索状态下按返回键先退出搜索，再次返回才离开页面。
    BackHandler(enabled = state.query.isNotEmpty()) { onQueryChange("") }
    BackHandler(onBack = onBack)
    Scaffold(topBar = {
        TopAppBar(title = PAGE_TITLE, navigationIcon = { CatalogBackButton(onBack) }, actions = {
            ConfirmCheckAction(enabled = state.selection != null, description = CONFIRM_DESCRIPTION, onClick = onConfirm)
        })
    }) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = BadgerSize.contentMaxWidth).fillMaxSize()) {
                CatalogSearchField(state.query, onQueryChange, label = SEARCH_LABEL, onSearch = {})
                AnimatedContent(
                    targetState = state.query.isBlank(),
                    modifier = Modifier.weight(1f),
                    label = "district picker mode",
                    transitionSpec = {
                        fadeIn(tween(BadgerMotion.DURATION_FAST)) togetherWith fadeOut(tween(BadgerMotion.DURATION_FAST))
                    },
                ) { browsing ->
                    if (browsing) {
                        DistrictBrowseList(state, onPick, onBackTo, onRetry, Modifier.fillMaxSize())
                    } else {
                        DistrictSearchResults(state.results, onPickResult, Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

@Composable
private fun DistrictBrowseList(
    state: RegionPickerState,
    onPick: (RegionRow) -> Unit,
    onBackTo: (Int) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier,
) {
    Column(modifier) {
        if (state.path.isNotEmpty()) RegionPathBar(state.path, enabled = !state.loading, onBackTo = onBackTo)
        val listModifier = Modifier.fillMaxWidth().weight(1f)
        if (state.path.isEmpty()) {
            // 还没有定位到国家：整块区域只显示加载或出错。
            val error = state.errorMsg
            if (state.loading) LoadingIndicator(listModifier) else MessageWithRetry(listModifier, error.orEmpty(), onRetry)
            return
        }
        DistrictRows(state, onPick, onRetry, listModifier)
    }
}

/** 当前路径用 Miuix 的面包屑导航：胶囊样式的各级名称，放不下时横向滚动并停在当前这一级。 */
@Composable
private fun RegionPathBar(path: List<RegionNode>, enabled: Boolean, onBackTo: (Int) -> Unit) {
    BreadcrumbBar(
        items = path.map { BreadcrumbItem(path = it.name) },
        onItemClick = onBackTo,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun DistrictRows(state: RegionPickerState, onPick: (RegionRow) -> Unit, onRetry: () -> Unit, modifier: Modifier) {
    LazyColumn(modifier.scrollTopFade(),
        contentPadding = PaddingValues(top = BadgerSpacing.scrollContentTopGap, bottom = BadgerSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
        state.errorMsg?.let { message ->
            item(key = "error", contentType = "message") { MessageWithRetry(Modifier.fillMaxWidth(), message, onRetry) }
        }
        when {
            state.loading -> item(key = "loading", contentType = "message") { LoadingIndicator(Modifier.fillMaxWidth()) }
            state.rows.isEmpty() -> item(key = "leaf", contentType = "message") { CatalogMessage(LEAF_MESSAGE, Modifier.padding(BadgerSpacing.lg)) }
            else -> items(state.rows, key = { it.node.key }, contentType = { "row" }) { row ->
                DistrictRow(row, onClick = { onPick(row) })
            }
        }
    }
}

/** 还有下级（或下级尚未获取）的条目用 Miuix 的箭头行；已确认没有下级的条目点一下即选中。 */
@Composable
private fun DistrictRow(row: RegionRow, onClick: () -> Unit) {
    val log = { Log.d(DISTRICT_TAG, "选择行政区划，名称=${row.node.name}") }
    if (row.hasChildren == false) {
        BasicComponent(title = row.node.name, onClick = { log(); onClick() }, onClickLabel = "选择", role = Role.Button)
    } else {
        ArrowPreference(title = row.node.name, onClick = { log(); onClick() })
    }
}

@Composable
private fun DistrictSearchResults(results: List<List<RegionNode>>, onPickResult: (List<RegionNode>) -> Unit, modifier: Modifier) {
    LazyColumn(modifier.scrollTopFade(),
        contentPadding = PaddingValues(top = BadgerSpacing.scrollContentTopGap, bottom = BadgerSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
        if (results.isEmpty()) {
            item(key = "empty", contentType = "message") { CatalogMessage(NO_RESULT_MESSAGE, Modifier.padding(BadgerSpacing.lg)) }
        } else {
            items(results, key = { it.last().key }, contentType = { "result" }) { path ->
                BasicComponent(
                    title = path.last().name,
                    summary = path.dropLast(1).joinToString(PATH_SEPARATOR, transform = RegionNode::name).ifEmpty { null },
                    onClick = {
                        Log.d(DISTRICT_TAG, "选择搜索结果，名称=${path.last().name}")
                        onPickResult(path)
                    },
                    onClickLabel = "选择",
                    role = Role.Button,
                )
            }
        }
    }
}

@Composable
private fun LoadingIndicator(modifier: Modifier) {
    Box(
        modifier = modifier.fillMaxWidth().padding(BadgerSpacing.lg)
            .semantics { contentDescription = LOADING_DESCRIPTION; liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(LOADING_INDICATOR_SIZE))
    }
}

@Composable
private fun MessageWithRetry(modifier: Modifier, message: String, onRetry: () -> Unit) {
    Column(modifier.padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.sm), verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        CatalogMessage(message)
        if (message.isNotEmpty()) EditorAction("重试", onClick = onRetry)
    }
}
