package top.mcxiafeng.badger.pages.settings

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.mcxiafeng.badger.BuildConfig
import top.mcxiafeng.badger.domain.AppUpdateChannels
import top.mcxiafeng.badger.pages.update.AppUpdateViewModel
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.navigation.SettingsPage as SettingsPageRoute
import top.yukonga.miuix.kmp.basic.IconButton
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.mcxiafeng.badger.ui.components.mergePagePadding
import top.mcxiafeng.badger.ui.glass.scrollTopFade
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private const val TAG = "SettingsPageTester"
private val regularSettingsWidth = BadgerSize.minimumTouchTarget * 6

@Composable
internal fun compactSettingsWindow() =
    LocalWindowInfo.current.containerDpSize.width < regularSettingsWidth * LocalDensity.current.fontScale

internal data class SettingsViewport(val modifier: Modifier, val contentPadding: PaddingValues)

/** 表单避开标题与系统按键；短设置首页在常规窗口保留全屏滚动。 */
@Composable
internal fun settingsViewport(chrome: PaddingValues, mainPage: Boolean = false): SettingsViewport = if (!mainPage || compactSettingsWindow()) {
    SettingsViewport(Modifier.padding(chrome).consumeWindowInsets(chrome), PaddingValues())
} else SettingsViewport(Modifier, chrome)

@Composable
fun SettingsPage(
    onBack: () -> Unit,
    onNavigateToSubPage: (SettingsPageRoute) -> Unit,
    onNavigateToServerAddresses: () -> Unit,
    configuredServerUrl: String? = null,
    // 必须显式传入 App 根创建的实例：entry 内 hiltViewModel() 拿不到 App 根的更新弹窗宿主
    updateViewModel: AppUpdateViewModel,
    completionPreferences: (@Composable () -> Unit)? = null,
) {
    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    LaunchedEffect(Unit) {
        Log.d(TAG, "Full settings viewport; shared Todo top effects; extraTopInsetDp=${BadgerSpacing.settingsContentTopOffset.value}")
    }
    Scaffold(topBar = {
        TopAppBar(title = "设置", scrollBehavior = scrollBehavior, navigationIcon = {
            IconButton(onClick = {
                Log.d(TAG, "返回设置页来源")
                onBack()
            }, modifier = Modifier.size(BadgerSize.minimumTouchTarget)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        })
    }) { innerPadding ->
        SettingsList(
            onNavigateToSubPage = onNavigateToSubPage,
            onNavigateToServerAddresses = onNavigateToServerAddresses,
            configuredServerUrl = configuredServerUrl,
            updateViewModel = updateViewModel,
            completionPreferences = completionPreferences,
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            chromePadding = innerPadding,
        )
    }
}

@Composable
private fun SettingsList(
    onNavigateToSubPage: (SettingsPageRoute) -> Unit,
    onNavigateToServerAddresses: () -> Unit,
    configuredServerUrl: String?,
    updateViewModel: AppUpdateViewModel,
    completionPreferences: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    chromePadding: PaddingValues = PaddingValues(),
) {
    val viewport = settingsViewport(chromePadding, mainPage = true)
    LazyColumn(
        modifier = modifier.then(viewport.modifier).fillMaxSize().scrollTopFade(),
        contentPadding = mergePagePadding(viewport.contentPadding,
            PaddingValues(start = BadgerSpacing.md, end = BadgerSpacing.md,
                top = BadgerSpacing.sm + BadgerSpacing.settingsContentTopOffset, bottom = BadgerSpacing.sm)),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.cardGap),
    ) {
        item(key = "server_card") {
            Card(insideMargin = PaddingValues()) {
                ArrowPreference(
                    title = "连接地址",
                    summary = configuredServerUrl ?: "尚未配置服务器",
                    onClick = {
                        Log.d(TAG, "打开连接地址")
                        onNavigateToServerAddresses()
                    },
                )
            }
        }
        item(key = "card_tools_card") {
            Card(insideMargin = PaddingValues()) {
                SettingsEntry("NFC 设置", "配置 NFC 碰一碰", SettingsPageRoute.NfcSettings, onNavigateToSubPage)
                completionPreferences?.invoke()
                SettingsEntry("AI 配置", "拍照识别名片 + 联系人标签推荐", SettingsPageRoute.AiOcr, onNavigateToSubPage)
                SettingsEntry("高德地图配置", "可选的联网行政区划查询", SettingsPageRoute.Gaode, onNavigateToSubPage)
            }
        }
        item(key = "general_card") {
            Card(insideMargin = PaddingValues()) {
                SettingsEntry("UI 设置", "导航栏样式与效果", SettingsPageRoute.UiSettings, onNavigateToSubPage)
                UpdateReminderSwitch(updateViewModel)
            }
        }
    }
}

/** 更新提醒总开关：关闭后启动时不再自动检查与弹窗提醒（连网络请求一并跳过），手动检查不受影响。 */
@Composable
private fun UpdateReminderSwitch(viewModel: AppUpdateViewModel) {
    if (BuildConfig.CHANNEL == AppUpdateChannels.DEN) return
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SwitchPreference(
        title = "更新提醒",
        summary = "关闭后不再自动提醒，仍可手动检查",
        checked = !state.muted,
        onCheckedChange = { enabled -> viewModel.setReminderMuted(!enabled) },
    )
}

@Composable
private fun SettingsEntry(
    title: String,
    summary: String,
    page: SettingsPageRoute,
    onNavigate: (SettingsPageRoute) -> Unit,
) {
    ArrowPreference(title = title, summary = summary, onClick = {
        Log.d(TAG, "打开设置子页面：$page")
        onNavigate(page)
    })
}

