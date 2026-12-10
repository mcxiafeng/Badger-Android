package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.AppViewModel
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.LetterCount
import top.mcxiafeng.badger.data.MY_CONTACT_ID
import top.mcxiafeng.badger.data.PersonContactRow
import top.mcxiafeng.badger.data.PersonContactSection
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.data.UserProfile
import top.mcxiafeng.badger.pages.account.AccountViewModel
import top.mcxiafeng.badger.pages.account.rememberSyncToastRefresh
import top.mcxiafeng.badger.pages.person.contact.ToolbarAction
import top.mcxiafeng.badger.ui.LocalFloatingBarBottomPadding
import top.mcxiafeng.badger.ui.LocalMainNavBarHidden
import top.mcxiafeng.badger.ui.components.SkeletonListPlaceholder
import top.mcxiafeng.badger.ui.components.WorkspacePullRefresh
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.components.BadgerFloatingActionButton
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.mcxiafeng.badger.ui.glass.GlassActionGroup
import top.mcxiafeng.badger.ui.navigation.SearchEntryButton
import top.yukonga.miuix.kmp.basic.IconButton
import top.mcxiafeng.badger.ui.glass.PageActionBar
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.SmallTopAppBar
import top.mcxiafeng.badger.ui.glass.scrollTopFade
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun PersonRoute(
    accountSync: AccountViewModel, onScan: () -> Unit, onCreateContact: () -> Unit,
    onContactClick: (Long) -> Unit, onSearch: () -> Unit, onImport: () -> Unit,
) {
    val viewModel: PersonViewModel = hiltViewModel()
    val appViewModel: AppViewModel = hiltViewModel()
    val tick by appViewModel.userProfileTick.collectAsStateWithLifecycle()
    LaunchedEffect(tick) { viewModel.refreshUserProfile() }
    PersonScreen(viewModel, onScan, onCreateContact, onContactClick, onSearch, accountSync, onImport)
}

@Composable
internal fun PersonScreen(
    viewModel: PersonViewModel, onScan: () -> Unit, onCreateContact: () -> Unit,
    onContactClick: (Long) -> Unit, onSearch: () -> Unit,
    accountSync: AccountViewModel? = null,
    onImport: (() -> Unit)? = null,
) {
    val session by viewModel.pagingSession.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val contactCount by viewModel.contactCount.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val onRefresh = if (accountSync?.canRefresh == true) rememberSyncToastRefresh(accountSync) else null
    val mainNavHidden = LocalMainNavBarHidden.current
    LaunchedEffect(selection.enabled) {
        mainNavHidden.value = selection.enabled
        Log.d("PersonPageTester", "Selection immersive request; hideMainNav=${selection.enabled}")
    }
    BackHandler(enabled = selection.enabled, onBack = viewModel::exitSelection)
    Scaffold(topBar = { PersonTopBar(viewModel, selection, contactCount, onSearch, onCreateContact, onImport) },
        floatingActionButton = { PersonScanButton(!selection.enabled, onScan) },
        bottomBar = { if (selection.enabled) PersonSelectionActionBar(viewModel, selection) }) { padding ->
        val modifier = Modifier.fillMaxSize()
        val canPull = onRefresh != null && !selection.enabled
        val content: @Composable () -> Unit = {
            PersonPagingContent(viewModel, session, listState, onContactClick, onScan, canPull, contentPadding = padding)
        }
        if (accountSync != null && onRefresh != null) {
            WorkspacePullRefresh(accountSync.refreshing, onRefresh, modifier, enabled = canPull,
                topInset = padding.calculateTopPadding(), content = content)
        } else {
            Box(modifier) { content() }
        }
    }
    PersonSelectionFeedback(viewModel)
}

@Composable
private fun PersonTopBar(
    viewModel: PersonViewModel, selection: PersonSelectionState, contactCount: Int,
    onSearch: () -> Unit, onCreateContact: () -> Unit, onImport: (() -> Unit)?,
) {
    LaunchedEffect(selection.enabled) {
        Log.d("PersonPageTester", "Top bar mode; selection=${selection.enabled}; contacts=$contactCount")
    }
    if (selection.enabled) {
        // 多选模式栏：与 ContactSearchPage/CollectionDetailPage 同款——正常字号计数居中 + 关闭/全选
        SmallTopAppBar(
            title = if (selection.applying) "正在添加…" else "已选择 ${selection.ids.size} 项",
            navigationIcon = {
                IconButton(onClick = viewModel::exitSelection, enabled = !selection.applying,
                    minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
                    Icon(Icons.Default.Close, "取消")
                }
            },
            actions = { PersonSelectAllButton(viewModel, selection) },
        )
    } else {
        PageActionBar(title = "联系人", subtitle = "共 $contactCount 位", actions = {
            GlassActionGroup {
                SearchEntryButton("搜索联系人", onSearch)
                PersonMoreMenu(
                    onSelect = viewModel::enterSelection,
                    onCreateContact = onCreateContact,
                    onImport = onImport,
                )
            }
        })
    }
}

