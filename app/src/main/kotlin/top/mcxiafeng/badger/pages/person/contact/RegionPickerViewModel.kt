package top.mcxiafeng.badger.pages.person.contact

import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.repository.GaodeException
import top.mcxiafeng.badger.data.repository.RegionCatalogStore
import top.mcxiafeng.badger.data.repository.RegionNode
import top.mcxiafeng.badger.data.repository.RegionRow
import top.mcxiafeng.badger.data.repository.GaodeService
import javax.inject.Inject

/** 选定后写进联系人的地区文字，以及国内区划从国家根节点开始的路径键。 */
internal data class RegionSelection(val name: String, val path: List<String>)

private const val OVERSEAS_SEPARATOR = " · "
private const val NOT_FOUND = "没有找到「%s」的行政区划，可手动填写"

@Immutable
internal data class RegionPickerState(
    val loading: Boolean = false,
    val errorMsg: String? = null,
    /** 从国家根节点到当前节点的路径；为空表示还没有定位到起点。 */
    val path: List<RegionNode> = emptyList(),
    val rows: List<RegionRow> = emptyList(),
    val query: String = "",
    /** 每条结果是从国家根节点的下一级到命中节点的路径。 */
    val results: List<List<RegionNode>> = emptyList(),
) {
    /** 当前选中的地区：国家根节点之下的最后一级。加载中或出错时为 null。 */
    val selection: RegionSelection?
        get() = path.drop(1).lastOrNull()?.takeIf { !loading && errorMsg == null }?.let { node ->
            val belowCountry = path.drop(1)
            if (node.service == GaodeService.Overseas) {
                // 海外没有保存路径，地区文字里带上国家之下的每一级。
                RegionSelection(belowCountry.joinToString(OVERSEAS_SEPARATOR, transform = RegionNode::name), emptyList())
            } else {
                RegionSelection(node.name, path.map(RegionNode::key))
            }
        }
}

/**
 * 按行政区划逐级选择地区。区划数据来自 [RegionCatalogStore]：
 * 本机有缓存时直接展开，没有的层级在用户选择时向高德获取。
 */
@HiltViewModel
internal class RegionPickerViewModel @Inject constructor(
    private val catalog: RegionCatalogStore,
) : ViewModel() {
    private val _state = MutableStateFlow(RegionPickerState())
    val state: StateFlow<RegionPickerState> = _state.asStateFlow()
    /** 路径上每一级的下级列表，与 [RegionPickerState.path] 一一对应。 */
    private val levels = mutableListOf<List<RegionRow>>()
    private var navigateJob: Job? = null
    private var searchJob: Job? = null
    private var retry: (() -> Unit)? = null

    /** 打开时定位到这个国家：已保存的路径、已保存的地区名称能匹配上时直接展开到那里，否则停在国家根节点。 */
    fun load(country: String, currentRegion: String?, verifiedPath: List<String>) {
        reset()
        retry = { open(country, currentRegion, verifiedPath) }
        open(country, currentRegion, verifiedPath)
    }

    private fun open(country: String, currentRegion: String?, verifiedPath: List<String>) {
        navigateJob?.cancel()
        _state.update { it.copy(loading = true, errorMsg = null) }
        navigateJob = viewModelScope.launch {
            try {
                val domestic = catalog.domesticStartNode(country)
                val root = domestic ?: overseasStart(country) ?: throw GaodeException(NOT_FOUND.format(country))
                val saved = verifiedPath.takeIf { domestic != null && it.size > 1 }.orEmpty()
                val restored = restore(root, saved) ?: currentRegion?.trim()?.takeIf(String::isNotEmpty)
                    ?.let { name -> catalog.search(root, name).firstOrNull { it.last().name == name } }
                    ?.let { listOf(root) + it }
                navigate(listOf(root) + restored.orEmpty().drop(1))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    /** 进入并选中这一行。上一次进入失败后，列表里其余的条目仍然可以选。 */
    fun pick(row: RegionRow) {
        val current = _state.value
        if (current.loading) return
        navigate(current.path + row.node)
    }

    /**
     * 回到路径中的某一级。进入下级失败后，点最后一级（也就是当前位置）会收起错误提示、恢复这一级的列表。
     */
    fun backTo(index: Int) {
        val current = _state.value
        if (current.loading || index !in current.path.indices) return
        if (index == current.path.lastIndex && current.errorMsg == null) return
        retry = null
        _state.value = current.copy(path = current.path.take(index + 1), rows = levels[index], errorMsg = null)
        Log.d(TAG, "返回到路径中的第 ${index + 1} 级")
    }

    fun search(query: String) {
        _state.update { it.copy(query = query) }
        searchJob?.cancel()
        val root = _state.value.path.firstOrNull() ?: return
        searchJob = viewModelScope.launch {
            val results = catalog.search(root, query)
            ensureActive()
            _state.update { it.copy(results = results) }
        }
    }

    /** 选中一条搜索结果：路径展开到它，列表显示它的下级，可以继续往下选。 */
    fun pickResult(result: List<RegionNode>) {
        val current = _state.value
        val root = current.path.firstOrNull() ?: return
        searchJob?.cancel()
        _state.update { it.copy(query = "", results = emptyList()) }
        navigate(listOf(root) + result)
    }

    fun retry() {
        if (!_state.value.loading) retry?.invoke()
    }

    fun reset() {
        navigateJob?.cancel()
        searchJob?.cancel()
        retry = null
        levels.clear()
        _state.value = RegionPickerState()
    }

    private suspend fun overseasStart(country: String): RegionNode? {
        val aliases = OverseasCountryCatalog.sorted.sorted.firstOrNull { it.label == country }?.aliases.orEmpty()
        return catalog.overseasCountry(country, aliases)
    }

    /** 已保存的路径按编码逐级匹配本机缓存；任何一级对不上都返回 null。 */
    private suspend fun restore(root: RegionNode, saved: List<String>): List<RegionNode>? {
        if (saved.isEmpty() || saved.first().substringBefore(':') != root.adcode) return null
        var node = root
        val path = mutableListOf(root)
        for (key in saved.drop(1)) {
            node = catalog.rows(node).singleOrNull { it.node.adcode == key.substringBefore(':') }?.node ?: return null
            path += node
        }
        return path.takeIf { it.size > 1 }
    }

    private fun navigate(nodes: List<RegionNode>) {
        retry = { navigate(nodes) }
        navigateJob?.cancel()
        _state.update { it.copy(loading = true, errorMsg = null) }
        navigateJob = viewModelScope.launch {
            try {
                val loaded = nodes.map { catalog.rows(it) }
                ensureActive()
                levels.clear()
                levels.addAll(loaded)
                _state.update { it.copy(path = nodes, rows = loaded.last(), loading = false) }
                retry = null
                Log.d(TAG, "已展开行政区划，层级=${nodes.size}，下级数量=${loaded.last().size}")
                // 加载期间输入的搜索词，等国家根节点确定后补查一次。
                if (_state.value.query.isNotBlank()) search(_state.value.query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    private fun fail(e: Exception) {
        // 高德的错误信息不含 Key，可以原样记录；其他异常只记录类型。
        val message = (e as? GaodeException)?.message
        Log.w(TAG, "行政区划加载失败，类型=${e.javaClass.simpleName}，信息=$message")
        _state.update { it.copy(loading = false, errorMsg = message ?: "加载行政区划失败，请重试") }
    }

    private companion object {
        const val TAG = "RegionPickerViewModelTester"
    }
}
