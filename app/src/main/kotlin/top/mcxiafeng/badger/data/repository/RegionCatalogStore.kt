package top.mcxiafeng.badger.data.repository

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** 高德区划在本机的保存情况。[domesticSyncedAt] 为 0 表示还没有保存国内区划。 */
data class RegionCatalogState(
    val domesticSyncedAt: Long = 0,
    val domesticKeyConfigured: Boolean = false,
    val overseasKeyConfigured: Boolean = false,
) {
    val domesticReady: Boolean get() = domesticSyncedAt > 0
}

/** 区划列表里的一行：节点本身，以及它是否还有下级（null 表示下级尚未获取）。 */
data class RegionRow(val node: RegionNode, val hasChildren: Boolean?)

/**
 * 从高德取得并保存在本机的行政区划。
 *
 * 区划数据只在配置了 Key 之后向高德获取，程序里不保存任何区划。
 * 保存国内 Key 时一次性取回省、市、区县；其余下级在用户选择时按需获取，一次请求带回两级。
 *
 * 高德的调用频率限制很容易触发，所以取回的数据全部留在本机，之后的浏览和搜索不再联网；
 * 同一节点的并发请求合并成一次；请求失败后一段时间内不再重复请求同一个节点。
 * 缓存放在不参与备份的目录：区划不属于账号数据，丢失后可以重新获取。
 */
