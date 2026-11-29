package top.mcxiafeng.badger.pages.person.contact

import android.util.Log
import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.repository.AddPlatformsResult
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.domain.ParsePlatformInputUseCase
import top.mcxiafeng.badger.network.ContactNetworkResolver
import top.mcxiafeng.badger.network.PlatformIdExtractor
import top.mcxiafeng.badger.ocr.ADDABLE_PLATFORMS
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.ocr.buildPlatformLink
import top.mcxiafeng.badger.utils.PinyinUtils

@HiltViewModel
internal class AddPlatformViewModel @Inject constructor(
    private val repository: ContactRepository,
    private val parser: ParsePlatformInputUseCase,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {
    private val _uiState = MutableStateFlow(restoreDraft())
    val uiState = _uiState.asStateFlow()
    private var targetId: Long? = null
    private var existingKeys = emptySet<String>()
    private val platformItems by lazy {
        ADDABLE_PLATFORMS.map { def ->
            PlatformListItem(def, PinyinUtils.getContactPinyinInitial(def.displayName), false)
        }.sortedWith(compareBy({ it.initial }, { it.definition.displayName }))
    }

    fun load(contactId: Long) {
        if (targetId == contactId && !_uiState.value.isLoading) return
        targetId = contactId
        Log.d(TAG, "加载添加平台页面")
        viewModelScope.launch {
            try {
                checkNotNull(repository.getContactById(contactId)) { "联系人已不存在" }
                existingKeys = repository.getContactPlatformKeys(contactId).map(::normalize).toSet()
                _uiState.update { it.copy(isLoading = false, error = null) }
                refreshCandidates()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "加载平台失败", error)
                _uiState.update { it.copy(isLoading = false, error = "无法加载联系人，请返回后重试") }
            }
        }
    }

    fun updateInput(input: String) {
        if (_uiState.value.isSaving) return
        _uiState.update { it.copy(input = input, error = null) }
        refreshCandidates()
        persistDraft()
    }

    fun openManual() {
        if (_uiState.value.isSaving) return
        _uiState.update { it.copy(step = AddPlatformStep.MANUAL, error = null) }
        refreshPlatformList()
        persistDraft()
        Log.d(TAG, "打开手动平台列表")
    }

    fun updateQuery(query: String) {
        _uiState.update { it.copy(query = query) }
        refreshPlatformList()
        Log.d(TAG, "更新平台搜索: hasQuery=${query.isNotBlank()}")
    }

    fun selectPlatform(key: String) {
        if (_uiState.value.isSaving) return
        if (key.isNotBlank() && normalize(key) in occupiedKeys()) return
        _uiState.update { it.copy(step = AddPlatformStep.FORM, selectedKey = key,
            account = "", auxiliaryAccount = "", displayName = "", customName = "", error = null) }
        persistDraft()
        Log.d(TAG, "打开平台表单: custom=${key.isBlank()}")
    }

    fun updateAccount(value: String) = updateForm { copy(account = value) }
    fun updateAuxiliary(value: String) = updateForm { copy(auxiliaryAccount = value) }
    fun updateDisplayName(value: String) = updateForm { copy(displayName = value) }
    fun updateCustomName(value: String) = updateForm { copy(customName = value) }

    private fun updateForm(change: AddPlatformUiState.() -> AddPlatformUiState) {
        if (_uiState.value.isSaving) return
        _uiState.update { it.change().copy(error = null) }
        persistDraft()
    }

    fun addManualEntry() {
        val state = _uiState.value
        if (state.isSaving) return
        val key = state.selectedKey.ifBlank { state.customName.trim().lowercase() }
        val error = when {
            key.isBlank() -> "请输入平台名称"
            key.length > MAX_PLATFORM_NAME_LENGTH -> "平台名称最多 $MAX_PLATFORM_NAME_LENGTH 个字符"
            state.selectedKey.isBlank() && normalize(key) in FIELD_DEF_MAP -> "请从平台列表选择该平台"
            normalize(key) in occupiedKeys() -> "该平台已添加，请编辑原条目"
            else -> null
        }
        if (error != null) {
            _uiState.update { it.copy(error = error) }
            Log.d(TAG, "手动添加校验未通过")
            return
        }
        val parsed = parser.manual(key, state.account.ifBlank { state.auxiliaryAccount }, state.displayName)
        if (parsed.entry == null) {
            _uiState.update { it.copy(error = parsed.error) }
            return
        }
        val entry = parsed.entry.copy(value = state.auxiliaryAccount.trim().ifBlank { parsed.entry.value })
        _uiState.update { it.copy(pending = it.pending + (key to entry), step = AddPlatformStep.AUTOMATIC,
            account = "", auxiliaryAccount = "", displayName = "", customName = "", error = null) }
        refreshCandidates()
        persistDraft()
        Log.d(TAG, "手动条目加入待添加列表")
    }

    fun removePending(key: String) {
        if (_uiState.value.isSaving) return
        _uiState.update { it.copy(pending = it.pending - key, error = null) }
        refreshCandidates()
        persistDraft()
        Log.d(TAG, "移除待添加条目")
    }

    /**
     * 「开始获取」：把粘贴的平台链接联网解析成账号/昵称/头像，替换原候选条目。
     * 与扫码页同一条解析通道（[ContactNetworkResolver.getResultInfo] → 平台适配器），
     * 平台差异由适配器和字段注册表决定；类型已由本地识别提供，不让适配器再猜。
     * 获取成功后按钮回到「保存 N 个平台」统一入库，与手动添加的后续流程一致。
     */
    fun fetchLinkProfiles() {
        val state = _uiState.value
        if (state.isSaving || state.isFetchingProfiles || !state.needsProfileFetch) return
        val targets = state.candidates
            .filter { it.fieldKey != null && it.entry != null && it.message == null &&
                platformEntryNeedsFetch(it.fieldKey, it.entry) }
            .mapNotNull { it.entry?.originalLink?.takeIf(String::isNotBlank) } +
            state.pending.filter { (key, entry) -> platformEntryNeedsFetch(key, entry) }
                .mapNotNull { it.value.originalLink?.takeIf(String::isNotBlank) }
        if (targets.isEmpty()) return
        _uiState.update { it.copy(isFetchingProfiles = true, error = null) }
        Log.d(TAG, "开始获取平台资料: count=${targets.size}")
        viewModelScope.launch {
            val failed = mutableListOf<String>()
            for (link in targets) {
                try {
                    val (fieldKey, base) = findEntryByLink(link) ?: continue
                    val type = FIELD_DEF_MAP[fieldKey]?.contactType
                    val network = ContactNetworkResolver.getResultInfo(link, mutableMapOf(), type)
                    val account = network?.contactMap?.entries
                        ?.firstOrNull { PlatformIdExtractor.normalizeToKey(it.key) == PlatformIdExtractor.normalizeToKey(fieldKey) }
                        ?.value?.takeIf(String::isNotBlank)
                    val resolved = account?.let { account -> base.copy(
                        value = account,
                        jumpLink = buildPlatformLink(fieldKey, account),
                        displayName = base.displayName ?: network?.nickname?.takeIf(String::isNotBlank),
                        avatarUrl = base.avatarUrl ?: network?.avatarUrl?.takeIf(String::isNotBlank)
                    ) }
                    if (resolved != null) {
                        applyResolvedEntry(link, resolved)
                        Log.d(TAG, "平台资料获取成功: platform=$fieldKey, hasNickname=${!resolved.displayName.isNullOrBlank()}")
                    } else {
                        failed += "无法从链接中提取${FIELD_DEF_MAP[fieldKey]?.displayName ?: "平台"}账号"
                        Log.d(TAG, "平台资料获取失败: platform=$fieldKey, hasResult=${network != null}")
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.e(TAG, "平台资料获取异常", error)
                    failed += "网络异常，请检查网络后重试"
                }
            }
            _uiState.update { it.copy(isFetchingProfiles = false, error = failed.joinToString("；").ifBlank { null }) }
            refreshPlatformList()
            persistDraft()
        }
    }

    /** 按用户粘贴的原始链接定位待获取条目（候选行优先，其次手动条目）。 */
    private fun findEntryByLink(link: String): Pair<String, PlatformEntry>? {
        val current = _uiState.value
        current.candidates.firstOrNull { it.entry?.originalLink == link && it.fieldKey != null }
            ?.let { return it.fieldKey!! to it.entry!! }
        val pendingMatch = current.pending.entries.firstOrNull { it.value.originalLink == link }
        return pendingMatch?.let { it.key to it.value }
    }

    /** 获取结果按原始链接写回对应候选行或手动条目，不影响其他行。 */
    private fun applyResolvedEntry(link: String, resolved: PlatformEntry) {
        _uiState.update { current ->
            val pendingKey = current.pending.entries.firstOrNull { it.value.originalLink == link }?.key
            current.copy(
                candidates = current.candidates.map { candidate ->
                    if (candidate.entry?.originalLink == link) candidate.copy(entry = resolved) else candidate
                },
                pending = if (pendingKey != null) current.pending + (pendingKey to resolved) else current.pending
            )
        }
    }

    fun back(): Boolean {
        if (_uiState.value.isSaving) return true
        val step = when (_uiState.value.step) {
            AddPlatformStep.FORM -> AddPlatformStep.MANUAL
            AddPlatformStep.MANUAL -> AddPlatformStep.AUTOMATIC
            AddPlatformStep.AUTOMATIC -> return false
        }
        _uiState.update { it.copy(step = step, error = null) }
        refreshPlatformList()
        persistDraft()
        Log.d(TAG, "返回添加平台上一步: step=$step")
        return true
    }

    fun save() {
        if (_uiState.value.isSaving || _uiState.value.isLoading || _uiState.value.isSaved) return
        _uiState.update { it.copy(error = null) }
        refreshCandidates()
        val state = _uiState.value
        val contactId = targetId ?: return
        if (state.error != null || state.candidates.any { it.message != null } || state.additions.isEmpty()) return
        _uiState.update { it.copy(isSaving = true, error = null) }
        Log.d(TAG, "开始保存平台: count=${state.additions.size}")
        viewModelScope.launch {
            try {
                when (val result = repository.addContactPlatforms(contactId, state.additions)) {
                    AddPlatformsResult.Saved -> {
                        savedStateHandle.remove<Bundle>(DRAFT)
                        _uiState.update { it.copy(isSaving = false, isSaved = true) }
                        Log.d(TAG, "平台已存本机: count=${state.additions.size}")
                    }
                    is AddPlatformsResult.Duplicate -> {
                        existingKeys = existingKeys + result.keys
                        _uiState.update { it.copy(isSaving = false, error = "部分平台已添加，请检查后重试") }
                        refreshCandidates()
                        Log.d(TAG, "保存遇到重复平台: count=${result.keys.size}")
                    }
                    AddPlatformsResult.ContactMissing -> {
                        _uiState.update { it.copy(isSaving = false, error = "联系人已不存在，无法添加平台") }
                        Log.d(TAG, "保存中止: 联系人已不存在")
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "保存平台失败", error)
                _uiState.update { it.copy(isSaving = false, error = "保存失败，输入已保留，请重试") }
            }
        }
    }

    private fun refreshCandidates() {
        val state = _uiState.value
        if (state.input.length > MAX_INPUT_LENGTH || state.input.lineSequence().count() > MAX_INPUT_LINES) {
            _uiState.update { it.copy(candidates = emptyList(), error =
                "最多输入 $MAX_INPUT_LINES 行、$MAX_INPUT_LENGTH 个字符，请分批添加") }
            return
        }
        val occupied = (existingKeys + state.pending.keys.map(::normalize)).toMutableSet()
        // 重新解析会重建候选条目；同一原始链接已联网获取过资料时沿用，避免保存前被原始输入覆盖
        val resolved = state.candidates.filter { it.entry?.value != null }
            .associateBy({ it.entry!!.originalLink }, { it.entry!! })
        val candidates = parser(state.input).map { result ->
            val duplicate = result.fieldKey?.let { !occupied.add(normalize(it)) } == true
            val entry = result.entry?.let { parsed ->
                parsed.originalLink?.let(resolved::get) ?: parsed
            }
            PlatformCandidate(result.lineNumber, result.fieldKey, entry,
                result.error ?: if (duplicate) "该平台已添加或在列表中重复，请修改此行" else null)
        }
        _uiState.update { it.copy(candidates = candidates) }
        refreshPlatformList()
    }

    private fun occupiedKeys(): Set<String> = existingKeys + _uiState.value.additions.keys.map(::normalize)

    private fun refreshPlatformList() {
        val state = _uiState.value
        val query = state.query.trim()
        val occupied = occupiedKeys()
        val items = platformItems.filter { item ->
            val def = item.definition
            query.isBlank() || def.displayName.contains(query, true) || def.fieldKey.contains(query, true) ||
                item.initial.equals(query, true) || def.aliases.any { it.contains(query, true) }
        }.map { it.copy(isAdded = normalize(it.definition.fieldKey) in occupied) }
        _uiState.update { it.copy(platforms = items) }
    }

    private fun persistDraft() {
        val state = _uiState.value
        // Bundle 的显式字段不依赖反射或混淆后的 Kotlin 类名。
        savedStateHandle[DRAFT] = Bundle().apply {
            putString("input", state.input)
            putString("step", state.step.name)
            putString("query", state.query)
            putString("selectedKey", state.selectedKey)
            putString("customName", state.customName)
            putString("account", state.account)
            putString("auxiliaryAccount", state.auxiliaryAccount)
            putString("displayName", state.displayName)
            putParcelableArrayList("pending", ArrayList(state.pending.map { (key, entry) ->
                Bundle().apply {
                    putString("key", key)
                    putString("value", entry.value)
                    putString("displayName", entry.displayName)
                    putString("jumpLink", entry.jumpLink)
                    putString("originalLink", entry.originalLink)
                    putString("avatarUrl", entry.avatarUrl)
                }
            }))
        }
    }

    @Suppress("DEPRECATION") // minSdk 26，需要兼容旧版 Bundle 读取接口。
    private fun restoreDraft(): AddPlatformUiState {
        val draft = savedStateHandle.get<Bundle>(DRAFT) ?: return AddPlatformUiState()
        return try {
            val pending = draft.getParcelableArrayList<Bundle>("pending").orEmpty().associate { entry ->
                requireNotNull(entry.getString("key")) to PlatformEntry(
                    displayName = entry.getString("displayName"), jumpLink = entry.getString("jumpLink").orEmpty(),
                    originalLink = entry.getString("originalLink"), value = entry.getString("value"),
                    avatarUrl = entry.getString("avatarUrl"))
            }
            AddPlatformUiState(input = draft.getString("input").orEmpty(),
                step = AddPlatformStep.valueOf(requireNotNull(draft.getString("step"))),
                query = draft.getString("query").orEmpty(), selectedKey = draft.getString("selectedKey").orEmpty(),
                customName = draft.getString("customName").orEmpty(), account = draft.getString("account").orEmpty(),
                auxiliaryAccount = draft.getString("auxiliaryAccount").orEmpty(),
                displayName = draft.getString("displayName").orEmpty(), pending = pending)
        } catch (error: Exception) {
            Log.e(TAG, "无法恢复平台输入草稿", error)
            AddPlatformUiState(error = "无法恢复输入，请重新填写")
        }
    }

    private fun normalize(key: String) = PlatformIdExtractor.normalizeToKey(key)

    companion object {
        private const val TAG = "AddPlatformViewModelTester"
        private const val DRAFT = "platform_draft"
        private const val MAX_INPUT_LENGTH = 20_000
        private const val MAX_INPUT_LINES = 100
        private const val MAX_PLATFORM_NAME_LENGTH = 40
    }
}