@Composable
internal fun PersonMoreMenu(
    onSelect: () -> Unit, onCreateContact: (() -> Unit)? = null, onImport: (() -> Unit)? = null,
) {
    var showMenu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { showMenu = true },
            minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) { Icon(Icons.Default.MoreVert, "更多") }
        // 默认 DropdownPositionProvider 自带 8dp 锚点间距，菜单与上方胶囊留出空隙。
        OverlayListPopup(show = showMenu, alignment = PopupPositionProvider.Align.End,
            onDismissRequest = { showMenu = false }) {
            val options = buildList {
                if (onCreateContact != null) add("新建联系人" to onCreateContact)
                add("多选" to onSelect)
                if (onImport != null) add("导入 QQ 好友" to onImport)
            }
            ListPopupColumn {
                options.forEachIndexed { index, (label, action) ->
                    DropdownImpl(text = label, optionSize = options.size, isSelected = false, index = index,
                        onSelectedIndexChange = {
                            showMenu = false
                            action()
                        })
                }
            }
        }
    }
}

@Composable
internal fun PersonSelectAllButton(viewModel: PersonViewModel, selection: PersonSelectionState) {
    IconButton(onClick = {
        if (!selection.selectingAll && !selection.deleting && !selection.applying) viewModel.toggleSelectAll()
    },
        minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
        Icon(Icons.Default.CheckCircle,
            if (selection.selectingAll) "正在全选" else if (selection.allSelected) "取消全选" else "全选",
            tint = if (selection.allSelected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
private fun PersonScanButton(visible: Boolean, onScan: () -> Unit) {
    AnimatedVisibility(visible, enter = fadeIn() + slideInVertically { it }, exit = fadeOut() + slideOutVertically { it }) {
        BadgerFloatingActionButton(
            onClick = onScan,
            modifier = Modifier.padding(bottom = LocalFloatingBarBottomPadding.current),
            icon = Icons.Outlined.QrCodeScanner,
            contentDescription = "扫码",
        )
    }
}

@Composable
internal fun PersonSelectionActionBar(viewModel: PersonViewModel, selection: PersonSelectionState) {
    var showDelete by remember { mutableStateOf(false) }
    var showCollectionPicker by remember { mutableStateOf(false) }
    var showTagPicker by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { Log.d("PersonPageTester", "Selection action bar docked; selected=${selection.ids.size}") }
    // 多选模式底部功能栏：非悬浮、全宽贴底（替代原悬浮 FloatingToolbar），
    // 背景画在导航栏 inset 避让之外，手势条下方保持同色延伸。
    val actionsEnabled = selection.ids.isNotEmpty() && !selection.selectingAll &&
        !selection.deleting && !selection.applying
    Column(Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surfaceContainer)) {
        HorizontalDivider()
        Box(Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
            .padding(vertical = BadgerSpacing.xs), contentAlignment = Alignment.Center) {
            Row {
                PersonSelectionAddMenu(actionsEnabled,
                    onCollection = { showCollectionPicker = true }, onTag = { showTagPicker = true })
                ToolbarAction(Icons.Default.Delete, "删除", tint = MiuixTheme.colorScheme.error,
                    enabled = actionsEnabled, onClick = { showDelete = true })
            }
        }
    }
    if (showDelete) PersonDeleteDialog(selection.ids.size, onDismiss = { showDelete = false }, onConfirm = {
        showDelete = false
        scope.launch { viewModel.deleteSelectedContacts() }
    })
    if (showCollectionPicker) {
        val collections by viewModel.pickerCollections.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { Log.d("PersonPageTester", "Batch collection picker opened; selected=${selection.ids.size}") }
        BatchCollectionPickerDialog(
            count = selection.ids.size,
            collections = collections,
            onCreateCollection = viewModel::createPickerCollection,
            onDismiss = { showCollectionPicker = false },
            onConfirm = { ids ->
                showCollectionPicker = false
                viewModel.addSelectedToCollections(ids)
            },
        )
    }
    if (showTagPicker) {
        val tags by viewModel.pickerTags.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { Log.d("PersonPageTester", "Batch tag picker opened; selected=${selection.ids.size}") }
        BatchTagPickerDialog(
            count = selection.ids.size,
            tags = tags,
            onCreateTag = viewModel::createPickerTag,
            onDismiss = { showTagPicker = false },
            onConfirm = { ids ->
                showTagPicker = false
                viewModel.tagSelectedContacts(ids)
            },
        )
    }
}

@Composable
internal fun PersonPagingContent(
    viewModel: PersonViewModel, session: PersonPagingSession, listState: LazyListState,
    onContactClick: (Long) -> Unit, onAddContact: (() -> Unit)? = null, canPull: Boolean = false,
    onShareOpened: () -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(), pageHeader: (@Composable () -> Unit)? = null,
) {
    var shareContact by remember(session) { mutableStateOf<Contact?>(null) }
    var contactToDelete by remember(session) { mutableStateOf<Contact?>(null) }
    val rows = session.rows.collectAsLazyPagingItems()
    val searching = session.query.isNotEmpty()
    val letters = if (searching) emptyList() else viewModel.letterCounts.collectAsStateWithLifecycle(emptyList()).value
    val sections = if (searching) session.sections.collectAsStateWithLifecycle(emptyList()).value else emptyList()
    val tags by viewModel.contactTagsMap.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val profile = if (searching) null else viewModel.userProfile.collectAsStateWithLifecycle().value
    val fixedItems = (if (searching) 0 else PROFILE_HEADER_ITEMS) + (if (pageHeader == null) 0 else PAGE_TITLE_ITEMS)
    val anchor = rememberPersonScrollAnchor(rows, listState, fixedItems) { viewModel.resolveAnchor(session.query, it) }
    LaunchedEffect(rows) {
        snapshotFlow { rows.itemSnapshotList.items.map { it.contact.id }.distinct().sorted() }
            .distinctUntilChanged().collect(viewModel::updateLoadedContactIds)
    }
    if (rows.itemCount == 0) {
        PersonEmptyContent(profile, rows.loadState.refresh, rows::retry, onAddContact, onContactClick, canPull, contentPadding, pageHeader)
    } else {
        PersonLoadedContent(viewModel, rows, listState, letters, sections, tags, profile, selection, anchor,
            fixedItems, searching, onContactClick, contentPadding, pageHeader, onShare = { contact ->
                Log.d("PersonPageTester", "Opened contact sharing")
                onShareOpened()
                shareContact = contact
            }, onDelete = { contact ->
                Log.d("PersonPageTester", "Requested contact deletion; id=${contact.id}")
                contactToDelete = contact
            })
    }
    shareContact?.let { contact ->
        PersonContactShareDialog(contact, viewModel, onDismiss = { shareContact = null })
    }
    contactToDelete?.let { contact ->
        PersonContactDeleteDialog(name = contact.name, onDismiss = { contactToDelete = null }, onConfirm = {
            contactToDelete = null
            viewModel.deleteContact(contact.id)
        })
    }
}

@Composable
private fun PersonEmptyContent(profile: UserProfile?, refresh: LoadState,
    retry: () -> Unit, onAddContact: (() -> Unit)?, onContactClick: (Long) -> Unit, canPull: Boolean,
    contentPadding: PaddingValues, pageHeader: (@Composable () -> Unit)?,
) {
    val emptyPull = if (canPull) {
        // Dispatch the gesture to the refresh container without moving the empty content.
        Modifier.scrollable(rememberScrollableState { 0f }, Orientation.Vertical)
    } else Modifier
    Column(Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding(),
        bottom = contentPadding.calculateBottomPadding() + LocalFloatingBarBottomPadding.current).then(emptyPull)) {
        pageHeader?.invoke()
        if (onAddContact != null) MyProfileHeader(profile) { onContactClick(MY_CONTACT_ID) }
        if (refresh is LoadState.Loading) {
            // Paging 首帧加载：骨架行与联系人行（头像+姓名+备注）同构，替代转圈
            SkeletonListPlaceholder(modifier = Modifier.weight(1f).fillMaxSize())
        } else {
            Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                if (refresh is LoadState.Error) PersonLoadStatus(onRetry = retry)
                else PersonEmptyState(onAddContact)
            }
        }
    }
}

@Composable
private fun PersonLoadedContent(
    viewModel: PersonViewModel, rows: LazyPagingItems<PersonContactRow>, listState: LazyListState,
    letters: List<LetterCount>, sections: List<PersonContactSection>, tags: Map<Long, List<Tag>>, profile: UserProfile?,
    selection: PersonSelectionState, anchor: PersonScrollAnchor, fixedItems: Int, searching: Boolean,
    onContactClick: (Long) -> Unit, contentPadding: PaddingValues, pageHeader: (@Composable () -> Unit)?,
    onShare: (Contact) -> Unit, onDelete: (Contact) -> Unit = {},
) {
    val showIndex = !selection.enabled && !searching
    val gutter = if (showIndex) BadgerSize.indexRailWidth else BadgerSpacing.xs
    val sectionStarts = remember(sections) { sectionStarts(sections) }
    val letterStarts = remember(letters) { letterStarts(letters) }
    val bottomPadding = LocalFloatingBarBottomPadding.current + contentPadding.calculateBottomPadding()
    // 悬浮间距只服务 FAB：多选时 FAB 已隐藏、功能栏改由 contentPadding 底部让位
    val clearance = if (!searching && !selection.enabled) BadgerSize.floatingActionClearance else BadgerSpacing.sm
    LaunchedEffect(listState) {
        Log.d("PersonPageTester", "Contacts list top gap=${(BadgerSpacing.sm + BadgerSpacing.scrollContentTopGap).value}dp; viewport and fixed controls unchanged")
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().scrollTopFade(),
            contentPadding = PaddingValues(top = contentPadding.calculateTopPadding() + BadgerSpacing.sm + BadgerSpacing.scrollContentTopGap,
                bottom = bottomPadding + clearance)) {
            if (pageHeader != null) item(key = "page_title", contentType = "page_header") { pageHeader() }
            if (!searching) item(key = "my_profile") {
                Box(Modifier.padding(end = gutter)) { MyProfileHeader(profile) { onContactClick(MY_CONTACT_ID) } }
            }
            personRows(rows, sectionStarts, letterStarts, searching, tags, selection,
                Modifier.padding(end = gutter), viewModel::toggleSelection, onContactClick, onShare, onDelete)
        }
        if (showIndex) ContactLetterIndex(letters, listState, fixedItems, fixedItems - 1,
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(
                top = contentPadding.calculateTopPadding() + BadgerSize.minimumTouchTarget,
                bottom = LocalFloatingBarBottomPadding.current + BadgerSize.floatingActionClearance), onJump = anchor::clear)
        if (rows.loadState.refresh is LoadState.Error || rows.loadState.append is LoadState.Error || rows.loadState.prepend is LoadState.Error) {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = LocalFloatingBarBottomPadding.current)) {
                PersonLoadStatus(rows::retry)
            }
        }
    }
}

