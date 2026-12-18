package top.mcxiafeng.badger.pages.person.contact

import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactFieldDisplay
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.network.adapter.PlatformAdapterRegistry
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.ocr.PLATFORM_FIELD_KEYS
import top.mcxiafeng.badger.ocr.SPECIES_FIELD_KEY
import top.mcxiafeng.badger.ocr.buildLaunchAction
import top.mcxiafeng.badger.ui.components.executeLaunchAction
import top.mcxiafeng.badger.utils.HttpUtil
import top.mcxiafeng.badger.utils.Methods
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.glass.GlassActionGroup
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.yukonga.miuix.kmp.basic.TextButton
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.yukonga.miuix.kmp.window.WindowDialog
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.ToolbarPosition
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 联系人详情页
 *
 * 纯 Miuix UI 的联系人详情展示页。
 * 布局：上方 Column（头像+姓名+备注），下方分组 Card（ArrowPreference 列表），创建时间在全部内容底部。
 * 作为独立二级页面显示，完全覆盖一级界面。
 * contactId = MY_CONTACT_ID(-1) 时为"我的名片"：与普通联系人完全同一页面和数据表，
 * 仅由 App.kt 在数据变更后做差异化的刷新处理。
 *
 * @param contactId 联系人 ID
 * @param onBack 返回回调
 * @param onRefreshData 数据变更后的刷新回调（可选，用于通知外部刷新列表）
 */
