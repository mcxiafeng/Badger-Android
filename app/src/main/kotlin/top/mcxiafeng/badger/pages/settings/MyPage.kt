package top.mcxiafeng.badger.pages.settings

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import top.mcxiafeng.badger.ui.designsystem.continuousClip as clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.mcxiafeng.badger.data.AppearanceMode
import top.mcxiafeng.badger.data.UserProfile
import top.mcxiafeng.badger.ui.LocalFloatingBarBottomPadding
import top.mcxiafeng.badger.ui.components.ContactAvatar
import top.mcxiafeng.badger.ui.components.PlatformIcon
import top.mcxiafeng.badger.ui.components.SkeletonBox
import top.mcxiafeng.badger.ui.components.rememberSkeletonDelayVisible
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.IconButton
import top.mcxiafeng.badger.ui.glass.PageActionBar
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.scrollTopFade
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val TAG = "MyPageTester"

/**
 * 页头身份区（参考图对齐）：无色块、无卡片——大头像 + 大姓名 + 签名 + 平台概览
 * 直接放在页面背景上，靠大元素与留白建立层级；整块可点进入名片编辑。
 * 账号降级为下方标准设置行，不占头部。
 */

/** 页头大头像尺寸：参考图的大头像观感，比常规列表头像（40dp）大一档 */
private val HEADER_AVATAR_SIZE = 72.dp

/** 页头平台概览行：图标尺寸与最多展示数，超出折叠为 +N */
private const val HEADER_PLATFORM_ICON_SIZE = 18f
private const val HEADER_PLATFORM_MAX_ICONS = 4

/** 空白名片占位头像底色浓度 */
private const val HEADER_EMPTY_AVATAR_ALPHA = 0.12f

/** 页头骨架文字块尺寸（资料未到达的慢加载窗口） */
private val HEADER_SKELETON_TITLE_WIDTH = 96.dp
private val HEADER_SKELETON_TITLE_HEIGHT = 18.dp
private val HEADER_SKELETON_SUB_WIDTH = 140.dp
private val HEADER_SKELETON_SUB_HEIGHT = 12.dp

@Composable
fun MyRoute(
    onSettings: () -> Unit,
    onAccount: () -> Unit,
    onEditProfile: () -> Unit,
    onEditProfileInfo: () -> Unit,
    onOpenAvatar: () -> Unit,
    onAddPlatform: () -> Unit,
    onManageCollections: () -> Unit,
    onManageTags: () -> Unit,
    onAbout: () -> Unit,
) {
    val viewModel: SettingsViewModel = hiltViewModel()
    val appearanceViewModel: AppearanceViewModel = hiltViewModel()
    val accountState by viewModel.accountState.collectAsStateWithLifecycle()
    val profile by viewModel.profileState.collectAsStateWithLifecycle()
    val appearanceState by appearanceViewModel.uiState.collectAsStateWithLifecycle()
    MyPage(
        accountState, profile, onSettings, onAccount, onEditProfile, onEditProfileInfo,
        onOpenAvatar, onAddPlatform, onManageCollections, onManageTags, onAbout,
        appearanceState, appearanceViewModel::setMode, appearanceViewModel::setAccent,
    )
}

@Composable
internal fun MyPage(
    accountState: SettingsAccountState,
    profile: UserProfile? = null,
    onSettings: () -> Unit = {},
    onAccount: () -> Unit = {},
    onEditProfile: () -> Unit = {},
    onEditProfileInfo: () -> Unit = {},
    onOpenAvatar: () -> Unit = {},
    onAddPlatform: () -> Unit = {},
    onManageCollections: () -> Unit = {},
    onManageTags: () -> Unit = {},
    onAbout: () -> Unit = {},
    appearanceState: AppearanceUiState = AppearanceUiState(),
    onAppearanceModeChange: (AppearanceMode) -> Unit = {},
    onAppearanceAccentChange: (Long) -> Unit = {},
) {
    Scaffold(topBar = { MyTopBar(appearanceState, onAppearanceModeChange, onSettings) }) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier.widthIn(max = BadgerSize.contentMaxWidth).fillMaxSize().scrollTopFade(),
                contentPadding = PaddingValues(
                    start = BadgerSpacing.md, end = BadgerSpacing.md,
                    top = innerPadding.calculateTopPadding() + BadgerSpacing.sm + BadgerSpacing.scrollContentTopGap,
                    bottom = BadgerSpacing.sm + innerPadding.calculateBottomPadding() + LocalFloatingBarBottomPadding.current,
                ),
                verticalArrangement = Arrangement.spacedBy(BadgerSpacing.cardGap),
            ) {
                item(key = "profile_header") {
                    ProfileHeader(
                        profile,
                        onEditProfile = onEditProfile,
                        onEditProfileInfo = onEditProfileInfo,
                        onOpenAvatar = onOpenAvatar,
                        onAddPlatform = onAddPlatform,
                    )
                }
                item(key = "account") {
                    Card(insideMargin = PaddingValues()) {
                        AccountEntry(accountState, onAccount)
                    }
                }
                item(key = "organize") {
                    Card(insideMargin = PaddingValues()) {
                        MyEntry("名片夹管理", Icons.Outlined.CreditCard, onManageCollections)
                        MyEntry("标签管理", Icons.AutoMirrored.Outlined.Label, onManageTags)
                    }
                }
                item(key = "appearance") {
                    AppearanceSettings(appearanceState, onAppearanceAccentChange)
                }
                item(key = "about_card") {
                    Card(insideMargin = PaddingValues()) {
                        MyEntry("关于 Badger", Icons.Outlined.Info, onAbout)
                    }
                }
            }
        }
    }
}