private fun LazyListScope.personRows(
    rows: LazyPagingItems<PersonContactRow>, sections: Map<Int, PersonContactSection>, letters: Map<Int, String>,
    searching: Boolean, tags: Map<Long, List<Tag>>, selection: PersonSelectionState, modifier: Modifier,
    onToggle: (Long) -> Unit, onContactClick: (Long) -> Unit, onShare: (Contact) -> Unit, onDelete: (Contact) -> Unit,
) {
    items(count = rows.itemCount, key = rows.itemKey { it.key }, contentType = { "contact" }) { index ->
        val row = rows[index]
        Column(modifier) {
            if (searching) sections[index]?.let { PersonSectionHeader(it) }
            else letters[index]?.let { PersonLetterHeader(it) }
            if (row == null) PersonPlaceholder()
            else PersonContactItem(row.contact, tags[row.contact.id].orEmpty(), selection,
                onClick = {
                    Log.d("PersonPageTester", "Contact row action; selecting=${selection.enabled}")
                    if (selection.enabled) onToggle(row.contact.id) else onContactClick(row.contact.id)
                },
                onShare = { onShare(row.contact) },
                onDelete = { onDelete(row.contact) },
            )
        }
    }
}

private fun sectionStarts(sections: List<PersonContactSection>): Map<Int, PersonContactSection> = buildMap {
    var offset = 0
    sections.forEach { put(offset, it); offset += it.count }
}

private fun letterStarts(letters: List<LetterCount>): Map<Int, String> = buildMap {
    var offset = 0
    letters.forEach { put(offset, it.letter); offset += it.count }
}

private const val PROFILE_HEADER_ITEMS = 1
private const val PAGE_TITLE_ITEMS = 1