@Singleton
class RegionCatalogStore @Inject constructor(
    @ApplicationContext context: Context,
    private val config: GaodeConfig,
    private val repo: GaodeRegionRepository,
) {
    private val cacheFile = File(context.noBackupFilesDir, CACHE_FILE_NAME)
    private val guard = Mutex()
    private val syncGuard = Mutex()
    /** 所有联网取数排队执行：同一节点不会被同时请求两次，也不会和高德的频率限制硬碰。 */
    private val loadMutex = Mutex()
    private val gson = Gson()
    private val _state = MutableStateFlow(RegionCatalogState())
    val state: StateFlow<RegionCatalogState> = _state.asStateFlow()

    /** 键为「服务:编码」。存在即表示该节点的下级已获取，空列表表示已确认没有下级。 */
    private val children = HashMap<String, List<RegionNode>>()
    private val nodes = HashMap<String, RegionNode>()
    /** 国家文本对应的高德海外国家节点。 */
    private val overseas = HashMap<String, RegionNode>()
    /** 最近一次请求失败的时间与原因，键为节点的缓存键。失败后一段时间内不再重复请求。 */
    private val failures = HashMap<String, Pair<Long, GaodeException>>()
    /** 最近一次在高德查不到的国家文本及其时间。 */
    private val missing = HashMap<String, Long>()
    private var loaded = false
    private var lastSyncAttempt = 0L

    /** 所选节点的下一级。本机没有时向高德请求（一次带回两级），需要对应服务的 Key。 */
    suspend fun rows(node: RegionNode): List<RegionRow> {
        locked { rowsOf(node) }?.let { return it }
        return loadMutex.withLock {
            // 排队期间可能已经被别的调用方取回。
            locked { rowsOf(node) }?.let { return it }
            locked { recentFailure(node.cacheKey()) }?.let { throw it }
            try {
                val branches = repo.fetchBranches(node)
                locked { storeBranches(node, branches); persistLocked() }
            } catch (e: GaodeException) {
                locked { failures[node.cacheKey()] = System.currentTimeMillis() to e }
                throw e
            }
            // 同步可能恰好在这之间替换了国内缓存，节点不在缓存里时按没有下级处理。
            locked { rowsOf(node) }.orEmpty()
        }
    }

    /** 在 [start] 已获取的下级里按名称查找，每条结果是从 [start] 的下一级到命中节点的路径。 */
    suspend fun search(start: RegionNode, query: String): List<List<RegionNode>> = locked {
        val term = query.trim()
        if (term.isEmpty()) return@locked emptyList()
        buildList {
            fun walk(node: RegionNode, path: List<RegionNode>) {
                for (child in children[node.cacheKey()].orEmpty()) {
                    if (child.adcode in path.map(RegionNode::adcode)) continue
                    val next = path + child
                    if (child.name.contains(term, ignoreCase = true)) add(next)
                    if (size >= MAX_SEARCH_RESULTS) return
                    walk(child, next)
                }
            }
            walk(start, emptyList())
            // 名称完全一致的排在最前，其余保持自上而下的顺序。
            sortWith(compareByDescending<List<RegionNode>> { it.last().name.equals(term, ignoreCase = true) })
        }
    }

    /** 向高德重新获取国内区划并替换本机缓存，返回省级行政区的数量。失败时抛出 [GaodeException]。 */
    suspend fun syncDomestic(): Int = syncGuard.withLock { syncDomesticUnlocked() }

    /** 本机没有国内区划，或缓存已过期时重新获取。需要已配置国内 Key；失败只记录日志。 */
    suspend fun ensureDomestic() {
        if (!syncGuard.tryLock()) return
        try {
            val now = System.currentTimeMillis()
            val snapshot = locked { _state.value }
            val fresh = snapshot.domesticReady && now - snapshot.domesticSyncedAt < STALE_AFTER_MS
            if (!snapshot.domesticKeyConfigured || fresh || now - lastSyncAttempt < SYNC_RETRY_INTERVAL_MS) return
            try {
                syncDomesticUnlocked()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 高德的错误信息不含 Key，可以原样记录；其他异常只记录类型。
                Log.w(TAG, "国内区划自动获取失败，类型=${e.javaClass.simpleName}，信息=${(e as? GaodeException)?.message}")
            }
        } finally {
            syncGuard.unlock()
        }
    }

    /** 设置页保存或清除 Key 后调用：更新 Key 状态，清除 Key 时丢掉对应服务的缓存。 */
    suspend fun onKeyChanged(service: GaodeService) {
        val configured = keyConfigured(service)
        locked {
            val prefix = "${service.name}:"
            if (configured) {
                _state.value = _state.value.withKey(service, configured = true)
                return@locked
            }
            children.keys.removeAll { it.startsWith(prefix) }
            nodes.keys.removeAll { it.startsWith(prefix) }
            failures.clear()
            if (service == GaodeService.Domestic) _state.value = _state.value.copy(domesticSyncedAt = 0) else {
                overseas.clear()
                missing.clear()
            }
            _state.value = _state.value.withKey(service, configured = false)
            persistLocked()
        }
    }

    /**
     * 国家文本对应的高德海外国家节点。本机没有时按名称向高德查找，需要已配置海外 Key；
     * 查到的国家连同它之下的第一级区划一起留在本机，之后进入这些区划不再联网。
     * 最近查不到过的名称在 [FAILURE_BACKOFF_MS] 内不再重复查找，直接返回 null。
     */
    suspend fun overseasCountry(label: String, aliases: List<String>): RegionNode? {
        val name = label.trim()
        locked { overseas[name] }?.let { return it }
        return loadMutex.withLock {
            val lookupKey = "lookup:$name"
            locked { overseas[name] }?.let { return it }
            locked { recentFailure(lookupKey) }?.let { throw it }
            if (locked { missing[name] }?.let { System.currentTimeMillis() - it < FAILURE_BACKOFF_MS } == true) return null
            val found = try {
                repo.findOverseasCountry(listOf(name) + aliases)
            } catch (e: GaodeException) {
                locked { failures[lookupKey] = System.currentTimeMillis() to e }
                throw e
            }
            locked {
                if (found == null) missing[name] = System.currentTimeMillis()
                else {
                    overseas[name] = found.node
                    store(found)
                }
                persistLocked()
            }
            found?.node
        }
    }

    /** 缓存里已有的下级；尚未获取时返回 null。 */
    private fun rowsOf(node: RegionNode): List<RegionRow>? =
        children[node.cacheKey()]?.map { RegionRow(it, children[it.cacheKey()]?.let(List<RegionNode>::isNotEmpty)) }

    /** 记住一次请求带回的两级区划：本级列表，以及随响应一起到达的下级列表。 */
    private fun storeBranches(parent: RegionNode, branches: List<RegionBranch>) {
        remember(parent)
        children[parent.cacheKey()] = branches.map(RegionBranch::node)
        branches.forEach(::store)
    }

    /** 仍在退避期内的失败原因；过期的记录顺手清掉。 */
    private fun recentFailure(key: String): GaodeException? {
        val failure = failures[key] ?: return null
        if (System.currentTimeMillis() - failure.first < FAILURE_BACKOFF_MS) return failure.second
        failures.remove(key)
        return null
    }

    /** 国家文本对应的国内区划起点；不是中国的根节点时返回 null。不需要联网。 */
    suspend fun domesticStartNode(country: String): RegionNode? {
        val root = ChinaRegionRoots.byName(country) ?: return null
        // 高德返回的节点名称可能与保存的国家文本不同（例如「香港特别行政区」），优先使用高德的节点。
        return locked { nodes[root.cacheKey()] ?: root }
    }

    private suspend fun syncDomesticUnlocked(): Int {
        lastSyncAttempt = System.currentTimeMillis()
        val root = ChinaRegionRoots.mainland
        val branch = try {
            repo.fetchDomesticTree(root, SNAPSHOT_DEPTH)
        } catch (e: GaodeException) {
            // 整棵树可能因为响应过大而失败，这时退回只取省一级，其余下级在用户选择时再获取。
            if (!e.smallerRetryMayHelp) throw e
            Log.w(TAG, "整棵国内区划没有取全，改为只取省一级，原因=${e.message}")
            repo.fetchDomesticTree(root, PROVINCE_DEPTH)
        }
        val syncedAt = System.currentTimeMillis()
        locked {
            children.keys.removeAll { it.startsWith(DOMESTIC_PREFIX) }
            nodes.keys.removeAll { it.startsWith(DOMESTIC_PREFIX) }
            ChinaRegionRoots.all.forEach(::remember)
            store(branch)
            _state.value = _state.value.copy(domesticSyncedAt = syncedAt)
            persistLocked()
        }
        Log.d(TAG, "国内区划已保存到本机，省级行政区数量=${branch.children?.size}")
        return branch.children?.size ?: 0
    }

    private fun store(branch: RegionBranch) {
        remember(branch.node)
        val list = branch.children ?: return
        children[branch.node.cacheKey()] = list.map(RegionBranch::node)
        list.forEach(::store)
    }

    private fun remember(node: RegionNode) {
        nodes[node.cacheKey()] = node
    }

    /** 缓存的读取、解析和写盘都在 IO 线程进行；同一时刻只有一个调用方在操作内存中的区划。 */
    private suspend inline fun <T> locked(crossinline block: () -> T): T = withContext(Dispatchers.IO) {
        guard.withLock {
            ensureLoaded()
            block()
        }
    }

    /** 首次使用时读取缓存文件和 Key 状态；缓存损坏时丢弃并从空状态开始。 */
    private suspend fun ensureLoaded() {
        if (loaded) return
        loaded = true
        try {
            readCache()
        } catch (e: Exception) {
            Log.w(TAG, "地区缓存无法读取，已丢弃，类型=${e.javaClass.simpleName}")
            children.clear()
            nodes.clear()
            overseas.clear()
            cacheFile.delete()
        }
        _state.value = RegionCatalogState(
            domesticSyncedAt = _state.value.domesticSyncedAt,
            domesticKeyConfigured = keyConfigured(GaodeService.Domestic),
            overseasKeyConfigured = keyConfigured(GaodeService.Overseas),
        )
    }

    private suspend fun keyConfigured(service: GaodeService): Boolean = try {
        config.getApiKey(service).isNotBlank()
    } catch (e: GaodeException) {
        Log.w(TAG, "读取高德 Key 状态失败，服务=${service.name}，类型=${e.javaClass.simpleName}")
        false
    }

    private fun readCache() {
        if (!cacheFile.isFile) return
        val cached = gson.fromJson(cacheFile.readText(), CachedFile::class.java)
        if (cached?.version != CACHE_VERSION) {
            Log.w(TAG, "地区缓存版本不符，已丢弃")
            cacheFile.delete()
            return
        }
        cached.children.orEmpty().forEach { entry ->
            val parent = entry.parent?.toNode() ?: throw IllegalStateException("缓存缺少上级节点")
            children[parent.cacheKey()] = entry.children.orEmpty().map { it.toNode() }
            remember(parent)
            children.getValue(parent.cacheKey()).forEach(::remember)
        }
        cached.overseas.orEmpty().forEach { (label, node) -> overseas[label] = node.toNode() }
        _state.value = _state.value.copy(domesticSyncedAt = cached.domesticSyncedAt ?: 0)
    }

    /** 先写临时文件再替换，避免写到一半时留下损坏的缓存。 */
    private fun persistLocked() {
        val snapshot = CachedFile(
            version = CACHE_VERSION,
            domesticSyncedAt = _state.value.domesticSyncedAt,
            overseas = overseas.mapValues { (_, node) -> node.cached() },
            children = children.mapNotNull { (key, list) ->
                nodes[key]?.let { CachedChildren(it.cached(), list.map { node -> node.cached() }) }
            },
        )
        try {
            val temp = File(cacheFile.parentFile, cacheFile.name + TEMP_SUFFIX)
            temp.bufferedWriter().use { gson.toJson(snapshot, it) }
            if (!temp.renameTo(cacheFile)) {
                cacheFile.delete()
                check(temp.renameTo(cacheFile)) { "缓存文件替换失败" }
            }
        } catch (e: Exception) {
            Log.w(TAG, "地区缓存写入失败，类型=${e.javaClass.simpleName}")
        }
    }

    private fun RegionNode.cacheKey(): String = service.name + ":" + adcode

    private fun RegionNode.cached() = CachedNode(service, adcode, name, level)

    private fun CachedNode.toNode(): RegionNode = RegionNode(
        service ?: throw IllegalStateException("缓存缺少服务"),
        adcode ?: throw IllegalStateException("缓存缺少编码"),
        name ?: throw IllegalStateException("缓存缺少名称"),
        level ?: throw IllegalStateException("缓存缺少级别"),
    )

    private fun RegionCatalogState.withKey(service: GaodeService, configured: Boolean) = when (service) {
        GaodeService.Domestic -> copy(domesticKeyConfigured = configured)
        GaodeService.Overseas -> copy(overseasKeyConfigured = configured)
    }

    private data class CachedFile(
        val version: Int? = null,
        val domesticSyncedAt: Long? = null,
        val overseas: Map<String, CachedNode>? = null,
        val children: List<CachedChildren>? = null,
    )

    private data class CachedChildren(val parent: CachedNode? = null, val children: List<CachedNode>? = null)

    private data class CachedNode(
        val service: GaodeService? = null,
        val adcode: String? = null,
        val name: String? = null,
        val level: String? = null,
    )

    private companion object {
        const val CACHE_FILE_NAME = "region_catalog.json"
        const val TEMP_SUFFIX = ".tmp"
        const val CACHE_VERSION = 1
        const val SNAPSHOT_DEPTH = 3
        const val PROVINCE_DEPTH = 1
        const val MAX_SEARCH_RESULTS = 50
        const val STALE_AFTER_MS = 30L * 24 * 60 * 60 * 1000
        const val SYNC_RETRY_INTERVAL_MS = 10L * 60 * 1000
        const val FAILURE_BACKOFF_MS = 15_000L
        const val DOMESTIC_PREFIX = "Domestic:"
        const val TAG = "RegionCatalogStoreTester"
    }
}