@Composable
internal fun ContactDetailPage(
    contactId: Long,
    onBack: () -> Unit,
    onRefreshData: (() -> Unit)? = null,
    onNavigateToAddPlatform: () -> Unit = {},
    onNavigateToEdit: (Long) -> Unit = {},
    onNavigateToAvatar: (Long) -> Unit = {},
    onOpenGaodeSettings: () -> Unit = {},
    viewModel: ContactDetailViewModel = hiltViewModel(),
    localFieldsViewModel: ContactLocalFieldsViewModel? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 从 ViewModel 观察状态
    val contactWithFields by viewModel.contactWithFields.collectAsState()
    val platformData by viewModel.platformData.collectAsState()
    val tags by viewModel.tags.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    // AI 标签推荐状态
    val aiTagCandidates by viewModel.aiTagCandidates.collectAsState()
    val aiTagLoading by viewModel.aiTagLoading.collectAsState()
    val aiTagError by viewModel.aiTagError.collectAsState()
    // 国家与地区的读取状态；种族与性别、生日一样直接取自联系人的字段值。
    val localState = localFieldsViewModel?.state?.collectAsState()?.value
    // LazyListState 上提到页面级：进入选择页或编辑器再返回时仍保留滚动位置。
    val detailListState = rememberLazyListState()
    // 选择页或编辑器关闭后，把键盘与无障碍焦点还给发起的格子。
    val speciesCellFocus = remember { FocusRequester() }
    val regionCellFocus = remember { FocusRequester() }
    // 打开状态可保存：旋转屏幕后仍停留在选择页，子页里已输入的搜索词也随之保留。
    var showSpeciesPicker by rememberSaveable { mutableStateOf(false) }
    var speciesSaving by rememberSaveable { mutableStateOf(false) }
    var focusTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val localDraft = localState?.draft
    LaunchedEffect(showSpeciesPicker, localDraft) {
        if (showSpeciesPicker) focusTarget = SPECIES_FIELD_KEY
        else if (localDraft != null) focusTarget = "region"
        else {
            when (focusTarget) {
                SPECIES_FIELD_KEY -> runCatching { speciesCellFocus.requestFocus() }
                    .onFailure { Log.w("ContactDetailPageTester", "种族格焦点恢复失败", it) }
                "region" -> runCatching { regionCellFocus.requestFocus() }
                    .onFailure { Log.w("ContactDetailPageTester", "地区格焦点恢复失败", it) }
            }
            focusTarget = null
        }
    }
    // 账号切换等中断只给中性提示，绝不显示「已保存」。
    val localNotice = localState?.notice
    LaunchedEffect(localNotice) {
        if (localNotice != null) {
            Log.d("ContactDetailPageTester", "地区编辑提示=$localNotice")
            Toast.makeText(context, localNotice, Toast.LENGTH_SHORT).show()
            localFieldsViewModel?.consumeNotice()
        }
    }

    var showMoreMenu by remember { mutableStateOf(false) }
    var showContextMenu by remember { mutableStateOf(false) }
    var selectedField by remember { mutableStateOf<ContactFieldDisplay?>(null) }
    var showFieldDeleteDialog by remember { mutableStateOf(false) }
    var showEditPlatformDialog by remember { mutableStateOf(false) }
    var editingPlatform by remember { mutableStateOf<Pair<String, PlatformEntry>?>(null) }
    var showPlatformContextMenu by remember { mutableStateOf(false) }
    var selectedPlatform by remember { mutableStateOf<Pair<String, PlatformEntry>?>(null) }
    var showContactPicker by remember { mutableStateOf(false) }
    var selectedExistingContact by remember { mutableStateOf<Contact?>(null) }
    // 平台同步流程（同步昵称与头像）的 in-flight 标志与版本号
    var isSettingAvatar by remember { mutableStateOf(false) }
    var avatarVersion by remember { mutableIntStateOf(0) }

    // 基础信息编辑 Dialog state（性别 / 生日，详情页直接编辑）
    var basicInfoEditField by remember { mutableStateOf<String?>(null) }
    var basicInfoEditCurrent by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is ContactDetailEvent.ShowToast -> Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
                is ContactDetailEvent.RefreshData -> onRefreshData?.invoke()
            }
        }
    }

    // 添加到名片夹弹窗（由 TopAppBar ⭐ 触发）
    var showCollectionPicker by remember { mutableStateOf(false) }

    // 个人介绍跳编辑器；标签在详情页直接编辑
    var showTagPicker by remember { mutableStateOf(false) }
    var showTagManager by remember { mutableStateOf(false) }

    // AI 推荐标签预览 Dialog
    var showAiTagPreview by remember { mutableStateOf(false) }

    val selectFieldActions: (ContactFieldDisplay) -> Unit = { field ->
        Log.d("ContactDetailPageTester", "显示联系方式操作，fieldKey=${field.fieldKey}")
        selectedPlatform = null
        showPlatformContextMenu = false
        selectedField = field
        showContextMenu = true
    }
    val selectPlatformActions: (String, PlatformEntry) -> Unit = { fieldKey, entry ->
        Log.d("ContactDetailPageTester", "显示平台操作，fieldKey=$fieldKey")
        selectedField = null
        showContextMenu = false
        selectedPlatform = fieldKey to entry
        showPlatformContextMenu = true
    }
    val dismissActions = {
        Log.d("ContactDetailPageTester", "关闭详情页操作工具栏")
        showContextMenu = false
        selectedField = null
        showPlatformContextMenu = false
        selectedPlatform = null
    }
    // 平台信息长按 ListPopup 的操作回调（替代原底部悬浮工具栏）
    val platformCopyAction: () -> Unit = {
        val (fieldKey, pEntry) = selectedPlatform!!
        val pDisplayName = FIELD_DEF_MAP[fieldKey]?.displayName ?: fieldKey
        val copyText = pEntry.value ?: pEntry.jumpLink
        Methods.copyToClipboard(context, pDisplayName, copyText)
        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
        showPlatformContextMenu = false
        selectedPlatform = null
    }
    val platformEditAction: () -> Unit = {
        // 平台编辑弹新版的平台编辑表单（AddPlatformWindowDialog EDIT 模式）。
        editingPlatform = selectedPlatform
        showEditPlatformDialog = true
        showPlatformContextMenu = false
        selectedPlatform = null
    }
    val platformSyncAction: () -> Unit = {
        val platformInfo = selectedPlatform
        showPlatformContextMenu = false
        selectedPlatform = null
        syncPlatformInfo(scope, context, viewModel, contactId, platformInfo,
            onAvatarSyncChanged = { isSettingAvatar = it }, onAvatarReplaced = { avatarVersion++ })
    }
    val platformDeleteAction: () -> Unit = {
        showPlatformContextMenu = false
        val deletedEntry = selectedPlatform
        selectedPlatform = null
        if (deletedEntry != null) {
            deletePlatformAndRefreshAvatar(scope, context, viewModel, contactId, deletedEntry) { onRefreshData?.invoke() }
        }
    }
    val openContactAction: (String?, String, String) -> Unit = { fieldKey, value, jumpLink ->
        Log.d("ContactDetailPageTester", "单击直接跳转，fieldKey=$fieldKey")
        dismissActions()
        val action = buildLaunchAction(fieldKey.orEmpty(), value, jumpLink)
        scope.launch { executeLaunchAction(context, action) }
    }
    BackHandler(enabled = showContextMenu || showPlatformContextMenu, onBack = dismissActions)

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        Log.d("ContactDetailPageTester", "详情页恢复，重读平台资料")
        viewModel.loadContact(contactId)
        localFieldsViewModel?.load(contactId)
    }

    val topAppBarScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    val contact = contactWithFields?.contact
    val fields = contactWithFields?.fieldValues ?: emptyList()

    // 头像位图（异步加载）：本地 avatarPath 优先，其次远程 avatarUrl
    var avatarBitmap by remember { mutableStateOf<Bitmap?>(null) }
    val localAvatarPath = contact?.avatarPath
    val remoteAvatarUrl = contact?.avatarUrl
    LaunchedEffect(localAvatarPath, remoteAvatarUrl, avatarVersion) {
        avatarBitmap = if (!localAvatarPath.isNullOrBlank()) {
            Methods.loadAvatarBitmap(localAvatarPath, context)
        } else if (!remoteAvatarUrl.isNullOrBlank()) {
            HttpUtil.downloadBitmap(remoteAvatarUrl, timeoutMs = 5000)
        } else null
    }

    // 按系统字段/自定义字段分组，平台字段不再从 ContactFieldValue 中显示
    val systemFields = remember(fields) { fields.filter { it.fieldKey != null && it.fieldKey !in PLATFORM_FIELD_KEYS } }
    val customFields = remember(fields) { fields.filter { it.fieldKey == null } }

    // 社交平台列表（从 contact_platforms 表加载）
    val platformFields = remember(platformData) {
        platformData.map { cp ->
            cp.platformKey to PlatformEntry(
                value = cp.value,
                displayName = cp.displayName,
                jumpLink = cp.jumpLink,
                originalLink = cp.originalLink,
                avatarUrl = cp.avatarUrl
            )
        }.filter { it.second.jumpLink.isNotBlank() || !it.second.value.isNullOrBlank() }
    }
    // 分享联系方式文本
    fun buildShareText(): String = buildContactShareText(contact, fields)

    // 更多菜单选项（编辑入口已由顶栏编辑按钮承担）
    val moreMenuItems = remember { listOf("附加到已有联系人", "分享联系方式") }

    // 名片夹关联(用于 CollectionPickerDialog 的 currentCollectionIds 与 ⭐ tint 状态)
    // [修复防御]: 提前到 Scaffold 之前,让 TopAppBar ⭐ IconButton 也能根据是否有名片夹切换 tint。
    // [性能优化]: 改用专门的 getContactCollectionIds,只返回 collectionId 列,避免下载完整 ScanResult。
    val contactCollectionIdsList by remember(contactId) {
        viewModel.observeContactCollectionIds(contactId)
    }.collectAsState(initial = emptyList())
    val contactCollectionIds by remember(contactCollectionIdsList) {
        mutableStateOf(contactCollectionIdsList.toSet())
    }

    // 页面在三个层级之间切换：详情、种族选择、地区编辑，切换时带与全局导航一致的转场。
    val layer: DetailLayer = when {
        showSpeciesPicker -> DetailLayer.Species
        localState != null && localDraft != null && localFieldsViewModel != null ->
            DetailLayer.Region(localState, localDraft, localFieldsViewModel)
        else -> DetailLayer.Content
    }
    // 保存成功才关闭选择页：失败时留在页面上，选择内容与搜索词都不会丢。
    val finishSpeciesSave: (Boolean) -> Unit = { saved ->
        speciesSaving = false
        if (saved) showSpeciesPicker = false
    }
    PageLayerSwitch(layer, depth = { it.depth }, contentKey = { it::class }) { current ->
        when (current) {
            DetailLayer.Species -> SpeciesPickerPage(
                currentValue = contactWithFields?.fieldValues?.lastOrNull { it.fieldKey == SPECIES_FIELD_KEY }?.value
                    ?.takeIf(String::isNotBlank),
                saving = speciesSaving,
                onPick = { value ->
                    speciesSaving = true
                    viewModel.updateBasicInfoField(contactId, SPECIES_FIELD_KEY, value, finishSpeciesSave)
                },
                onClear = {
                    speciesSaving = true
                    viewModel.clearBasicInfoField(contactId, SPECIES_FIELD_KEY, "种族", finishSpeciesSave)
                },
                onBack = { if (!speciesSaving) showSpeciesPicker = false },
            )
            // 地区编辑器保存后回到详情并刷新。
            is DetailLayer.Region -> ContactLocalFieldsEditor(
                current.state, current.draft, current.editor,
                onSaved = { viewModel.refreshAfterRegionSave(contactId) },
                onConfigureGaode = onOpenGaodeSettings,
            )
            DetailLayer.Content ->
                Scaffold(
                    topBar = {
                        // 沉浸:TopAppBar 完全透明,覆盖在头图上视觉上浮在头图
                        TopAppBar(
                            title = "",
                            scrollBehavior = topAppBarScrollBehavior,
                            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                            actions = {
                                GlassActionGroup {
                                    // Collection membership keeps its existing accent indication.
                                    IconButton(onClick = { showCollectionPicker = true }, minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
                                        Icon(
                                            imageVector = Icons.Default.Star,
                                            contentDescription = "添加到名片夹",
                                            tint = if (contactCollectionIds.isNotEmpty())
                                                MiuixTheme.colorScheme.primary
                                            else LocalContentColor.current,
                                        )
                                    }
                                    // 编辑名片：只编辑姓名/备注/介绍等文本，其余在本页直接编辑
                                    IconButton(onClick = {
                                        Log.d("ContactDetailPageTester", "打开文本编辑页")
                                        onNavigateToEdit(contactId)
                                    }, minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = "编辑名片",
                                        )
                                    }
                                    Box {
                                        IconButton(onClick = { showMoreMenu = true }, minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
                                            Icon(Icons.Default.MoreVert, contentDescription = "更多")
                                        }
                                        // 默认 DropdownPositionProvider 自带 8dp 锚点间距，菜单与上方胶囊留出空隙。
                                        OverlayListPopup(
                                            show = showMoreMenu,
                                            alignment = PopupPositionProvider.Align.End,
                                            onDismissRequest = { showMoreMenu = false },
                                        ) {
                                            ListPopupColumn {
                                                moreMenuItems.forEachIndexed { index, text ->
                                                    DropdownImpl(
                                                        text = text,
                                                        optionSize = moreMenuItems.size,
                                                        isSelected = false,
                                                        index = index,
                                                        onSelectedIndexChange = { selectedIdx ->
                                                            showMoreMenu = false
                                                            when (selectedIdx) {
                                                                0 -> showContactPicker = true
                                                                1 -> {
                                                                    val shareText = buildShareText()
                                                                    if (shareText.isNotBlank()) {
                                                                        val intent = Intent().apply {
                                                                            action = Intent.ACTION_SEND
                                                                            putExtra(Intent.EXTRA_TEXT, shareText)
                                                                            type = "text/plain"
                                                                        }
                                                                        context.startActivity(Intent.createChooser(intent, "分享联系方式"))
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                
                                }
                            },
                        )
                    },
                    floatingToolbar = {
                        ContactDetailFloatingToolbars(
                            showFieldToolbar = showContextMenu && selectedField != null,
                            selectedField = selectedField,
                            onFieldCopy = {
                                Methods.copyToClipboard(context, selectedField!!.fieldName, selectedField!!.value)
                                Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                                showContextMenu = false
                                selectedField = null
                            },
                            onFieldSync = {
                                val started = syncFieldInfo(scope, context, viewModel, contactId, selectedField,
                                    onAvatarSyncChanged = { isSettingAvatar = it }, onAvatarReplaced = { avatarVersion++ })
                                if (!started) return@ContactDetailFloatingToolbars
                                showContextMenu = false
                                selectedField = null
                            },
                            onFieldDelete = {
                                showContextMenu = false
                                showFieldDeleteDialog = true
                            },
                            onDismissActions = dismissActions,
                        )
                    },
                    floatingToolbarPosition = ToolbarPosition.BottomCenter,
                ) { paddingValues ->
                    ContactDetailPageContent(
                        isLoading = isLoading,
                        contact = contact,
                        contentModifier = Modifier.nestedScroll(topAppBarScrollBehavior.nestedScrollConnection),
                        paddingValues = paddingValues,
                        avatarBitmap = avatarBitmap,
                        systemFields = systemFields,
                        customFields = customFields,
                        platformFields = platformFields,
                        bio = contact?.bio,
                        tags = tags,
                        onAvatarClick = {
                            // 点头像 → 进入头像页（查看原图 / 编辑 / 清空，替代原头像预览弹窗）
                            Log.d("ContactDetailPageTester", "点头像进入头像页, contactId=$contactId")
                            onNavigateToAvatar(contactId)
                        },
                        onEditNameClick = {
                            Log.d("ContactDetailPage", "Edit name clicked for contact ${contact?.id}")
                            onNavigateToEdit(contactId)
                        },
                        onFieldClick = { field -> openContactAction(field.fieldKey, field.value, "") },
                        onFieldLongPress = selectFieldActions,
                        onPlatformClick = { fieldKey, entry ->
                            openContactAction(fieldKey, entry.value.orEmpty(), entry.jumpLink)
                        },
                        onPlatformLongPress = selectPlatformActions,
                        onAddPlatformClick = {
                            Log.d("ContactDetailPageTester", "打开添加平台页面")
                            onNavigateToAddPlatform()
                        },
                        onBioClick = { onNavigateToEdit(contactId) },
                        onTagsClick = { showTagPicker = true },
                        onAiTagsClick = lambda@{
                            // [P1-7] 防止重复触发:正在生成中点按无副作用 + 提示
                            if (aiTagLoading) {
                                Toast.makeText(context, "AI 正在生成中…", Toast.LENGTH_SHORT).show()
                                return@lambda
                            }
                            // 空 bio 不再跳转编辑表单:ViewModel.generateAiTags 会写 _aiTagError,
                            // AiTagPreviewDialog 的错误态兜底提示"请先填写个人介绍"。
                            Log.d("ContactDetailPageTester", "AI 推荐标签点击, bio=${contact?.bio}")
                            showAiTagPreview = true
                            viewModel.generateAiTags(contactId)
                        },
                        onBasicInfoCellClick = { fieldKey, currentValue ->
                            when (fieldKey) {
                                "region" -> localFieldsViewModel?.open(contactId)
                                SPECIES_FIELD_KEY -> showSpeciesPicker = true
                                else -> {
                                    basicInfoEditField = fieldKey
                                    basicInfoEditCurrent = currentValue
                                }
                            }
                        },
                        localState = localState,
                        listState = detailListState,
                        speciesFocusRequester = speciesCellFocus,
                        regionFocusRequester = regionCellFocus,
                        selectedPlatformKey = selectedPlatform?.first,
                        onDismissPlatformActions = dismissActions,
                        onPlatformCopy = platformCopyAction,
                        onPlatformEdit = platformEditAction,
                        onPlatformSync = platformSyncAction,
                        onPlatformDelete = platformDeleteAction,
                    )
                }
        }
    }
    // 详情自带的各个弹窗只在详情层级显示，与进入选择页或编辑器之前的行为一致。
    if (layer == DetailLayer.Content) {
        // 基础信息编辑 Dialog(性别 / 生日) —— 详情页直接编辑；种族走选择页，国家与地区走地区编辑页
        GenderPickerDialog(
            show = basicInfoEditField == "gender",
            current = basicInfoEditCurrent,
            onDismiss = { basicInfoEditField = null },
            onConfirm = { value ->
                viewModel.updateBasicInfoField(contactId, "gender", value)
                basicInfoEditField = null
            },
        )
        BirthdayPickerDialog(
            show = basicInfoEditField == "birthday",
            current = basicInfoEditCurrent,
            onDismiss = { basicInfoEditField = null },
            onConfirm = { value ->
                viewModel.updateBasicInfoField(contactId, "birthday", value)
                basicInfoEditField = null
            },
        )

        // 名片夹关联已提前到 Scaffold 之前(详见顶部),用于 ⭐ tint 与 CollectionPickerDialog。

        ContactDetailPageDialogs(
            contactId = contactId,
            viewModel = viewModel,
            contactWithFields = contactWithFields,
            contactCollectionIds = contactCollectionIds,
            // 对话框显示状态
            showFieldDeleteDialog = showFieldDeleteDialog,
            showEditPlatformDialog = showEditPlatformDialog,
            showCollectionPicker = showCollectionPicker,
            showContactPicker = showContactPicker,
            // 对话框数据
            selectedField = selectedField,
            editingPlatform = editingPlatform,
            selectedExistingContact = selectedExistingContact,
            // 回调
            onDismissFieldDelete = { showFieldDeleteDialog = false; selectedField = null },
            onDeleteField = { field ->
                viewModel.deleteFieldValue(contactId, field.valueId)
                viewModel.reloadContact(contactId)
            },
            onDismissEditPlatform = { showEditPlatformDialog = false; editingPlatform = null },
            onConfirmEditPlatform = { fieldKey, newEntry ->
                showEditPlatformDialog = false
                editingPlatform = null
                viewModel.addOrUpdatePlatform(contactId, fieldKey, newEntry)
                viewModel.reloadContact(contactId)
                onRefreshData?.invoke()
            },
            onDismissCollectionPicker = { showCollectionPicker = false },
            onConfirmCollectionPicker = { addedIds, removedIds ->
                viewModel.updateCollections(contactId, addedIds.toList(), removedIds.toList())
                onRefreshData?.invoke()
                showCollectionPicker = false
                val msg = when {
                    addedIds.isNotEmpty() && removedIds.isNotEmpty() -> "名片夹已更新"
                    addedIds.isNotEmpty() -> "已添加至 ${addedIds.size} 个名片夹"
                    removedIds.isNotEmpty() -> "已从 ${removedIds.size} 个名片夹移除"
                    else -> null
                }
                if (msg != null) {
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
            onDismissContactPicker = { showContactPicker = false },
            onContactSelected = { targetContact ->
                selectedExistingContact = targetContact
                showContactPicker = false
            },
            onDismissAttachField = { selectedExistingContact = null },
            onConfirmAttachField = { selectedFieldKeys, selectedCustomFieldIds ->
                val sourceData = contactWithFields
                val existing = selectedExistingContact
                if (sourceData == null || existing == null) return@ContactDetailPageDialogs
                viewModel.attachToExisting(
                    sourceContact = sourceData.contact,
                    sourceFields = sourceData.fieldValues,
                    existingContact = existing,
                    selectedFieldKeys = selectedFieldKeys,
                    selectedCustomFieldIds = selectedCustomFieldIds
                )
                selectedExistingContact = null
                viewModel.reloadContact(contactId)
                Toast.makeText(context, "已成功附加到 ${existing.name}", Toast.LENGTH_SHORT).show()
            },
        )

        // ====== 标签 Dialogs（详情页直接编辑） ======
        TagPickerDialog(
            show = showTagPicker,
            viewModel = viewModel,
            currentTagIds = tags.map { it.id }.toSet(),
            onDismiss = { showTagPicker = false },
            onConfirm = { addedIds, removedIds ->
                viewModel.updateTags(contactId, addedIds, removedIds)
                showTagPicker = false
            },
            onManageTags = {
                // [修复防御]: 关闭 picker 后再开 manager,避免 WindowDialog 嵌套闪烁
                // (同一 WindowDialog 内根据状态切换内容)
                showTagPicker = false
                showTagManager = true
            },
        )
        TagQuickManageDialog(
            show = showTagManager,
            contactId = contactId,
            viewModel = viewModel,
            onDismiss = { showTagManager = false },
            onOpenFullManager = {
                // [修复防御]: 详情页暂不直接跳转到全局标签管理（路由透传未在所有调用点补全），
                // 用 Toast 兜底引导用户到 设置 → 标签管理。后续可加 onOpenSettings 回调。
                showTagManager = false
                android.widget.Toast.makeText(context, "请到 设置 → 标签管理 完成全局操作", android.widget.Toast.LENGTH_SHORT).show()
            },
        )

        // AI 推荐标签预览 —— candidates 由 ViewModel.generateAiTags 异步填充,
        // show=true 触发请求,候选到达后 Dialog 内 FlowRow 自动渲染;用户取消时清空 candidates 避免下次复用。
        val aiCandidatesNonEmpty = aiTagCandidates.isNotEmpty() || aiTagLoading || aiTagError != null
        AiTagPreviewDialog(
            show = showAiTagPreview && aiCandidatesNonEmpty,
            candidates = aiTagCandidates,
            isLoading = aiTagLoading,
            errorMessage = aiTagError,
            onDismiss = {
                showAiTagPreview = false
                viewModel.clearAiTagCandidates()
            },
            onConfirm = { selected ->
                viewModel.applyAiTagCandidates(contactId, selected)
                showAiTagPreview = false
            },
        )
    }

}