@Composable
private fun MyTopBar(
    appearance: AppearanceUiState,
    onAppearanceModeChange: (AppearanceMode) -> Unit,
    onSettings: () -> Unit,
) {
    PageActionBar(title = "我的", actions = {
        // 跟随系统时按当前生效主题取反，点按即在深浅两档间互切。
        val dark = when (appearance.appearance.mode) {
            AppearanceMode.Dark -> true
            AppearanceMode.Light -> false
            AppearanceMode.System -> isSystemInDarkTheme()
        }
        IconButton(onClick = {
            val target = if (dark) AppearanceMode.Light else AppearanceMode.Dark
            Log.d(TAG, "从我的页面切换深浅模式：${target.label}")
            onAppearanceModeChange(target)
        }, modifier = Modifier.size(BadgerSize.minimumTouchTarget)) {
            Icon(
                imageVector = if (dark) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                contentDescription = if (dark) "切换浅色模式" else "切换深色模式",
            )
        }
        IconButton(onClick = {
            Log.d(TAG, "从我的页面打开设置")
            onSettings()
        }, modifier = Modifier.size(BadgerSize.minimumTouchTarget)) {
            Icon(Icons.Outlined.Settings, contentDescription = "设置")
        }
    })
}

@Composable
private fun MyEntry(title: String, icon: ImageVector, onClick: () -> Unit) {
    ArrowPreference(
        title = title,
        startAction = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.padding(end = BadgerSpacing.md),
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        },
        onClick = {
            Log.d(TAG, "从我的页面打开$title")
            onClick()
        },
    )
}

/**
 * 页头身份区：大头像 + 大姓名 + 签名 + 平台概览，无任何背景装饰。
 * 头像直达头像页（查看/更换/清空），姓名区直达详情页同款信息编辑页，箭头进名片详情页，平台行直达添加平台。
 */
@Composable
private fun ProfileHeader(
    profile: UserProfile?,
    onEditProfile: () -> Unit,
    onEditProfileInfo: () -> Unit,
    onOpenAvatar: () -> Unit,
    onAddPlatform: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(
                start = BadgerSpacing.lg, end = BadgerSpacing.md,
                top = BadgerSpacing.xl, bottom = BadgerSpacing.lg,
            ),
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            profile == null -> ProfileHeaderSkeleton(Modifier.weight(1f))
            profile.name.isBlank() -> ProfileEmptyIdentity(Modifier.weight(1f), onEditProfile)
            else -> {
                // 头像独立可点：直达头像页（查看原图/更换/清空）；clip 在 clickable 外层，反馈随圆形裁剪
                Box(
                    modifier = Modifier.size(HEADER_AVATAR_SIZE).clip(CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "编辑头像") {
                            Log.d(TAG, "从页头头像打开头像页")
                            onOpenAvatar()
                        }
                        .semantics { contentDescription = "我的头像" },
                ) {
                    ContactAvatar(
                        name = profile.name,
                        avatarPath = profile.avatarPath,
                        size = HEADER_AVATAR_SIZE.value.toInt(),
                    )
                }
                Column(Modifier.weight(1f)) {
                    // 姓名与签名独立可点：直达详情页同款信息编辑页
                    Column(
                        modifier = Modifier.clickable(role = Role.Button, onClickLabel = "编辑名片资料") {
                            Log.d(TAG, "从页头姓名打开信息编辑页")
                            onEditProfileInfo()
                        },
                        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs),
                    ) {
                        Text(
                            text = profile.name,
                            style = MiuixTheme.textStyles.title2,
                            color = MiuixTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!profile.bio.isNullOrBlank()) {
                            Text(
                                text = profile.bio,
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.height(BadgerSpacing.xs))
                    HeaderPlatformRow(profile, onAddPlatform)
                }
            }
        }
        // 箭头进名片详情页；48dp 热区居中
        Box(
            modifier = Modifier.size(BadgerSize.minimumTouchTarget)
                .clickable(role = Role.Button, onClickLabel = "查看名片") {
                    Log.d(TAG, "从页头箭头打开名片详情页")
                    onEditProfile()
                }
                .semantics { contentDescription = "查看名片" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        }
    }
}

