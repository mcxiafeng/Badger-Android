package top.mcxiafeng.badger.pages.social

import android.graphics.Bitmap
import android.nfc.Tag
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import top.mcxiafeng.badger.ui.LocalFloatingBarBottomPadding
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.delay
import top.mcxiafeng.badger.nfc.hce.BadgerExchangePayload
import top.mcxiafeng.badger.nfc.hce.HomeNfcReception
import top.mcxiafeng.badger.nfc.hce.Type4Ndef
import top.mcxiafeng.badger.pages.account.AccountViewModel
import top.mcxiafeng.badger.pages.account.needsAccountLogin
import top.mcxiafeng.badger.pages.person.contact.platformItemMotion
import top.mcxiafeng.badger.ui.components.BadgerFloatingActionButton
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.mcxiafeng.badger.ui.glass.GlassActionGroup
import top.mcxiafeng.badger.ui.glass.PageActionBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.mcxiafeng.badger.utils.Methods
import top.mcxiafeng.badger.ui.components.QrShareDialog
import top.mcxiafeng.badger.ui.glass.scrollTopFade

private const val INCOMING_FEEDBACK_MS = 5_000L

@Composable
private fun rememberHomePlatformPager(uiState: SocialUiState): PagerState = rememberPagerState(
    initialPage = uiState.selectedPlatformIndex.coerceIn(0, uiState.platforms.size),
    pageCount = { uiState.platforms.size + 1 },
)

