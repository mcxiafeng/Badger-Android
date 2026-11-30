package top.mcxiafeng.badger.pages.social

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import top.mcxiafeng.badger.ui.LocalFloatingBarBottomPadding
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.outlined.ErrorOutline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.hilt.navigation.compose.hiltViewModel
import top.mcxiafeng.badger.NfcIntentBus
import top.mcxiafeng.badger.network.ShortLinkService
import top.mcxiafeng.badger.data.isDeveloperMode
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.pages.account.AccountViewModel
import top.mcxiafeng.badger.pages.account.needsAccountLogin
import top.mcxiafeng.badger.ui.components.BadgerFloatingActionButton
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.mcxiafeng.badger.ui.glass.GlassActionGroup
import top.mcxiafeng.badger.ui.glass.PageActionBar
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.mcxiafeng.badger.utils.Methods
import top.mcxiafeng.badger.ui.components.ImageCropDialog
import top.mcxiafeng.badger.ui.components.QrShareDialog
import top.mcxiafeng.badger.ui.components.QrSharePlatform
import top.mcxiafeng.badger.ui.glass.scrollTopFade

/** 手机号格式（11位数字），用于区分二维码内容类型 */
private val PHONE_NUMBER_REGEX = Regex("\\d{11}")
private const val CARD_IMAGE_FILE_NAME = "card_image.webp"


/**
 * 我的名片页面
 *
 * 页面结构：名片卡片 + 平台横滑卡片；右下角二维码按钮直接打开放大二维码弹层。
 * 数据从数据库 UserProfile 读取。
 *
 * @param accountSync 当前账号的同步状态来源；云端账号会话失效时顶栏出示红色重新登录警示，本地用户不出示
 * @param navigateToContacts 导航到联系人页（已废弃）
 * @param onNavigateToProfile 导航到"我的名片"编辑页
 * @param onReauthenticate 点击顶栏重新登录警示后进入重新登录流程
 */
@Composable
fun SocialRoute(
    accountSync: AccountViewModel,
    navigateToContacts: () -> Unit = {},
    onNavigateToProfile: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    onNavigateToAddPlatform: () -> Unit = {},
    onReauthenticate: () -> Unit = {},
) {
    val viewModel: SocialViewModel = hiltViewModel()
    val hceViewModel: HceViewModel = hiltViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val hceState by hceViewModel.uiState.collectAsStateWithLifecycle()
    val accountState by accountSync.state.collectAsStateWithLifecycle()
    val syncProgress by accountSync.progress.collectAsStateWithLifecycle()
    val needsRelogin = !accountState.local && needsAccountLogin(syncProgress.message)
    val hceHandler = rememberHceHandler()
    SocialScreen(
        uiState = uiState,
        reloginWarning = needsRelogin,
        onReauthenticate = onReauthenticate,
        onSelectPlatform = viewModel::selectPlatform,
        onUpdateCardImage = viewModel::updateCardImage,
        onSetNfcSupported = viewModel::setNfcSupported,
        onShowNfcWriteDialog = viewModel::showNfcWriteDialog,
        onDismissNfcWriteDialog = viewModel::dismissNfcWriteDialog,
        onStartNfcWrite = viewModel::startNfcWrite,
        onNfcWriteSuccess = viewModel::onNfcWriteSuccess,
        hceState = hceState,
        hceHandler = hceHandler,
        onHceToggle = { enabled ->
            val selected = uiState.platforms.getOrNull(uiState.selectedPlatformIndex)
            val url = selected?.second?.jumpLink?.takeIf { it.isNotBlank() }
            hceViewModel.setEnabled(enabled, url, uiState.profile?.name, uiState.profile?.bio, hceHandler)
        },
        onHceStartReceive = { handler -> hceViewModel.startReceive(handler) },
        onHceCancelReceive = { handler -> hceViewModel.cancelReceive(handler) },
        onHceSave = { hceViewModel.saveIncoming() },
        onHceDismiss = { hceViewModel.dismissIncoming() },
        onResumeForegroundDispatch = { handler -> hceViewModel.onResumeForegroundDispatch(handler) },
        onPauseForegroundDispatch = { handler -> hceViewModel.onPauseForegroundDispatch(handler) },
        onNfcIntent = { tag -> hceViewModel.onNfcIntent(tag) },
        hceRefreshEmulation = {
            val selected = uiState.platforms.getOrNull(uiState.selectedPlatformIndex)
            hceViewModel.refreshEmulation(
                selected?.second?.jumpLink?.takeIf { it.isNotBlank() },
                uiState.profile?.name,
                uiState.profile?.bio
            )
        },
        onNavigateToProfile = onNavigateToProfile,
        onNavigateToSettings = onNavigateToSettings,
        onNavigateToAddPlatform = onNavigateToAddPlatform,
        onLoadPlatformProfile = viewModel::loadPlatformProfile
    )
}

