package top.mcxiafeng.badger.pages.person.contact

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.UserProfile
import top.mcxiafeng.badger.ui.components.ImageCropDialog
import top.mcxiafeng.badger.ui.glass.IconButton
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.TextButton
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.mcxiafeng.badger.ui.glass.WindowDialog
import top.mcxiafeng.badger.utils.Methods
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check

/**
 * 名片编辑页（新建 / 编辑共用）。布局与联系人详情页同构：
 * 头像可更换，基础信息（性别/生日/国家/地区）、标签、姓名/备注/介绍均可填写。
 */
@Composable
fun CreateContactPage(
    contactId: Long? = null,
    targetCollectionId: Long? = null,
    onBack: () -> Unit = {},
    onNavigateToContactDetail: (Long) -> Unit = {},
    /** 携带结果 token 打开平台选择页（与联系人详情页同一条页面流程，不弹窗）。 */
    onNavigateToAddPlatform: (token: String) -> Unit = {},
    viewModel: CreateContactViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.uiState.collectAsState()
    val availableTags by viewModel.availableTags.collectAsState()
    // 头像：选图 → 裁剪 → 暂存内存位图，随保存一起写入联系人
    var avatarBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var cropSourceUri by remember { mutableStateOf<Uri?>(null) }
    // 基础信息编辑（与详情页同名 Dialog）
    var basicInfoEditField by remember { mutableStateOf<String?>(null) }
    var basicInfoEditCurrent by remember { mutableStateOf<String?>(null) }
    var showTagPicker by remember { mutableStateOf(false) }
    var showDiscard by rememberSaveable { mutableStateOf(false) }
    // 平台位：null=关闭；否则为该 fieldKey 的行内编辑
    var editingPlatformKey by remember { mutableStateOf<String?>(null) }
    var showPlatformDialog by remember { mutableStateOf(false) }
    // 平台选择页结果通道：页面本身没有路由结果，用 token 取回所选平台并并入草稿。
    val platformResultToken = rememberSaveable { UUID.randomUUID().toString() }
    DisposableEffect(platformResultToken) {
        onDispose { ContactDraftPlatformResults.discard(platformResultToken) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        ContactDraftPlatformResults.consume(platformResultToken)?.let { additions ->
            additions.forEach { (key, entry) -> viewModel.upsertPlatform(key, entry) }
            Log.d("CreateContactPageTester", "平台选择结果并入草稿: count=${additions.size}")
        }
    }

    val pickAvatarLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) cropSourceUri = uri }

    val requestBack = {
        if (!state.isSaving) {
            if (state.dirty) showDiscard = true else onBack()
            Log.d("CreateContactPageTester", "请求退出${if (contactId != null) "编辑" else "新建"}联系人，已检查草稿")
        }
    }
    BackHandler(enabled = state.dirty || state.isSaving) { requestBack() }
    LaunchedEffect(targetCollectionId) { viewModel.initializeTarget(targetCollectionId) }
    LaunchedEffect(contactId) { viewModel.initializeEditing(contactId) }
    LaunchedEffect(state.savedContactId, state.accountChanged) {
        state.savedContactId?.let { id ->
            if (viewModel.canNavigate()) {
                // 保存后先落头像（若本次选过图），再进入详情页，避免详情页读到空头像
                val bitmap = avatarBitmap
                if (bitmap != null) {
                    runCatching {
                        val file = withContext(Dispatchers.IO) {
                            Methods.saveBitmapAsAvatar(context, bitmap, "contact_${id}_avatar.webp")
                        }
                        viewModel.attachAvatarPath(id, file.absolutePath)
                    }.onFailure { Log.e("CreateContactPageTester", "保存头像失败", it) }
                }
                onNavigateToContactDetail(id)
            }
        }
    }
    val saveWithAvatar = {
        Log.d("CreateContactPageTester", "保存联系人; hasAvatar=${avatarBitmap != null}")
        viewModel.save()
    }
    Scaffold(topBar = { ContactDraftTopBar(state, contactId != null, requestBack, saveWithAvatar) }) { padding ->
        ContactDraftBody(
            state = state, viewModel = viewModel, padding = padding,
            avatarBitmap = avatarBitmap,
            onAvatarClick = {
                Log.d("CreateContactPageTester", "点击头像，打开系统选图")
                pickAvatarLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            availableTags = availableTags,
            onTagsClick = { showTagPicker = true },
            onBasicInfoCellClick = { fieldKey, currentValue ->
                basicInfoEditField = fieldKey
                basicInfoEditCurrent = currentValue
            },
            onAddPlatformClick = {
                Log.d("CreateContactPageTester", "跳转平台选择页")
                onNavigateToAddPlatform(platformResultToken)
            },
            onPlatformClick = { fieldKey, _ ->
                Log.d("CreateContactPageTester", "编辑社交平台: $fieldKey")
                editingPlatformKey = fieldKey
                showPlatformDialog = true
            },
            onPlatformDelete = { fieldKey ->
                Log.d("CreateContactPageTester", "移除社交平台: $fieldKey")
                viewModel.removePlatform(fieldKey)
            },
        )
    }

    // 选图后裁剪（复用详情页头像裁剪弹窗）
    cropSourceUri?.let { uri ->
        ImageCropDialog(
            imageUri = uri,
            onConfirm = { cropped ->
                avatarBitmap = cropped
                cropSourceUri = null
                Log.d("CreateContactPageTester", "头像已裁剪，待保存写入")
            },
            onDismiss = { cropSourceUri = null },
        )
    }

    // 基础信息 Dialog（与详情页共用组件）
    GenderPickerDialog(
        show = basicInfoEditField == "gender",
        current = basicInfoEditCurrent,
        onDismiss = { basicInfoEditField = null },
        onConfirm = { value -> viewModel.updateBasicInfo("gender", value); basicInfoEditField = null },
    )
    BirthdayPickerDialog(
        show = basicInfoEditField == "birthday",
        current = basicInfoEditCurrent,
        onDismiss = { basicInfoEditField = null },
        onConfirm = { value -> viewModel.updateBasicInfo("birthday", value); basicInfoEditField = null },
    )
    CountryPickerDialog(
        show = basicInfoEditField == "country",
        current = basicInfoEditCurrent,
        onDismiss = { basicInfoEditField = null },
        onConfirm = { name -> viewModel.updateBasicInfo("country", name); basicInfoEditField = null },
    )
    RegionPickerDialog(
        show = basicInfoEditField == "region",
        current = basicInfoEditCurrent,
        countryName = state.draft.country.takeIf { it.isNotBlank() },
        onDismiss = { basicInfoEditField = null },
        onConfirm = { value, _ -> viewModel.updateBasicInfo("region", value); basicInfoEditField = null },
    )
    TagPickerDialog(
        show = showTagPicker,
        tagRepository = viewModel.tagRepository,
        currentTagIds = state.draft.tagIds,
        onDismiss = { showTagPicker = false },
        onConfirm = { added, removed ->
            viewModel.updateTags(added, removed)
            showTagPicker = false
        },
    )
    // 社交平台弹窗：复用详情页同一 AddPlatformWindowDialog（ADD / EDIT 两模式）
    if (showPlatformDialog) {
        val editKey = editingPlatformKey
        AddPlatformWindowDialog(
            show = true,
            mode = if (editKey == null) AddEditMode.ADD else AddEditMode.EDIT,
            existingProfile = UserProfile(platforms = state.draft.platforms),
            editingEntry = editKey?.let { key -> state.draft.platforms[key]?.let { key to it } },
            onDismiss = { showPlatformDialog = false; editingPlatformKey = null },
            onConfirm = { fieldKey, entry ->
                viewModel.upsertPlatform(fieldKey, entry)
                showPlatformDialog = false
                editingPlatformKey = null
            },
        )
    }

    if (showDiscard) ContactDraftDiscardDialog(contactId != null,
        onDismiss = { showDiscard = false }, onDiscard = {
            showDiscard = false; onBack()
        })
}

@Composable
private fun ContactDraftTopBar(state: ContactDraftUiState, isEditing: Boolean, onBack: () -> Unit, onSave: () -> Unit) {
    TopAppBar(title = if (isEditing) "编辑信息" else "新建联系人", navigationIcon = {
        IconButton(onClick = onBack, enabled = !state.isSaving) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
        }
    }, actions = {
        IconButton(onClick = onSave, enabled = state.canSave) {
            if (state.isSaving) CircularProgressIndicator()
            else Icon(Icons.Default.Check, "保存联系人")
        }
    })
}

@Composable
private fun ContactDraftDiscardDialog(isEditing: Boolean, onDismiss: () -> Unit, onDiscard: () -> Unit) {
    WindowDialog(show = true, title = if (isEditing) "放弃编辑？" else "放弃新建联系人？",
        summary = if (isEditing) "本次对名片的修改尚未保存。" else "填写的内容尚未保存。",
        onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton("继续编辑", onClick = onDismiss, modifier = Modifier.weight(1f))
            TextButton("放弃", onClick = onDiscard, modifier = Modifier.weight(1f))
        }
    }
}
