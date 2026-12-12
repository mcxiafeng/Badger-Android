package top.mcxiafeng.badger.pages.scanner

import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.domain.ParsePlatformInputUseCase
import top.mcxiafeng.badger.domain.platformNicknameOrNull
import top.mcxiafeng.badger.network.ContactNetworkResolver
import top.mcxiafeng.badger.network.ContactType
import top.mcxiafeng.badger.network.NetworkResolveResult
import top.mcxiafeng.badger.network.adapter.PlatformAdapterRegistry
import top.mcxiafeng.badger.ocr.ExtractedContactInfo
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.ocr.MAINLAND_PHONE
import top.mcxiafeng.badger.ocr.PLATFORM_FIELDS
import top.mcxiafeng.badger.ocr.PLATFORM_FIELD_KEYS
import top.mcxiafeng.badger.ocr.buildPlatformLink

private const val TAG = "ScannerPreviewTester"
private const val MAX_PREVIEW_LOOKUPS = 3

/** 由当前结果弹窗持有。换输入、切换授权或关闭时整份丢弃，VM 不保存跨轮次缓存。 */
internal class ScannerPreview(
    contents: List<String>,
    private val ocrInfo: ExtractedContactInfo?,
    parseInput: ParsePlatformInputUseCase,
    private val enabled: StateFlow<Boolean>,
    private val importToProfile: Boolean,
) {
    private val inputOrder = contents.distinct()
    private val codeStates = mutableStateMapOf<String, QrResolveState>()
    val codes by derivedStateOf { inputOrder.associateWith { codeStates.getValue(it) } }
    val ocr = mutableStateMapOf<String, QrResolveState>()
    val fields by derivedStateOf { computeMergedFields(codes, ocr, ocrInfo, FIELD_ORDER) }
    private val requests = mutableMapOf<Lookup, MutableList<Target>>()
    private val allowed get() = importToProfile || enabled.value

    private data class Lookup(val content: String, val type: ContactType?, val account: String? = null)
    private data class Target(val key: String, val isOcr: Boolean)

    init {
        for (content in inputOrder) {
            val info = localScanInfo(content, parseInput)
            val request = if (allowed) lookupForCode(content, info) else null
            codeStates[content] = QrResolveState(content, extractedInfo = info, isLoading = request != null)
            request?.let { schedule(it, Target(content, isOcr = false)) }
        }
        if (allowed) ocrInfo?.platforms?.forEach { (key, value) ->
            val request = lookupForField(key, value) ?: return@forEach
            ocr[key] = QrResolveState(key, isLoading = true)
            schedule(request, Target(key, isOcr = true))
        }
        Log.d(TAG, "准备扫码预览，码数=${codes.size}，查询数=${requests.size}")
    }

    private fun schedule(lookup: Lookup, target: Target) {
        requests.getOrPut(lookup) { mutableListOf() }.add(target)
    }

    private fun lookupForCode(content: String, info: ExtractedContactInfo): Lookup? {
        // 只有用户主动导入本人名片时才沿用原始链接的通用重定向解析。
        if (importToProfile && (content.isWebLink() || content.startsWith("mqq://") || content.contains("qq.com"))) {
            return Lookup(content, null)
        }
        val field = info.platforms.entries.singleOrNull() ?: return null
        return lookupForField(field.key, field.value)
    }

    private fun lookupForField(key: String, value: String): Lookup? {
        val base = stripFieldKeySuffix(key)
        if (value.isBlank() || base !in PLATFORM_FIELD_KEYS) return null
        val type = FIELD_DEF_MAP[base]?.contactType ?: return null
        if (importToProfile) {
            return if (value.isWebLink()) Lookup(value, null) else Lookup(buildPlatformLink(base, value), type)
        }
        val policy = PlatformAdapterRegistry.getAdapter(type)?.automaticProfile ?: return null
        val account = scanPlatformEntry(base, value).value ?: return null
        if (MAINLAND_PHONE.matches(account) || !policy.accepts(account)) return null
        // 仅以校验过的账号生成适配器输入。原始链接、查询参数和 OCR 其他字段留在本机。
        return Lookup(buildPlatformLink(base, account), type, account)
    }

    /** 子协程跟随弹窗取消。排队时关掉开关，尚未发出的请求不会执行。 */
    suspend fun resolve(dispatcher: CoroutineDispatcher) = coroutineScope {
        val permits = Semaphore(MAX_PREVIEW_LOOKUPS)
        for ((lookup, targets) in requests) launch {
            val result = permits.withPermit { withContext(dispatcher) { fetch(lookup) } }
            currentCoroutineContext().ensureActive()
            for (target in targets) {
                val states = if (target.isOcr) ocr else codeStates
                val state = states.getValue(target.key)
                val accepted = result?.takeIf { allowed }
                val info = when {
                    accepted == null || target.isOcr -> state.extractedInfo
                    importToProfile -> ContactNetworkResolver.toContactAndInfo(accepted, target.key).second
                    else -> state.extractedInfo?.copy(name = state.extractedInfo.name ?: accepted.nickname.ifBlank { null })
                }
                states[target.key] = state.copy(networkResult = accepted, extractedInfo = info,
                    isLoading = false, loadFailed = accepted == null)
            }
        }
    }

    private suspend fun fetch(lookup: Lookup): NetworkResolveResult? {
        currentCoroutineContext().ensureActive()
        if (!allowed) return null
        return try {
            val result = ContactNetworkResolver.getResultInfo(lookup.content, type = lookup.type)
            currentCoroutineContext().ensureActive()
            if (!allowed || result == null || result.type == ContactType.None) return null
            if (importToProfile) return result
            val account = lookup.account ?: return null
            val key = result.platformKey() ?: return null
            if (result.type != lookup.type || !account.equals(result.contactMap[key], ignoreCase = true)) {
                Log.d(TAG, "丢弃账号不匹配的扫码预览")
                return null
            }
            val policy = PlatformAdapterRegistry.getAdapter(result.type)?.automaticProfile ?: return null
            val nickname = platformNicknameOrNull(key, result.nickname, PlatformEntry(value = account))
                ?.takeUnless { it.equals(account, ignoreCase = true) }
            Log.d(TAG, "扫码预览已核对账号，类型=${result.type}")
            result.copy(nickname = nickname.orEmpty(), avatarUrl = policy.avatar(account, result.avatarUrl).orEmpty(),
                contactMap = mutableMapOf(key to account))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            Log.e(TAG, "扫码预览保留本地结果，异常=${error.javaClass.simpleName}")
            null
        }
    }

    fun resolved(): List<NetworkResolveResult> = if (!allowed) emptyList() else
        (codes.values + ocr.values).mapNotNull { it.networkResult }.distinct()

    fun fieldValues(): Map<String, String> = fields.associate { it.key to it.value }

    private companion object {
        val FIELD_ORDER = listOf("qq", "bilibili", "wechat", "phone", "email", "douyin", "weibo", "github",
            "telegram", "xiaohongshu", "x", "facebook", "telegramGroup", "qqGroup", "website")
            .withIndex().associate { it.value to it.index }
    }
}

