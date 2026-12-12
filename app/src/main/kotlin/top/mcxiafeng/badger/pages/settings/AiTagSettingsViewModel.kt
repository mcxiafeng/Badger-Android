package top.mcxiafeng.badger.pages.settings

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.ai.AiTagException
import top.mcxiafeng.badger.ai.AiTagGenerator
import top.mcxiafeng.badger.ai.AiTagGenerator.AuthorizationTarget
import top.mcxiafeng.badger.data.account.AccountScopedContext
import top.mcxiafeng.badger.ocr.AiOcrConfig
import javax.inject.Inject

@Immutable
internal data class AiTagSettingsUiState(
    val enabled: Boolean = false,
    val model: String = "",
    val configured: AuthorizationTarget? = null,
    val authorized: AuthorizationTarget? = null,
    val checking: Boolean = false,
    val testing: Boolean = false,
    val message: String? = null,
)

@Immutable
internal data class AiOcrConsentUiState(
    val target: AuthorizationTarget? = null,
    val enabled: Boolean = false,
    val vision: Boolean = false,
    val fallback: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
internal class AiTagSettingsViewModel @Inject constructor(
    @param:AccountScopedContext private val context: Context,
    private val generator: AiTagGenerator,
) : ViewModel() {
    private val mutableState = MutableStateFlow(AiTagSettingsUiState())
    val state = mutableState.asStateFlow()
    private var refreshJob: Job? = null
    private var testJob: Job? = null
    private val mutableOcr = MutableStateFlow(AiOcrConsentUiState())
    val ocr = mutableOcr.asStateFlow()
    private var ocrJob: Job? = null

    fun updateOcr(enabled: Boolean? = null, shown: AuthorizationTarget? = null) {
        ocrJob?.cancel()
        val revoked = enabled != false || AiOcrConfig.setAiOcrEnabled(context, false)
        mutableOcr.value = AiOcrConsentUiState()
        ocrJob = viewModelScope.launch {
            try {
                mutableOcr.value = withContext(Dispatchers.IO) {
                    val changed = revoked && (enabled != true || AiOcrConfig.setAiOcrEnabled(context, true, shown))
                    val service = AiOcrConfig.configuredOcrService(context)
                    AiOcrConsentUiState(
                        target = service?.endpoint?.target,
                        enabled = AiOcrConfig.isAiOcrEnabled(context),
                        vision = service?.vision == true,
                        fallback = service?.fallback == true,
                        message = if (changed) null else "授权更新失败，请重新核对服务设置",
                    )
                }
                Log.d(TAG, "拍照识别授权已刷新，启用=${ocr.value.enabled}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "读取识别配置失败，类型=${e.javaClass.simpleName}")
                mutableOcr.value = AiOcrConsentUiState(message = "无法读取识别配置，请检查密钥")
            }
        }
    }

    fun setEnabled(enabled: Boolean) {
        AiOcrConfig.setAiTagEnabled(context, enabled)
        refresh()
    }

    fun setModel(model: String) {
        AiOcrConfig.setTagModel(context, model)
        refresh()
    }

    /** 启用时传入对话框展示的配置，关闭时直接撤销，均不触发连接测试。 */
    fun setConsent(expected: AuthorizationTarget?) {
        if (expected == null) {
            // 先使凭证失效并取消在途任务，再刷新页面。快速返回、改配置不能丢掉撤销动作。
            val revoked = AiOcrConfig.setAiTagPrivacyAgreed(context, false)
            refresh { revoked }
        } else if (!state.value.checking && expected == state.value.configured) {
            refresh { AiOcrConfig.setAiTagPrivacyAgreed(context, true, expected) }
        }
    }

    fun refresh() = refresh { true }

    private fun refresh(change: () -> Boolean) {
        cancelTest()
        refreshJob?.cancel()
        val initial = AiTagSettingsUiState(
            enabled = AiOcrConfig.isAiTagEnabled(context),
            model = AiOcrConfig.getTagModel(context),
            checking = true,
        )
        mutableState.value = initial
        refreshJob = viewModelScope.launch {
            try {
                mutableState.value = withContext(Dispatchers.IO) {
                    val changed = change()
                    initial.copy(
                        enabled = AiOcrConfig.isAiTagEnabled(context),
                        configured = AiOcrConfig.configuredTagTarget(context),
                        authorized = generator.authorizationTarget(),
                        checking = false,
                        message = if (changed) null else "未能更新标签授权，请重新核对配置",
                    )
                }
                Log.d(TAG, "标签设置已刷新，已授权=${state.value.authorized != null}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "标签配置读取失败，类型=${e.javaClass.simpleName}")
                mutableState.value = initial.copy(checking = false, message = "无法读取标签配置，请重新打开此页")
            }
        }
    }

    fun testConnection() {
        val previous = state.value
        val target = previous.authorized ?: return
        if (previous.testing || previous.checking) return
        mutableState.value = previous.copy(testing = true, message = null)
        testJob = viewModelScope.launch {
            val message = try {
                generator.testConnection(target)
                Log.d(TAG, "标签连接测试通过")
                "标签模型连接成功"
            } catch (e: CancellationException) {
                Log.d(TAG, "标签连接测试取消")
                // 撤销授权会单独取消生成器的子任务，此时页面还在，须刷新开关和测试状态。
                ensureActive()
                refresh()
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "标签连接测试失败，类型=${e.javaClass.simpleName}")
                (e as? AiTagException)?.message ?: "连接失败，请检查标签配置"
            }
            ensureActive()
            if (target == generator.authorizationTarget()) {
                mutableState.value = previous.copy(message = message)
            } else {
                refresh()
            }
        }
    }

    fun cancelTest() {
        testJob?.cancel()
        testJob = null
        if (state.value.testing) mutableState.value = state.value.copy(testing = false)
    }

    private companion object { const val TAG = "AiTagSettingsViewModelTester" }
}