@Composable
fun SocialScreen(
    uiState: SocialUiState,
    reloginWarning: Boolean = false,
    onReauthenticate: () -> Unit = {},
    onSelectPlatform: (Int) -> Unit = {},
    onUpdateCardImage: (String) -> Unit = {},
    onSetNfcSupported: (Boolean) -> Unit = {},
    onShowNfcWriteDialog: () -> Unit = {},
    onDismissNfcWriteDialog: (NfcActivityHandler) -> Unit = {},
    onStartNfcWrite: (NfcActivityHandler) -> Unit = {},
    onNfcWriteSuccess: (NfcActivityHandler) -> Unit = {},
    hceState: HceViewModel.HceUiState = HceViewModel.HceUiState(),
    hceHandler: HceActivityHandler? = null,
    onHceToggle: (Boolean) -> Unit = {},
    onHceStartReceive: (HceActivityHandler) -> Unit = {},
    onHceCancelReceive: (HceActivityHandler) -> Unit = {},
    onHceSave: () -> Unit = {},
    onHceDismiss: () -> Unit = {},
    hceRefreshEmulation: () -> Unit = {},
    onResumeForegroundDispatch: (HceActivityHandler) -> Unit = {},
    onPauseForegroundDispatch: (HceActivityHandler) -> Unit = {},
    onNfcIntent: (android.nfc.Tag?) -> Unit = {},
    onNavigateToProfile: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    onNavigateToAddPlatform: () -> Unit = {},
    onLoadPlatformProfile: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val activity = context as? android.app.Activity
    val nfcHandler = remember(activity) {
        object : NfcActivityHandler {
            override fun startWriting(uri: String) {
                Log.d("Tester", "NfcActivityHandler.startWriting: uri=$uri")
                val act = activity ?: run {
                    Log.w("Tester", "NfcActivityHandler.startWriting: activity is null")
                    return
                }
                NfcHelper.startWriting(act, uri)
            }
            override fun stopWriting() {
                Log.d("Tester", "NfcActivityHandler.stopWriting")
                val act = activity ?: return
                NfcHelper.stopWriting(act)
            }
        }
    }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { Log.d("SocialPageTester", "Full viewport; title in scroll content; progressive top blur") }
    LaunchedEffect(reloginWarning) {
        if (reloginWarning) Log.d("SocialPageTester", "账号会话需要重新登录，顶栏显示红色警示")
    }
    val snackbarHostState = remember { SnackbarHostState() }

    // 长按菜单状态
    var showNfcMenu by remember { mutableStateOf(false) }

    // 二维码展开弹层
    var showQrExpanded by remember { mutableStateOf(false) }

    // 系统返回键关闭长按菜单
    BackHandler(enabled = showNfcMenu) {
        showNfcMenu = false
    }

    // 名片背景图片
    var cardBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var cardImageVersion by remember { mutableIntStateOf(0) }
    val cardImagePath = uiState.profile?.cardImagePath
    LaunchedEffect(cardImagePath, cardImageVersion) {
        val newBitmap = Methods.loadBackgroundBitmap(cardImagePath, context)
        cardBitmap = newBitmap
        Log.d("SocialPageTester", "名片背景按需读取完成")
    }

    // 用户头像路径（ContactAvatar 组件内部自行加载）
    val avatarPath = uiState.profile?.avatarPath

    // 图片裁剪状态
    var showCropDialog by remember { mutableStateOf(false) }
    var cropSourceUri by remember { mutableStateOf<Uri?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        uri?.let { selectedUri ->
            cropSourceUri = selectedUri
            showCropDialog = true
        }
    }

    val onCropConfirm: (Bitmap) -> Unit = { croppedBitmap ->
        showCropDialog = false
        cropSourceUri = null
        scope.launch {
            withContext(Dispatchers.IO) {
                try {
                    val outputFile = Methods.saveBitmapAsCardImage(context, croppedBitmap, CARD_IMAGE_FILE_NAME)
                    withContext(Dispatchers.Main) {
                        onUpdateCardImage(outputFile.absolutePath)
                        cardImageVersion++
                        Toast.makeText(context, "图片已设置", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Log.w("SocialPage", "保存图片失败", e)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "保存图片失败", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    // 上方文字与下方高亮读取同一份翻页状态，包括末尾的“添加”页。
    val platformPagerState = rememberPagerState(
        initialPage = uiState.selectedPlatformIndex.coerceIn(0, uiState.platforms.size),
        pageCount = { uiState.platforms.size + 1 }
    )
    val centeredPlatform = uiState.platforms.getOrNull(platformPagerState.currentPage)
    val isAddPage = centeredPlatform == null

    // 出示二维码弹窗的平台数据：jumpLink 优先，value 文本兜底（微信场景）；昵称按平台解析。
    val sharePlatforms = remember(uiState.platforms, uiState.platformProfiles, uiState.profile) {
        uiState.platforms.mapNotNull { (key, entry) ->
            val value = entry.value?.trim()
            val content = entry.jumpLink.ifBlank {
                when {
                    value.isNullOrBlank() -> ""
                    value.matches(PHONE_NUMBER_REGEX) -> "手机号：$value"
                    else -> "微信号：$value"
                }
            }
            if (content.isBlank()) null else QrSharePlatform(
                key = key,
                label = FIELD_DEF_MAP[key]?.displayName ?: key,
                qrContent = content,
                accountId = value?.takeIf { it.isNotEmpty() },
                displayName = uiState.qrUserNameFor(key),
            )
        }
    }

    // 初始化 NFC 硬件检测
    LaunchedEffect(Unit) {
        onSetNfcSupported(NfcHelper.isNfcSupported(context))
    }

    // HCE 开关开着时，平台切换/我的资料变化 → 刷新常驻模拟内容（模拟 URL 随平台切换而变化）
    val selectedHceUrl = uiState.platforms.getOrNull(uiState.selectedPlatformIndex)?.second?.jumpLink
    LaunchedEffect(hceState.enabled, selectedHceUrl, uiState.profile?.name, uiState.profile?.bio) {
        if (hceState.enabled && uiState.profile != null) {
            Log.d("SocialPageTester", "HCE 模拟内容刷新: url=$selectedHceUrl")
            hceRefreshEmulation()
        }
    }

    // 接收模式 BackHandler：返回键取消接收（未传 handler 时禁用）
    BackHandler(enabled = hceState.receiving && hceHandler != null) {
        hceHandler?.let(onHceCancelReceive)
    }

    // HCE 前台分发生命周期：页面可见 + 卡模拟开启时持有，把系统标签 intent 收进 App
    val activeHceHandler = hceHandler
    if (activeHceHandler != null) {
        androidx.lifecycle.compose.LifecycleResumeEffect(activeHceHandler) {
            onResumeForegroundDispatch(activeHceHandler)
            onPauseOrDispose {
                onPauseForegroundDispatch(activeHceHandler)
            }
        }
        // 订阅标签总线：App 已在前台时 onNewIntent 直达、不触发 resume，必须持续收集
        LaunchedEffect(Unit) {
            NfcIntentBus.tag.collect { tag ->
                if (tag != null) onNfcIntent(tag)
            }
        }
    }

    // NFC 写入对话框打开时自动开始写入流程
    LaunchedEffect(uiState.showNfcWriteDialog) {
        if (uiState.showNfcWriteDialog) {
            onStartNfcWrite(nfcHandler)
        }
    }

    // NFC 写入成功后自动关闭
    LaunchedEffect(uiState.nfcWriteState) {
        if (uiState.nfcWriteState == NfcWriteState.SUCCESS) {
            onNfcWriteSuccess(nfcHandler)
        }
    }

    val cardContent = uiState.cardContentFor(centeredPlatform?.first)
    LaunchedEffect(centeredPlatform) {
        Log.d("SocialPageTester", "Business card page changed: platform=${centeredPlatform?.first ?: "add"}")
        centeredPlatform?.first?.let(onLoadPlatformProfile)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(state = snackbarHostState) },
        topBar = {
            PageActionBar(title = "首页", actions = {
                if (reloginWarning) {
                    GlassActionGroup {
                        IconButton(
                            onClick = {
                                Log.d("SocialPageTester", "顶栏重新登录警示点击，前往重新登录")
                                onReauthenticate()
                            },
                            minWidth = BadgerSize.minimumTouchTarget,
                            minHeight = BadgerSize.minimumTouchTarget,
                        ) {
                            Icon(Icons.Outlined.ErrorOutline, "需要重新登录", tint = MiuixTheme.colorScheme.error)
                        }
                    }
                }
            })
        },
        floatingActionButton = {
            val floatingBarBottomPadding = LocalFloatingBarBottomPadding.current
            // 右下角二维码按钮：直接打开放大二维码弹层
            BadgerFloatingActionButton(
                onClick = {
                    if (sharePlatforms.isEmpty()) {
                        Log.d("SocialPage", "QR button clicked but no platform content")
                        Toast.makeText(context, "请先添加平台", Toast.LENGTH_SHORT).show()
                    } else {
                        Log.d("SocialPage", "QR button clicked, open share QR dialog")
                        showQrExpanded = true
                    }
                },
                modifier = Modifier.padding(bottom = floatingBarBottomPadding),
                icon = Icons.Filled.QrCode2,
                contentDescription = "出示二维码",
            )
        }
    ) { paddingValues ->
        val floatingBarBottomPadding = LocalFloatingBarBottomPadding.current
        LazyColumn(
            contentPadding = PaddingValues(
                top = paddingValues.calculateTopPadding() + BadgerSpacing.md + BadgerSpacing.scrollContentTopGap,
                bottom = paddingValues.calculateBottomPadding() + floatingBarBottomPadding
            ),
            modifier = Modifier.fillMaxSize().scrollTopFade()
        ) {
            item {
                BlueBusinessCard(
                    cardBitmap = cardBitmap,
                    profileName = cardContent.name,
                    profileBio = cardContent.signature,
                    profileLoaded = uiState.profile != null,
                    showNfcMenu = showNfcMenu,
                    linkUpdateState = uiState.linkUpdateState,
                    nfcSupported = uiState.nfcSupported,
                    onCardClick = if (isAddPage) {
                        {
                            Log.d("SocialPageTester", "打开添加平台页面")
                            onNavigateToAddPlatform()
                        }
                    } else onShowNfcWriteDialog,
                    onShowNfcMenu = { showNfcMenu = true },
                    onDismissNfcMenu = { showNfcMenu = false },
                    onPickImage = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onOpenNfcWrite = onShowNfcWriteDialog,
                )
            }

            item {
                // 平台选择卡片：profile 加载完成后才渲染，
                // 避免 pager pageCount 首帧 1→N 跳变导致 currentPage 落错页；
                // 未到达期间渲染同构骨架占住高度
                if (uiState.profile != null) {
                    PlatformIconsCard(
                        platforms = uiState.platforms,
                        selectedPlatformIndex = uiState.selectedPlatformIndex,
                        pagerState = platformPagerState,
                        onSelectPlatform = onSelectPlatform,
                        onAddPlatform = {
                            Log.d("SocialPageTester", "从平台列表打开添加页面")
                            onNavigateToAddPlatform()
                        }
                    )
                } else {
                    PlatformPagerSkeleton(modifier = Modifier.padding(horizontal = BadgerSpacing.lg))
                }
            }

            // HCE 碰一碰：开关 + 接收状态 + 接收结果（Card Row）。
            // 开关是"设一次不用动"的次级控制，排在主交互（名片 + 平台轮选）之后，
            // 与上方平台卡保持标准卡片间距（cardGap=12dp，底线 12dp）；
            // 接收提示/结果作为开关卡的临时伴生状态紧随其后，同一间距成组。
            if (uiState.nfcSupported && uiState.profile != null) {
                item(key = "hce_control") {
                    HceControlCard(
                        enabled = hceState.enabled,
                        supported = hceState.supported,
                        emulatingUrl = uiState.platforms.getOrNull(uiState.selectedPlatformIndex)?.second?.jumpLink,
                        onToggle = onHceToggle,
                        modifier = Modifier
                            .padding(top = BadgerSpacing.cardGap)
                            .padding(horizontal = BadgerSpacing.lg),
                    )
                }
                if (hceState.receiving) {
                    item(key = "hce_receiving") {
                        HceReceivingHint(
                            onCancel = { activeHceHandler?.let(onHceCancelReceive) },
                            modifier = Modifier
                                .padding(top = BadgerSpacing.cardGap)
                                .padding(horizontal = BadgerSpacing.lg),
                        )
                    }
                }
                hceState.outcome?.let { outcome ->
                    item(key = "hce_outcome") {
                        HceIncomingRow(
                            outcome = outcome,
                            saving = hceState.saving,
                            onSave = onHceSave,
                            onDismiss = onHceDismiss,
                            modifier = Modifier
                                .padding(top = BadgerSpacing.cardGap)
                                .padding(horizontal = BadgerSpacing.lg),
                        )
                    }
                }
            }
        }
    }

    // 出示二维码弹层：与联系人分享共用 QrShareDialog
    if (showQrExpanded) {
        QrShareDialog(
            name = uiState.profile?.name ?: "?",
            avatarUrl = null,
            avatarPath = avatarPath,
            platforms = sharePlatforms,
            onDismiss = { showQrExpanded = false },
            paneTitle = "我的二维码",
            initialPlatformIndex = uiState.selectedPlatformIndex,
        )
    }

    // 图片裁剪对话框
    if (showCropDialog && cropSourceUri != null) {
        ImageCropDialog(
            imageUri = cropSourceUri!!,
            onConfirm = onCropConfirm,
            onDismiss = { showCropDialog = false; cropSourceUri = null }
        )
    }

    // NFC 写入对话框
    if (uiState.showNfcWriteDialog) {
        NfcWriteDialog(
            state = uiState.nfcWriteState,
            message = uiState.nfcWriteMessage,
            shortUrl = uiState.shortUrl,
            nfcSupported = uiState.nfcSupported,
            isShortLinkConfigured = ShortLinkService.isConfigured(context) || !isDeveloperMode(context),
            onDismiss = {
                onDismissNfcWriteDialog(nfcHandler)
            },
            onRetry = {
                if (NfcHelper.isWriting) nfcHandler.stopWriting()
                NfcHelper.writeResult.value // reset
                onStartNfcWrite(nfcHandler)
            },
            onOpenNfcSettings = { NfcHelper.openNfcSettings(context) },
            onOpenShortLinkSettings = {
                onDismissNfcWriteDialog(nfcHandler)
                onNavigateToSettings()
            }
        )
    }
}