internal fun String.isWebLink() = startsWith("https://", true) || startsWith("http://", true)

internal fun localScanInfo(content: String, parseInput: ParsePlatformInputUseCase): ExtractedContactInfo {
    val local = parseLocalContent(content)
    if (local != null) return local
    val parsed = parseInput(content).singleOrNull()
    val key = parsed?.fieldKey
    val value = parsed?.entry?.value ?: parsed?.entry?.originalLink
    val platforms = when {
        key != null && !value.isNullOrBlank() -> mapOf(key to value)
        content.isWebLink() -> mapOf("website" to content)
        else -> emptyMap()
    }
    return ExtractedContactInfo(rawText = content, platforms = platforms, otherInfo = listOf(content))
}

private fun NetworkResolveResult.platformKey() = PLATFORM_FIELDS.firstOrNull { it.contactType == type }?.fieldKey

/** 同一弹窗可能含多位联系人。按实际写入的平台和账号匹配，不能仅凭平台类型复用。 */
internal fun List<NetworkResolveResult>.matchingEntries(entries: Map<String, PlatformEntry>): List<NetworkResolveResult> =
    filter { result ->
        val key = result.platformKey() ?: return@filter false
        val value = entries[key]?.value?.takeIf { it.isNotBlank() } ?: return@filter false
        value.equals(result.contactMap[key], ignoreCase = true)
    }.distinctBy { it.type }