/** 首页名片与交换入口。云账号会话失效时，顶栏可发起重新登录。 */
@Composable
fun SocialRoute(
    accountSync: AccountViewModel,
    isActive: Boolean = true,
    onNavigateToAddPlatform: () -> Unit = {},
    onReauthenticate: () -> Unit = {},
    onNavigateToProfile: () -> Unit = {},
    isHomeActiveNow: () -> Boolean = { isActive },
) {
    val viewModel: SocialViewModel = hiltViewModel()
    val hceViewModel: HceViewModel = hiltViewModel()
    val writeViewModel: NfcWriteViewModel = hiltViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val hceState by hceViewModel.uiState.collectAsStateWithLifecycle()
    val accountState by accountSync.state.collectAsStateWithLifecycle()
    val syncProgress by accountSync.progress.collectAsStateWithLifecycle()
    val needsRelogin = !accountState.local && needsAccountLogin(syncProgress.message)
    val platformPager = rememberHomePlatformPager(uiState)
    val backgroundPicker = rememberCardBackgroundPicker(viewModel::updateCardImage)
    val writeTarget by writeViewModel.writeTarget.collectAsStateWithLifecycle()
    fun isWriteTargetCurrent(target: NfcWriteViewModel.WriteTarget): Boolean {
        val current = viewModel.uiState.value
        val page = platformPager.currentPage
        val platform = current.platforms.getOrNull(page) ?: return false
        return isHomeActiveNow() && !platformPager.isScrollInProgress && page == current.selectedPlatformIndex &&
            platform.first == target.platformKey && platform.second.jumpLink == target.url
    }
    val currentPlatform = uiState.platforms.getOrNull(platformPager.currentPage)
    LaunchedEffect(writeTarget, isActive, platformPager.isScrollInProgress, currentPlatform) {
        val target = writeTarget ?: return@LaunchedEffect
        if (target.visible && !isWriteTargetCurrent(target) &&
            writeViewModel.state.value.phase != NfcWriteViewModel.Phase.Verify
        ) {
            Log.d("SocialPageTester", "平台离开原写卡目标，撤销写入授权")
            writeViewModel.closeWriteTarget(userRequested = false)
        }
    }
    SocialScreen(
        uiState = uiState,
        platformPagerState = platformPager,
        isHomeActiveNow = isHomeActiveNow,
        isActive = isActive,
        reloginWarning = needsRelogin,
        onReauthenticate = onReauthenticate,
        onSelectPlatform = viewModel::selectPlatform,
        hceState = hceState,
        onBadgerShare = { tag, window ->
            val current = viewModel.uiState.value
            val page = platformPager.currentPage
            val platform = current.platforms.getOrNull(page)
            val stable = !platformPager.isScrollInProgress && page == current.selectedPlatformIndex
            val canReply = stable && (platform != null || current.platforms.isEmpty())
            hceViewModel.receiveShare(tag, window, platform?.second?.jumpLink,
                current.profile?.name, current.profile?.bio) {
                canReply && !platformPager.isScrollInProgress && platformPager.currentPage == page &&
                    viewModel.uiState.value.platforms.getOrNull(page) == platform
            }
        },
        onHceClearMessage = hceViewModel::clearMessage,
        onHceClearIncomingMessage = hceViewModel::clearIncomingMessage,
        onHceCancelReceive = hceViewModel::cancelReceive,
        onOpenNfcWrite = { key ->
            val current = viewModel.uiState.value
            val selected = current.platforms.getOrNull(current.selectedPlatformIndex)
            val source = selected?.takeIf { it.first == key }?.second?.jumpLink
                ?.takeIf(BadgerExchangePayload::isShareUrl)
            val target = source?.let { NfcWriteViewModel.WriteTarget(key, it) }
            if (writeTarget == null && target != null && isWriteTargetCurrent(target)) {
                hceViewModel.cancelReceive()
                writeViewModel.openWriteTarget(target)
            }
        },
        onCloseNfcWrite = { writeViewModel.closeWriteTarget(userRequested = true) },
        writeFace = writeTarget?.takeIf { it.visible }?.let { target ->
            val face: @Composable (Boolean) -> Unit = { active ->
                HomeNfcWriteFace(writeViewModel, target.platformKey, target.url, active,
                    onClose = { writeViewModel.closeWriteTarget(userRequested = true) }) { isWriteTargetCurrent(target) }
            }
            face
        },
        onResumeNfcWrite = writeTarget?.takeUnless { it.visible }?.let {
            {
                hceViewModel.cancelReceive()
                writeViewModel.resumeWriteTarget()
            }
        },
        onHceSave = hceViewModel::saveIncoming,
        onHceDismiss = hceViewModel::dismissIncoming,
        onHceResume = hceViewModel::refreshHardware,
        onNavigateToAddPlatform = onNavigateToAddPlatform,
        onNavigateToProfile = onNavigateToProfile,
        onPickCardBackground = backgroundPicker.open,
        isCroppingCardBackground = backgroundPicker.isCropping,
        onLoadPlatformProfile = viewModel::loadPlatformProfile
    )
}

