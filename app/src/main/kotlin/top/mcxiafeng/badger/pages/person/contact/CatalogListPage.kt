package top.mcxiafeng.badger.pages.person.contact

import android.util.Log
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.ui.components.AlphabetIndexBar
import top.mcxiafeng.badger.ui.components.LetterIndexInteraction
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.mcxiafeng.badger.ui.glass.scrollTopFade
import top.mcxiafeng.badger.utils.CatalogEntry
import top.mcxiafeng.badger.utils.SortedCatalog
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val CATALOG_TAG = "CatalogListTester"
private val CHECK_ICON_SIZE = 20.dp
private const val CHECK_START_SCALE = 0.6f
private const val PINNED_KEY_PREFIX = "pinned_"
private const val SECTION_TITLE_KEY = "section_title"

/**
 * 目录单选列表页，形态与「添加平台 → 手动添加」一致：
 * 顶部搜索框即时过滤，下方按拼音首字母分组的列表配右侧字母索引。
 *
 * [pinned] 是固定在列表最前面的条目（例如中国的四个地区），它们不再出现在字母分组里，所以每个条目只出现一次；
 * [sectionLabel] 是字母分组列表上方的标题（例如「海外」），用来把固定条目和其余内容区分开。
 *
 * 搜索框同时是自定义输入：输入的内容不是目录里已有的名称（或别名）时，可以直接把它作为自定义值。
 * 纯字母要等按下键盘搜索键后才提供，避免输入法组字过程中的拼音被误存。
 */
