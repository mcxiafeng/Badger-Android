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
data class GaodeSettingsUiState(
    val apiKey: String = "",
    val initialized: Boolean = false,
    val dirty: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    val hasError: Boolean = false,
)

@HiltViewModel
class GaodeSettingsViewModel @Inject constructor(
    private val config: GaodeConfig,
    private val repo: GaodeRegionRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(GaodeService.entries.associateWith { GaodeSettingsUiState() })
    val state = _state.asStateFlow()
    private val savedKeys = mutableMapOf<GaodeService, String>()

    init {
        GaodeService.entries.forEach(::loadKey)
    }

    fun loadKey(service: GaodeService) = runOperation(service) {
        val savedKey = config.getApiKey(service)
        savedKeys[service] = savedKey
        updateState(service) { it.copy(apiKey = savedKey, initialized = true, dirty = false) }
        Log.d(TAG, "已加载高德配置，服务=${service.name}")
    }

    fun onKeyChanged(service: GaodeService, key: String) {
        updateState(service) {
            if (it.busy || !it.initialized) it else it.copy(
                apiKey = key,
                dirty = key.trim() != savedKeys[service],
                message = null,
                hasError = false,
            )
        }
    }

    fun saveKey(service: GaodeService) {
        val current = state.value.getValue(service)
        if (!current.dirty) return
        runOperation(service) {
            val key = current.apiKey.trim()
            config.setApiKey(key, service)
            savedKeys[service] = key
            val message = if (key.isEmpty()) "已清除${service.label} Key" else "已保存${service.label} Key"
            updateState(service) { it.copy(apiKey = key, dirty = false, message = message) }
        }
    }

    fun testConnection(service: GaodeService) {
        val current = state.value.getValue(service)
        if (current.dirty || savedKeys[service].isNullOrBlank()) return
        runOperation(service) {
            val result = repo.queryCountry(service.testCountry)
            if (service == GaodeService.Overseas && result.children.isEmpty()) {
                throw GaodeException("海外服务未返回日本的下级区划，请检查开通状态后重试")
            }
            updateState(service) {
                it.copy(message = "连接成功，查到${service.testCountry}的 ${result.children.size} 个下级行政区")
            }
            Log.d(TAG, "高德连接测试通过，服务=${service.name}")
        }
    }

    private fun runOperation(service: GaodeService, operation: suspend () -> Unit) {
        if (state.value.getValue(service).busy) return
        updateState(service) { it.copy(busy = true, message = null, hasError = false) }
        viewModelScope.launch {
            try {
                operation()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "高德配置操作失败，服务=${service.name}，类型=${e.javaClass.simpleName}")
                val message = (e as? GaodeException)?.message ?: "高德配置操作失败，请重试"
                updateState(service) { it.copy(message = message, hasError = true) }
            } finally {
                updateState(service) { it.copy(busy = false) }
            }
        }
    }

    private fun updateState(service: GaodeService, transform: (GaodeSettingsUiState) -> GaodeSettingsUiState) {
        _state.update { it + (service to transform(it.getValue(service))) }
    }

    private companion object {
        const val TAG = "GaodeSettingsViewModelTester"
    }
}