/** 页头平台概览行：主题色小圆标 + 超出折叠为 +N，整行独立可点直达添加平台 */
@Composable
private fun HeaderPlatformRow(profile: UserProfile, onAddPlatform: () -> Unit) {
    val keys = profile.platforms?.keys.orEmpty()
    if (keys.isEmpty()) return
    val shown = keys.take(HEADER_PLATFORM_MAX_ICONS)
    val overflow = keys.size - shown.size
    Row(
        modifier = Modifier
            .heightIn(min = BadgerSize.minimumTouchTarget)
            .clickable(role = Role.Button, onClickLabel = "管理平台") {
                Log.d(TAG, "从页头平台行打开添加平台")
                onAddPlatform()
            },
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        shown.forEach { key ->
            PlatformIcon(
                fieldKey = key,
                color = MiuixTheme.colorScheme.primary,
                sizeDp = HEADER_PLATFORM_ICON_SIZE,
                shape = CircleShape,
            )
        }
        if (overflow > 0) {
            Text(
                "+$overflow",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}

/** 名片资料空白：占位头像 + 引导文案，整块可点直达编辑 */
@Composable
private fun ProfileEmptyIdentity(modifier: Modifier = Modifier, onEditProfile: () -> Unit) {
    Row(
        modifier
            .clickable(role = Role.Button, onClickLabel = "完善我的名片") {
                Log.d(TAG, "从空白引导打开名片编辑")
                onEditProfile()
            },
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(HEADER_AVATAR_SIZE).clip(CircleShape)
                .background(
                    MiuixTheme.colorScheme.primary.copy(alpha = HEADER_EMPTY_AVATAR_ALPHA)
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Person,
                contentDescription = null,
                modifier = Modifier.size(HEADER_AVATAR_SIZE / 2),
                tint = MiuixTheme.colorScheme.primary,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
            Text(
                "完善我的名片",
                style = MiuixTheme.textStyles.title2,
                color = MiuixTheme.colorScheme.onBackground,
            )
            Text(
                "添加姓名、头像与平台",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}

/** 资料未到达：延迟窗口内以占位撑住高度，超时才亮骨架，避免快查询闪屏 */
@Composable
private fun ProfileHeaderSkeleton(modifier: Modifier = Modifier) {
    if (!rememberSkeletonDelayVisible()) {
        Spacer(modifier.height(HEADER_AVATAR_SIZE))
        return
    }
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SkeletonBox(Modifier.size(HEADER_AVATAR_SIZE).clip(CircleShape))
        Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
            SkeletonBox(
                Modifier.width(HEADER_SKELETON_TITLE_WIDTH)
                    .height(HEADER_SKELETON_TITLE_HEIGHT)
                    .clip(RoundedCornerShape(BadgerRadius.chip))
            )
            SkeletonBox(
                Modifier.width(HEADER_SKELETON_SUB_WIDTH)
                    .height(HEADER_SKELETON_SUB_HEIGHT)
                    .clip(RoundedCornerShape(BadgerRadius.chip))
            )
        }
    }
}

/** 账号入口：标准设置行，summary 实时反映账号状态（本地保存/已登录/需要重新登录） */
@Composable
private fun AccountEntry(account: SettingsAccountState, onAccount: () -> Unit) {
    ArrowPreference(
        title = "账号与同步",
        summary = account.subtitle,
        startAction = {
            Icon(
                imageVector = Icons.Outlined.Sync,
                contentDescription = null,
                modifier = Modifier.padding(end = BadgerSpacing.md),
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        },
        onClick = {
            Log.d(TAG, "从我的页面打开账号与同步")
            onAccount()
        },
    )
}
