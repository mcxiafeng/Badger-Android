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
import top.mcxiafeng.badger.data.repository.RegionCatalogStore
import javax.inject.Inject

@Immutable
data class GaodeSettingsUiState(
    val apiKey: String = "",
    val initialized: Boolean = false,
    val dirty: Boolean = false,
    val busy: Boolean = false,
    /** 国内区划是否已经保存到本机；只对国内服务有意义。 */
    val catalogReady: Boolean = false,
    val message: String? = null,
    val hasError: Boolean = false,
)

@HiltViewModel
class GaodeSettingsViewModel @Inject constructor(
    private val config: GaodeConfig,
    private val repo: GaodeRegionRepository,
    private val catalog: RegionCatalogStore,
) : ViewModel() {
    private val _state = MutableStateFlow(GaodeService.entries.associateWith { GaodeSettingsUiState() })
    val state = _state.asStateFlow()
    private val savedKeys = mutableMapOf<GaodeService, String>()

    init {
        GaodeService.entries.forEach(::loadKey)
        viewModelScope.launch {
            catalog.state.collect { latest -> updateState(GaodeService.Domestic) { it.copy(catalogReady = latest.domesticReady) } }
        }
        // 缓存状态在第一次使用时才读取；打开设置页时读取一次，本机已有国内区划就不再显示「重新获取」。
        viewModelScope.launch { catalog.ensureDomestic() }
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

    /**
     * 保存 Key。国内 Key 保存后立即向高德获取行政区划；海外 Key 保存后验证能否查询。
     * 两步都通过后才显示成功，失败时 Key 已经保存，修改后可以再次保存。
     */
    fun saveKey(service: GaodeService) {
        val current = state.value.getValue(service)
        if (!current.dirty) return
        runOperation(service) {
            val key = current.apiKey.trim()
            config.setApiKey(key, service)
            savedKeys[service] = key
            catalog.onKeyChanged(service)
            updateState(service) { it.copy(apiKey = key, dirty = false) }
            if (key.isEmpty()) {
                Log.d(TAG, "已清除高德 Key，服务=${service.name}")
                return@runOperation
            }
            val message = when (service) {
                GaodeService.Domestic -> "已获取 ${catalog.syncDomestic()} 个省级行政区"
                GaodeService.Overseas -> {
                    repo.findOverseasCountry(listOf(OVERSEAS_PROBE)) ?: throw GaodeException(OVERSEAS_EMPTY)
                    "已验证，可以搜索海外国家或地区"
                }
            }
            updateState(service) { it.copy(message = message) }
            Log.d(TAG, "高德 Key 保存并验证通过，服务=${service.name}")
        }
    }

    /** 国内区划还没有保存到本机时（例如保存时断网）重新获取。 */
    fun resyncDomestic() = runOperation(GaodeService.Domestic) {
        val count = catalog.syncDomestic()
        updateState(GaodeService.Domestic) { it.copy(message = "已获取 $count 个省级行政区") }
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
        /** 验证海外 Key 时查询的国家；海外接口必须带关键词。 */
        const val OVERSEAS_PROBE = "日本"
        const val OVERSEAS_EMPTY = "海外服务没有返回任何国家，请确认已开通海外行政区划权限"
    }
}
