package top.mcxiafeng.badger.pages.settings

import android.util.Log
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.runtime.Composable
import top.mcxiafeng.badger.pages.update.AppUpdateViewModel
import top.mcxiafeng.badger.ui.navigation.SettingsPage

private const val TAG = "SettingsSubPage"

@Composable
fun SettingsSubPage(
    page: SettingsPage,
    onBack: () -> Unit,
    onNavigateToSubPage: (SettingsPage) -> Unit,
    devMode: Boolean = false,
    onDevModeChange: (Boolean) -> Unit = {},
    backupViewModel: AboutBackupViewModel = hiltViewModel(),
    // 必须显式传入：Miuix NavDisplay 每个 entry 有独立 ViewModelStore，
    // 页面内默认 hiltViewModel() 会拿到与 App 根更新弹窗宿主不同的实例
    updateViewModel: AppUpdateViewModel,
) {
    Log.d(TAG, "SettingsSubPage: page=$page")
    when (page) {
        is SettingsPage.NfcSettings -> NfcSettingsPage(onBack)
        is SettingsPage.AiOcr -> AiOcrSettingsPage(onBack)
        is SettingsPage.Gaode -> GaodeSettingsPage(onBack)
        is SettingsPage.UiSettings -> UiSettingsPage(onBack)
        is SettingsPage.About -> AboutPage(
            onBack, onNavigateToSubPage, devMode, onDevModeChange, backupViewModel, updateViewModel,
        )
        is SettingsPage.OpenSourceLicense -> OpenSourceLicensePage(onBack)
        is SettingsPage.AppLog -> LogViewerPage(onBack)
        is SettingsPage.ContactUs -> ContactUsPage(onBack)
        is SettingsPage.TagManager -> TagManagerSettingsPage(onBack)
    }
}
