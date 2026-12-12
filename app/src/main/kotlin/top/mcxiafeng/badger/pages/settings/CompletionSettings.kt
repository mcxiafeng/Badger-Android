package top.mcxiafeng.badger.pages.settings

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.domain.ContactProfileCompletion
import top.mcxiafeng.badger.ui.components.DialogButtonRow
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import javax.inject.Inject

private const val TAG = "CompletionSettingsViewModelTester"
private const val CONSENT_TITLE = "自动补全联系人资料？"
private const val SERVICE_NOTICE = "开启后，扫码或添加平台会查询昵称和头像。QQ 号发往 xiaoapi.cn 和 qlogo.cn，B 站和 GitHub 账号发往对应平台。"

@HiltViewModel
class CompletionSettingsViewModel @Inject constructor(private val completion: ContactProfileCompletion) : ViewModel() {
    val enabled = completion.enabled
    val pendingChoice = completion.session.prompt
    val hasRemovals = completion.hasRemovals

    fun choose(enabled: Boolean) = completion.session.choose(enabled)

    suspend fun prepareCreated(id: Long): Boolean {
        completion.saved(id, emptyMap())
        return completion.session.isCurrent()
    }

    fun allowRefill() {
        viewModelScope.launch {
            try {
                completion.allowRefill()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.e(TAG, "恢复资料补全失败，类型=${failure.javaClass.simpleName}")
            }
        }
    }
}

@Composable
internal fun CompletionFirstUse(viewModel: CompletionSettingsViewModel) {
    val asking by viewModel.pendingChoice.collectAsStateWithLifecycle()
    if (asking) {
        WindowDialog(show = true, onDismissRequest = { viewModel.choose(false) }) {
            Column(Modifier.fillMaxWidth().semantics { paneTitle = CONSENT_TITLE }.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
                Text(CONSENT_TITLE, Modifier.fillMaxWidth().semantics { heading() },
                    textAlign = TextAlign.Center, style = MiuixTheme.textStyles.title4)
                Text(SERVICE_NOTICE, style = MiuixTheme.textStyles.body1)
                Text("只填空缺。支持 GitHub 公开自介，本机提取其中明确写出的资料。云端标签需单独授权。",
                    style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                DialogButtonRow(negativeText = "不开启", positiveText = "开启",
                    onNegative = { viewModel.choose(false) }, onPositive = { viewModel.choose(true) })
            }
        }
    }
}

@Composable
internal fun CompletionPreferences(viewModel: CompletionSettingsViewModel) {
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val canReset by viewModel.hasRemovals.collectAsStateWithLifecycle(initialValue = false)
    var reset by remember { mutableStateOf(false) }
    SwitchPreference(title = "自动补全联系人资料", checked = enabled, onCheckedChange = viewModel::choose,
        summary = if (enabled) "补齐昵称、头像和自介中明确写出的资料" else SERVICE_NOTICE)
    if (canReset) {
        ArrowPreference(title = "允许重新补全已移除的资料", onClick = { reset = true })
        if (reset) {
            WindowDialog(show = true, title = "允许重新补全？", onDismissRequest = { reset = false },
                summary = "下次补全时，本账号中主动清空的字段和移除的标签也可以重新填写。") {
                DialogButtonRow(negativeText = "取消", positiveText = "允许", onNegative = { reset = false },
                    onPositive = { reset = false; viewModel.allowRefill() })
            }
        }
    }
}