@Composable
internal fun SocialScreen(
    uiState: SocialUiState,
    isActive: Boolean = true,
    reloginWarning: Boolean = false,
    onReauthenticate: () -> Unit = {},
    onSelectPlatform: (Int) -> Unit = {},
    hceState: HceViewModel.HceUiState = HceViewModel.HceUiState(),
    onHceCancelReceive: () -> Unit = {},
    onBadgerShare: ((Tag, HomeNfcReception.Window) -> Boolean)? = null,
    onHceClearMessage: () -> Unit = {},
    onHceClearIncomingMessage: (String) -> Unit = {},
    onHceSave: (String) -> Unit = {},
    onHceDismiss: (String) -> Unit = {},
    onHceResume: () -> Unit = {},
    onNavigateToAddPlatform: () -> Unit = {},
    onNavigateToProfile: (() -> Unit)? = null,
    onPickCardBackground: (() -> Unit)? = null,
    isCroppingCardBackground: Boolean = false,
    onOpenNfcWrite: (String) -> Unit = {},
    onCloseNfcWrite: () -> Unit = {},
    writeFace: (@Composable (Boolean) -> Unit)? = null,
    onResumeNfcWrite: (() -> Unit)? = null,
    onLoadPlatformProfile: (String) -> Unit = {},
    platformPagerState: PagerState = rememberHomePlatformPager(uiState),
    isHomeActiveNow: () -> Boolean = { isActive },
) {
    LaunchedEffect(hceState.incomingMessage) {
        val feedback = hceState.incomingMessage ?: return@LaunchedEffect
        delay(INCOMING_FEEDBACK_MS)
        onHceClearIncomingMessage(feedback)
    }
    val context = LocalContext.current
    val activity = LocalActivity.current
    LaunchedEffect(isActive, uiState.cardImageError) {
        if (isActive) uiState.cardImageError?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }
    var qrPlatformKey by remember { mutableStateOf<String?>(null) }
    val showQrExpanded = qrPlatformKey != null
    var showCardMenu by remember { mutableStateOf(false) }
    var cardBitmap by remember { mutableStateOf<Bitmap?>(null) }
    val cardImagePath = uiState.profile?.cardImagePath
    LaunchedEffect(cardImagePath) {
        cardBitmap = Methods.loadBackgroundBitmap(cardImagePath, context)
        Log.d("SocialPageTester", "名片背景按需读取完成")
    }

    val centeredPlatform = uiState.platforms.getOrNull(platformPagerState.currentPage)
    val showHce = hceState.supported && uiState.profile != null
    val ownCard = uiState.profile?.takeIf { showHce && uiState.platforms.isEmpty() && it.name.isNotBlank() }
    val isAddPage = centeredPlatform == null && ownCard == null
    val platformReady = !platformPagerState.isScrollInProgress &&
        (isAddPage || platformPagerState.currentPage == uiState.selectedPlatformIndex)
    val showExchangeFace = hceState.receiving || hceState.message != null
    val canExchange = isActive && showHce && !isAddPage && platformReady
    val showNfcMark = showHce && !isAddPage && hceState.nfcOn
    LaunchedEffect(showNfcMark) {
        Log.d("SocialPageTester", "右上角碰一碰标识可见=$showNfcMark")
    }
    val sharePlatforms = remember(uiState.platforms, uiState.platformProfiles, uiState.profile) { uiState.sharePlatforms() }
    val qrIndex = sharePlatforms.indexOfFirst { it.key == qrPlatformKey }
    val writeKey = centeredPlatform?.takeIf {
        isActive && platformReady && (showHce || NfcHelper.isNfcSupported(context)) &&
            BadgerExchangePayload.isShareUrl(it.second.jumpLink)
    }?.first
    val platformUrl = centeredPlatform?.second?.jumpLink
    val ndefUrl = remember(platformUrl) { platformUrl?.takeIf { Type4Ndef.linkFile(it) != null } }
    val standbyEnabled = isActive && writeFace == null && !showQrExpanded && !showCardMenu && !isCroppingCardBackground
    val shareAvailable = standbyEnabled && canExchange && !hceState.receiving
    val nfcSend = rememberHomeNfcSend(shareAvailable, platformPagerState.currentPage, centeredPlatform?.first, ndefUrl, hceState.nfcOn)
    val activeAttempt = nfcSend.attempt
    val activeSend = activeAttempt?.request
    val currentSend by rememberUpdatedState(nfcSend)
    var readerModeFailure by remember(standbyEnabled, activeSend, hceState.nfcOn) { mutableStateOf(false) }
    LaunchedEffect(readerModeFailure) {
        if (readerModeFailure) {
            delay(INCOMING_FEEDBACK_MS)
            readerModeFailure = false
        }
    }
    val sendCard = {
        val name = uiState.profile?.name?.takeIf { it.isNotBlank() } ?: uiState.cardContentFor(centeredPlatform?.first).name
        nfcSend.open(platformPagerState.currentPage, centeredPlatform?.first,
            BadgerExchangePayload(name, uiState.profile?.bio, ndefUrl), hceState.nfcOn)
    }
    val openWrite: (() -> Unit)? = writeKey?.takeIf { onResumeNfcWrite == null }?.let { key -> { onOpenNfcWrite(key) } }
    val dismissCardMenu = { showCardMenu = false }
    val openCardMenu: (() -> Unit)? = if ((onNavigateToProfile != null || onPickCardBackground != null) &&
        isActive && platformReady && (!isAddPage || uiState.platforms.isEmpty()) && uiState.profile != null
    ) {
        {
            showCardMenu = true
            Log.d("SocialPageTester", "打开名片操作菜单")
        }
    } else null

    LaunchedEffect(isActive, platformReady, centeredPlatform?.first) {
        showCardMenu = false
        if (!isActive) qrPlatformKey = null
    }
    LaunchedEffect(showQrExpanded, qrIndex) {
        if (qrIndex < 0) qrPlatformKey = null
    }

    val closeFace = when {
        writeFace != null -> onCloseNfcWrite
        activeSend != null -> nfcSend::close
        hceState.receiving -> onHceCancelReceive
        showExchangeFace -> onHceClearMessage
        else -> null
    }
    BackHandler(enabled = isActive && !showQrExpanded && closeFace != null) { closeFace?.invoke() }
    if (isActive && activity != null) {
        LifecycleResumeEffect(activity) {
            onHceResume()
            onPauseOrDispose {
                currentSend.close()
                onHceCancelReceive()
            }
        }
    }

    val cardContent = ownCard?.let { SocialCardContent(it.name, it.bio) } ?: uiState.cardContentFor(centeredPlatform?.first)
    LaunchedEffect(centeredPlatform?.first, centeredPlatform?.second?.jumpLink) {
        if (hceState.receiving) {
            Log.d("SocialPageTester", "平台切换，结束当前碰一碰及写卡授权")
            onHceCancelReceive()
        }
        Log.d("SocialPageTester", "Business card page changed: platform=${centeredPlatform?.first ?: "add"}")
        centeredPlatform?.first?.let(onLoadPlatformProfile)
    }

    Scaffold(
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
            BadgerFloatingActionButton(
                onClick = {
                    val selectedKey = uiState.platforms.getOrNull(uiState.selectedPlatformIndex)?.first
                    val platform = sharePlatforms.firstOrNull { it.key == selectedKey } ?: sharePlatforms.firstOrNull()
                    if (platform == null) {
                        Log.d("SocialPageTester", "二维码浮钮点击，暂无可分享的平台")
                        Toast.makeText(context, "请先添加平台", Toast.LENGTH_SHORT).show()
                    } else {
                        if (hceState.receiving) onHceCancelReceive()
                        nfcSend.close()
                        Log.d("SocialPageTester", "二维码浮钮打开分享 key=${platform.key}")
                        qrPlatformKey = platform.key
                    }
                },
                modifier = Modifier.padding(bottom = LocalFloatingBarBottomPadding.current),
                icon = Icons.Filled.QrCode2,
                contentDescription = "出示二维码",
            )
        },
    ) { paddingValues ->
        val floatingBarBottomPadding = LocalFloatingBarBottomPadding.current
        LazyColumn(
            contentPadding = PaddingValues(
                top = paddingValues.calculateTopPadding() + BadgerSpacing.md + BadgerSpacing.scrollContentTopGap,
                bottom = paddingValues.calculateBottomPadding() + floatingBarBottomPadding
            ),
            modifier = Modifier.fillMaxSize().scrollTopFade()
        ) {
            item(key = "business_card") {
                Box {
                    BlueBusinessCard(
                        cardBitmap = cardBitmap,
                        profileName = cardContent.name,
                        profileBio = cardContent.signature,
                        profileLoaded = uiState.profile != null,
                        tapLabel = when {
                            isAddPage -> "添加平台"
                            canExchange -> "发起碰一碰"
                            else -> "打开名片操作"
                        },
                        onTap = when {
                            !isActive || !platformReady || uiState.profile == null -> null
                            isAddPage -> onNavigateToAddPlatform
                            canExchange -> sendCard
                            else -> openCardMenu
                        },
                        showNfcMark = showNfcMark,
                        onMenu = openCardMenu,
                        exchangeFace = when {
                            writeFace != null -> ({ writeFace(isActive && !showQrExpanded) })
                            activeAttempt != null -> ({
                                HceSendFace(activeAttempt.phase,
                                    nfcOn = hceState.nfcOn, accepting = hceState.accepting,
                                    onEnableNfc = { NfcHelper.openNfcSettings(context) },
                                    onRetry = { nfcSend.retry(activeAttempt.request) }, onBack = nfcSend::close)
                            })
                            showExchangeFace -> ({
                                HceExchangeFace(hceState, isActive && !showQrExpanded, onHceClearMessage)
                            })
                            else -> null
                        },
                    )
                    if (openCardMenu != null && writeFace == null && activeSend == null && !showExchangeFace) {
                        BusinessCardMenu(
                            show = showCardMenu,
                            onDismiss = dismissCardMenu,
                            onWrite = openWrite,
                            onViewProfile = onNavigateToProfile,
                            onPickBackground = onPickCardBackground?.takeUnless { uiState.savingCardImage },
                            hasBackground = !cardImagePath.isNullOrBlank(),
                        )
                    }
                }
            }

            hceState.contact?.let { contact ->
                item(key = "hce_outcome_${contact.id}") {
                    HceIncomingRow(
                        contact = contact,
                        saving = hceState.saving,
                        onSave = { onHceSave(contact.id) },
                        onDismiss = { onHceDismiss(contact.id) },
                        modifier = platformItemMotion()
                            .padding(horizontal = BadgerSpacing.lg).padding(bottom = BadgerSpacing.cardGap),
                    )
                }
            }

            hceState.incomingMessage?.let { message ->
                item(key = "hce_incoming_feedback") {
                    HceIncomingFeedback(message, Modifier.padding(horizontal = BadgerSpacing.lg))
                }
            }

            if (readerModeFailure) {
                item(key = "nfc_reader_failure") {
                    HceIncomingFeedback("无法启动 NFC 读卡，请重新进入首页再试。", Modifier.padding(horizontal = BadgerSpacing.lg))
                }
            }

            if (onResumeNfcWrite != null && writeFace == null && !showExchangeFace) {
                item(key = "nfc_write_verification") {
                    Box(Modifier.padding(horizontal = BadgerSpacing.lg)) {
                        CardTextAction("核对上次写卡", onResumeNfcWrite)
                    }
                }
            }

            item {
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
        }
    }

    key(activeSend) {
        HomeNfcStandby(
            enabled = standbyEnabled && activeAttempt?.phase != HomeNfcSend.Phase.Failed,
            onNfcStateChanged = onHceResume,
            isActiveNow = { isHomeActiveNow() && qrPlatformKey == null && !showCardMenu },
            outbound = {
                nfcSend.outbound(activeSend, platformPagerState.currentPage, centeredPlatform?.first, ndefUrl,
                    stable = shareAvailable && isHomeActiveNow() && !platformPagerState.isScrollInProgress)
            },
            onBadgerShare = { tag, window -> nfcSend.request == null && onBadgerShare?.invoke(tag, window) == true },
            sending = activeSend?.nfcOn == true && hceState.nfcOn,
            accepting = hceState.accepting,
            onModeFailure = {
                if (activeSend == null && nfcSend.request == null && isHomeActiveNow() && hceState.nfcOn) {
                    readerModeFailure = true
                    Log.d("SocialPageTester", "显示首页 NFC 读卡启动失败提示")
                }
            },
            onSendPrepared = { success -> activeSend?.let { nfcSend.onPrepared(it, success) } },
        )
    }

    if (isActive && qrIndex >= 0) {
        QrShareDialog(
            name = uiState.profile?.name ?: "?",
            avatarUrl = null,
            avatarPath = uiState.profile?.avatarPath,
            platforms = sharePlatforms,
            onDismiss = { qrPlatformKey = null },
            paneTitle = "我的二维码",
            initialPlatformIndex = qrIndex,
        )
    }
}
