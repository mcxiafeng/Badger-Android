package top.mcxiafeng.badger.pages.settings

import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.repository.GaodeConfig
import top.mcxiafeng.badger.data.repository.GaodeException
import top.mcxiafeng.badger.data.repository.GaodeRegionRepository
import top.mcxiafeng.badger.data.repository.GaodeService
import javax.inject.Inject

@Immutable
internal data class GaodeServiceUiState(
    val configured: Boolean? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val hasError: Boolean = false,
)

/** 仅在编辑弹窗打开期间保留输入，禁止将凭据写入 SavedState 或调试输出。 */
@Immutable
internal data class GaodeKeyEditor(
    val service: GaodeService,
    private val original: String,
    val draft: String = original,
    val saving: Boolean = false,
    val error: String? = null,
) {
    val changed get() = draft.trim() != original
    val removing get() = changed && draft.isBlank()
    val replacing get() = original.isNotBlank()
    override fun toString() = "GaodeKeyEditor(service=$service, saving=$saving)"
}

@HiltViewModel
class GaodeSettingsViewModel @Inject constructor(
    private val config: GaodeConfig,
    private val repo: GaodeRegionRepository,
) : ViewModel() {
    private val services = GaodeService.entries.associateWith { MutableStateFlow(GaodeServiceUiState()) }
    private val _editor = MutableStateFlow<GaodeKeyEditor?>(null)
    internal val editor = _editor.asStateFlow()
    private var openingEditor = false

    init {
        GaodeService.entries.forEach(::loadKey)
    }

    internal fun stateFor(service: GaodeService) = services.getValue(service).asStateFlow()

    internal fun loadKey(service: GaodeService) = runOperation(service) {
        val configured = config.getApiKey(service).isNotBlank()
        Log.d(TAG, "已读取高德配置，服务=${service.name}，已配置=$configured")
        GaodeServiceUiState(configured = configured)
    }

    internal fun editKey(service: GaodeService) {
        val state = services.getValue(service).value
        if (openingEditor || editor.value != null || state.busy || state.configured == null) return
        openingEditor = true
        runOperation(service) {
            try {
                val saved = config.getApiKey(service)
                _editor.value = GaodeKeyEditor(service, saved)
                Log.d(TAG, "打开高德配置编辑，服务=${service.name}")
                state.copy(configured = saved.isNotBlank())
            } finally {
                openingEditor = false
            }
        }
    }

    internal fun onKeyChanged(value: String) {
        _editor.update { if (it == null || it.saving) it else it.copy(draft = value, error = null) }
    }

    internal fun dismissEditor() {
        if (editor.value?.saving == true) return
        _editor.value = null
        Log.d(TAG, "已关闭高德配置编辑")
    }

    internal fun saveKey() {
        val current = editor.value ?: return
        if (!current.changed || current.saving) return
        _editor.value = current.copy(saving = true, error = null)
        viewModelScope.launch {
            try {
                config.setApiKey(current.draft.trim(), current.service)
                services.getValue(current.service).value = GaodeServiceUiState(configured = !current.removing)
                _editor.value = null
                Log.d(TAG, "已保存高德配置，服务=${current.service.name}，移除=${current.removing}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _editor.value = current.copy(error = safeError(e))
            }
        }
    }

    internal fun testConnection(service: GaodeService) {
        val state = services.getValue(service).value
        if (state.configured != true || editor.value != null) return
        runOperation(service, "正在查询${service.testCountry}区划…") {
            val count = repo.verifyService(service)
            GaodeServiceUiState(configured = true, message = "已查到${service.testCountry}的 $count 个下级区划")
        }
    }

    private fun runOperation(
        service: GaodeService,
        progress: String? = null,
        operation: suspend () -> GaodeServiceUiState,
    ) {
        val flow = services.getValue(service)
        val current = flow.value
        if (current.busy) return
        flow.value = current.copy(busy = true, message = progress, hasError = false)
        viewModelScope.launch {
            try {
                flow.value = operation()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                flow.value = current.copy(message = safeError(e), hasError = true)
            }
        }
    }

    private fun safeError(error: Exception): String {
        Log.w(TAG, "高德配置操作失败，类型=${error.javaClass.simpleName}")
        return (error as? GaodeException)?.message ?: "高德配置操作失败，请重试"
    }

    private companion object {
        const val TAG = "GaodeSettingsViewModelTester"
    }
}