@Composable
internal fun CatalogListPage(
    title: String,
    searchLabel: String,
    catalog: SortedCatalog,
    itemLabel: String,
    customLengthMessage: String,
    currentValue: String?,
    enabled: Boolean,
    onPick: (String) -> Unit,
    onBack: () -> Unit,
    header: (@Composable () -> Unit)? = null,
    pinned: List<CatalogEntry> = emptyList(),
    sectionLabel: String? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    // 搜索状态下按返回键先退出搜索，再次返回才离开页面。
    BackHandler(enabled = query.isNotEmpty()) { query = "" }
    BackHandler(onBack = onBack)
    val pick: (String) -> Unit = { value ->
        Log.d(CATALOG_TAG, "已选择目录条目，页面=$title，value=$value")
        keyboard?.hide()
        focus.clearFocus()
        onPick(value)
    }
    val term = query.trim()
    Scaffold(topBar = {
        TopAppBar(title = title, navigationIcon = { CatalogBackButton(onBack) })
    }) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = BadgerSize.contentMaxWidth).fillMaxSize()) {
                CatalogSearchField(query, { query = it; submitted = false }, label = searchLabel, onSearch = { submitted = true })
                header?.invoke()
                // 浏览列表与搜索结果之间淡入淡出；退出中的一侧保留切换前的搜索词，不会闪成空结果。
                AnimatedContent(
                    targetState = CatalogMode(term, submitted),
                    contentKey = { it.browsing },
                    modifier = Modifier.weight(1f),
                    label = "catalog mode",
                    transitionSpec = {
                        fadeIn(tween(BadgerMotion.DURATION_FAST)) togetherWith fadeOut(tween(BadgerMotion.DURATION_FAST))
                    },
                ) { mode ->
                    if (mode.browsing) {
                        CatalogIndexedList(catalog, itemLabel, currentValue, enabled, pick, pinned, sectionLabel, Modifier.fillMaxSize())
                    } else {
                        CatalogSearchResults(catalog, itemLabel, customLengthMessage, mode.term, mode.submitted, currentValue,
                            enabled, pick, pinned, sectionLabel, Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

/** 列表当前的显示方式及其搜索词；退出转场期间继续使用切换前的这一份。 */
private class CatalogMode(term: String, val submitted: Boolean) {
    val term: String = term.trim()
    val browsing: Boolean = this.term.isEmpty()
}

@Composable
private fun CatalogSearchResults(
    catalog: SortedCatalog,
    itemLabel: String,
    customLengthMessage: String,
    term: String,
    submitted: Boolean,
    currentValue: String?,
    enabled: Boolean,
    onPick: (String) -> Unit,
    pinned: List<CatalogEntry>,
    sectionLabel: String?,
    modifier: Modifier,
) {
    val results = remember(catalog, term) { catalog.search(term) }
    // 固定条目排在最前，不重复出现在字母分组的搜索结果里。
    val pinnedResults = remember(pinned, term) { pinned.filter { it.matches(term) } }
    // 搜索词可以作为自定义值，除非它已经是目录里的名称（含别名）或就是当前值。
    // 超过长度上限的搜索词不能作为自定义值。
    val custom = remember(catalog, term, submitted, currentValue) {
        customCandidate(term, submitted)?.takeUnless { it.length > MAX_CUSTOM_LENGTH || catalog.hasExact(it) || it == currentValue }
    }
    val awaitingSubmit = custom == null && results.isEmpty() && pinnedResults.isEmpty() && term != currentValue &&
        customCandidate(term, submitted = true)?.takeUnless { catalog.hasExact(it) } != null
    LazyColumn(modifier.scrollTopFade(),
        contentPadding = PaddingValues(top = BadgerSpacing.scrollContentTopGap, bottom = BadgerSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
        items(pinnedResults, key = { PINNED_KEY_PREFIX + it.label }, contentType = { "entry" }) { entry ->
            CatalogRow(entry.label, selected = entry.label == currentValue, enabled = enabled,
                modifier = platformItemMotion(), onClick = { onPick(entry.label) })
        }
        if (results.isNotEmpty()) {
            if (pinnedResults.isNotEmpty() && sectionLabel != null) {
                item(key = SECTION_TITLE_KEY, contentType = "heading") { CatalogHeading(sectionLabel) }
            }
            items(results, key = CatalogEntry::label, contentType = { "entry" }) { entry ->
                CatalogRow(entry.label, selected = entry.label == currentValue, enabled = enabled,
                    modifier = platformItemMotion(), onClick = { onPick(entry.label) })
            }
        }
        when {
            // 有匹配的条目时照常显示结果，只在什么都匹配不到时才提示长度上限。
            term.length > MAX_CUSTOM_LENGTH && results.isEmpty() && pinnedResults.isEmpty() -> item(key = "too_long") {
                CatalogMessage(customLengthMessage)
            }
            custom != null -> item(key = "create") { CatalogCreateRow(custom, enabled = enabled, onUse = { onPick(custom) }) }
            results.isEmpty() && pinnedResults.isEmpty() && term == currentValue -> item(key = "is_current") {
                CatalogMessage("「$term」就是当前选中的$itemLabel")
            }
            awaitingSubmit -> item(key = "awaiting_submit") {
                CatalogMessage("没有找到匹配的$itemLabel。按键盘上的搜索键，可以直接使用「$term」")
            }
            results.isEmpty() && pinnedResults.isEmpty() -> item(key = "empty") { CatalogMessage("没有找到匹配的$itemLabel") }
        }
    }
}

@Composable
private fun CatalogIndexedList(
    catalog: SortedCatalog,
    itemLabel: String,
    currentValue: String?,
    enabled: Boolean,
    onPick: (String) -> Unit,
    pinned: List<CatalogEntry>,
    sectionLabel: String?,
    modifier: Modifier,
) {
    val groups = remember(catalog) { catalog.sorted.groupBy(CatalogEntry::initial) }
    // 固定条目和分组标题各占列表项，字母分组从它们之后开始。
    val positions = remember(groups, pinned, sectionLabel) {
        var position = pinned.size + listOfNotNull(sectionLabel).size
        groups.mapValues { (_, entries) -> position.also { position += entries.size + 1 } }
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var jumpLetter by rememberSaveable { mutableStateOf<String?>(null) }
    val isDragging by listState.interactionSource.collectIsDraggedAsState()
    val scrolledLetter by remember(positions, listState) {
        derivedStateOf { positions.entries.lastOrNull { it.value <= listState.firstVisibleItemIndex }?.key }
    }
    LaunchedEffect(isDragging) {
        if (isDragging) {
            jumpLetter = null
            Log.d(CATALOG_TAG, "手动滚动目录列表，字母指示跟随列表")
        }
    }
    val jump: (String, LetterIndexInteraction) -> Unit = { letter, interaction ->
        jumpLetter = letter
        Log.d(CATALOG_TAG, "定位目录首字母: letter=$letter, interaction=$interaction")
        scope.launch {
            val position = positions.getValue(letter)
            if (interaction == LetterIndexInteraction.Drag) listState.scrollToItem(position)
            else listState.animateScrollToItem(position)
        }
    }
    Row(modifier) {
        // The stationary parent owns clipping; only its scrolling child is translated.
        Box(Modifier.weight(1f).clipToBounds()) {
            CatalogIndexRows(groups, listState, itemLabel, currentValue, enabled, onPick, pinned, sectionLabel)
        }
        AlphabetIndexBar(positions.keys.toList(), jumpLetter?.takeIf { it in positions } ?: scrolledLetter,
            modifier = Modifier.fillMaxHeight(), description = "${itemLabel}字母索引",
            letterDescription = { "定位到 $it 开头的$itemLabel" }, onSelectLetter = jump)
    }
}

@Composable
private fun CatalogIndexRows(
    groups: Map<String, List<CatalogEntry>>,
    listState: LazyListState,
    itemLabel: String,
    currentValue: String?,
    enabled: Boolean,
    onPick: (String) -> Unit,
    pinned: List<CatalogEntry>,
    sectionLabel: String?,
) {
    LazyColumn(Modifier.fillMaxSize().scrollTopFade(), state = listState,
        contentPadding = PaddingValues(top = BadgerSpacing.scrollContentTopGap, bottom = BadgerSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
        items(pinned, key = { PINNED_KEY_PREFIX + it.label }, contentType = { "entry" }) { entry ->
            CatalogRow(entry.label, selected = entry.label == currentValue, enabled = enabled,
                modifier = platformItemMotion(), onClick = { onPick(entry.label) })
        }
        if (sectionLabel != null) item(key = SECTION_TITLE_KEY, contentType = "heading") { CatalogHeading(sectionLabel) }
        groups.forEach { (initial, entries) ->
            item(key = "heading_$initial", contentType = "heading") { CatalogHeading(initial) }
            items(entries, key = { it.label }, contentType = { "entry" }) { entry ->
                CatalogRow(entry.label, selected = entry.label == currentValue, enabled = enabled,
                    modifier = platformItemMotion(), onClick = { onPick(entry.label) })
            }
        }
    }
}

@Composable
private fun CatalogHeading(text: String) {
    PlatformSectionTitle(text, Modifier.padding(start = BadgerSpacing.lg, top = BadgerSpacing.md))
}

/**
 * 单选行：当前值带对勾和「已选中」语义，读屏按单选按钮朗读。
 * 选中与取消时标题颜色平滑过渡，对勾以缩放淡入的方式出现，让「刚才点的那一条」容易被注意到。
 */
@Composable
private fun CatalogRow(name: String, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val titleColor by animateColorAsState(
        if (selected) colors.primary else colors.onBackground,
        animationSpec = tween(BadgerMotion.DURATION_FAST), label = "catalog row title",
    )
    BasicComponent(
        modifier = modifier.semantics { this.selected = selected },
        title = name,
        titleColor = BasicComponentDefaults.titleColor(color = titleColor),
        onClick = onClick,
        onClickLabel = "选择",
        role = Role.RadioButton,
        enabled = enabled,
        endActions = {
            AnimatedVisibility(
                visible = selected,
                enter = fadeIn(tween(BadgerMotion.DURATION_FAST)) +
                    scaleIn(tween(BadgerMotion.DURATION_FAST), initialScale = CHECK_START_SCALE),
                exit = fadeOut(tween(BadgerMotion.DURATION_FAST)),
            ) {
                Icon(Icons.Default.Check, contentDescription = null, tint = colors.primary,
                    modifier = Modifier.size(CHECK_ICON_SIZE))
            }
        },
    )
}
