package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.CardCollection
import top.mcxiafeng.badger.data.PersonContactAnchor
import top.mcxiafeng.badger.data.PersonContactRow
import top.mcxiafeng.badger.data.PersonContactSection
import top.mcxiafeng.badger.data.MY_CONTACT_ID
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.data.UserProfile
import top.mcxiafeng.badger.data.repository.CollectionRepository
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.data.repository.TagRepository
import top.mcxiafeng.badger.data.repository.UserProfileRepository
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.ui.components.QrSharePlatform
import javax.inject.Inject

@Immutable
data class PersonSelectionState(
    val enabled: Boolean = false,
    val ids: Set<Long> = emptySet(),
    val selectingAll: Boolean = false,
    val allSelected: Boolean = false,
    val deleting: Boolean = false,
    /** 批量添加到名片夹/打标签进行中：与 deleting 同理，操作期间禁用全部批量动作 */
    val applying: Boolean = false,
)

/** The scope owning this session is cancelled when the applied query changes. */
class PersonPagingSession(
    val query: String,
    val rows: Flow<PagingData<PersonContactRow>>,
    val sections: Flow<List<PersonContactSection>>,
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class PersonViewModel @Inject constructor(
    private val repository: ContactRepository,
    private val userProfileRepository: UserProfileRepository,
    private val tagRepository: TagRepository,
    private val collectionRepository: CollectionRepository,
) : ViewModel() {
    private val _searchQuery = MutableStateFlow("")
    val searchQuery = _searchQuery.asStateFlow()
    private var sessionScope = newSessionScope()
    private val _pagingSession = MutableStateFlow(createSession(""))
    val pagingSession = _pagingSession.asStateFlow()
    val letterCounts = repository.getLetterIndex()
    val contactCount: StateFlow<Int> = letterCounts
        .map { items ->
            val total = items.sumOf { letter -> letter.count }
            Log.d(TAG, "联系人总数更新为 $total")
            total
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), 0)
    private val loadedIds = MutableStateFlow<List<Long>>(emptyList())
    val contactTagsMap: StateFlow<Map<Long, List<Tag>>> = loadedIds.flatMapLatest { ids ->
        if (ids.isEmpty()) flowOf(emptyMap()) else tagRepository.observeTagsForContacts(ids)
            .map { tags -> tags.mapValues { (_, values) -> values.filter { it.showDot } } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyMap())
    private val _selection = MutableStateFlow(PersonSelectionState())
    val selection = _selection.asStateFlow()
    /** 批量选择弹窗数据：仅在弹窗收集（WhileSubscribed）时查询，列表页常态零开销；null = 首次加载中 */
    val pickerCollections: StateFlow<List<CardCollection>?> = collectionRepository.getAllCollections()
        .map<List<CardCollection>, List<CardCollection>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)
    val pickerTags: StateFlow<List<Tag>?> = tagRepository.observeAllTags()
        .map<List<Tag>, List<Tag>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private val _userProfile = MutableStateFlow<UserProfile?>(null)
    val userProfile = _userProfile.asStateFlow()

    init {
        viewModelScope.launch {
            _searchQuery.debounce(SEARCH_DEBOUNCE_MS).collect { raw ->
                val query = raw.trim()
                if (query != _pagingSession.value.query) changeSession(query)
            }
        }
        viewModelScope.launch {
            combine(userProfileRepository.getUserProfile(), repository.observeContactById(MY_CONTACT_ID)) { row, me ->
                UserProfile(name = me?.name ?: row?.name.orEmpty(), avatarPath = me?.avatarPath,
                    cardImagePath = row?.cardImagePath, bio = me?.bio, defaultPlatform = row?.defaultPlatform,
                    updateTime = me?.updateTime ?: row?.updateTime ?: 0L)
            }.collect { _userProfile.value = it }
        }
    }

    private fun newSessionScope() = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]))

    private fun createSession(query: String): PersonPagingSession {
        Log.d(TAG, "Create bounded database pager; search=${query.isNotEmpty()}")
        return PersonPagingSession(query,
            Pager(PAGING_CONFIG) { repository.personPagingSource(query) }.flow.cachedIn(sessionScope),
            repository.observePersonSections(query))
    }

    private fun changeSession(query: String) {
        sessionScope.cancel()
        sessionScope = newSessionScope()
        loadedIds.value = emptyList()
        _selection.value = PersonSelectionState()
        _pagingSession.value = createSession(query)
        Log.d(TAG, "Search session changed; old pages and selection released")
    }

    fun updateSearchQuery(query: String) { _searchQuery.value = query }

    fun updateLoadedContactIds(ids: List<Long>) {
        val bounded = ids.distinct().sorted()
        if (bounded != loadedIds.value) {
            loadedIds.value = bounded
            Log.d(TAG, "Observe tags for ${bounded.size} loaded contacts")
        }
    }

    /** A picker can open with an existing choice already checked. */
    fun enterSelection(initial: Set<Long> = emptySet()) {
        if (_selection.value.enabled) return
        _selection.value = PersonSelectionState(enabled = true, ids = initial.filter { it != MY_CONTACT_ID }.toSet())
        Log.d(TAG, "Entered contact selection; preselected=${_selection.value.ids.size}")
    }

    fun toggleSelection(id: Long) {
        val state = _selection.value
        if (id == MY_CONTACT_ID || !state.enabled || state.selectingAll || state.deleting || state.applying) return
        Log.d(TAG, "Toggle contact selection")
        _selection.value = state.copy(ids = if (id in state.ids) state.ids - id else state.ids + id,
            allSelected = false)
    }

    fun exitSelection() {
        if (_selection.value.applying) return
        _selection.value = PersonSelectionState()
    }

    fun toggleSelectAll() {
        val selection = _selection.value
        if (!selection.enabled || selection.selectingAll || selection.deleting || selection.applying) return
        if (selection.allSelected) {
            _selection.value = PersonSelectionState(enabled = true)
            return
        }
        val query = _pagingSession.value.query
        val pending = selection.copy(selectingAll = true)
        _selection.value = pending
        viewModelScope.launch {
            try {
                val ids = repository.getPersonContactIds(query).toSet()
                if (_selection.value === pending) {
                    _selection.value = PersonSelectionState(enabled = true, ids = ids, allSelected = true)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Select-all failed", error)
                if (_selection.value === pending) _message.value = "全选失败，请重试"
            } finally {
                // Exiting and reopening selection can happen while the same query remains active.
                if (_selection.value === pending) _selection.value = selection
            }
        }
    }

    suspend fun resolveAnchor(query: String, anchor: PersonContactAnchor): Int = repository.getPersonAnchorPosition(query, anchor)

    internal suspend fun loadContactSharePlatforms(contactId: Long): Result<List<QrSharePlatform>> = try {
        val platforms = repository.getContactPlatforms(contactId).mapNotNull { platform ->
            val qrContent = platform.jumpLink.ifBlank { platform.value.orEmpty() }
            if (qrContent.isBlank()) return@mapNotNull null
            val label = FIELD_DEF_MAP[platform.platformKey]?.displayName ?: platform.platformKey
            val accountId = platform.value?.trim()?.takeIf { value ->
                // Older records may store a URL in the account field too.
                platform.platformKey != "website" && ACCOUNT_ID_PATTERN.matches(value) &&
                    !value.startsWith("www.", ignoreCase = true)
            }
            QrSharePlatform(platform.platformKey, label, qrContent, accountId)
        }
        Log.d(TAG, "Loaded ${platforms.size} shareable contact platforms; ${platforms.count { it.accountId != null }} with account IDs")
        Result.success(platforms)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.e(TAG, "Could not load contact share platforms", error)
        Result.failure(error)
    }

    /** Returns only after the database write; failures leave selection and rows intact. */
    suspend fun deleteSelectedContacts(): Boolean {
        val selection = _selection.value
        if (!selection.enabled || selection.ids.isEmpty() || selection.selectingAll || selection.deleting || selection.applying) return false
        val ids = selection.ids.toList()
        val pending = selection.copy(deleting = true)
        _selection.value = pending
        return try {
            repository.deleteByIds(ids)
            Log.d(TAG, "Deleted ${ids.size} contacts in database")
            _message.value = "已删除 ${ids.size} 个联系人"
            if (_selection.value === pending) exitSelection()
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Contact deletion failed", error)
            _message.value = "删除失败，请重试"
            false
        } finally {
            if (_selection.value === pending) _selection.value = selection
        }
    }

    fun consumeMessage() { _message.value = null }

    /** 批量弹窗内"新建名片夹"；返回新 id 供弹窗自动勾选 */
    suspend fun createPickerCollection(name: String): Long {
        val id = collectionRepository.insertCollection(CardCollection(name = name.trim()))
        Log.d(TAG, "Created picker collection; id=$id name=$name")
        return id
    }

    /** 批量弹窗内"新建标签"；返回新 id 供弹窗自动勾选 */
    suspend fun createPickerTag(name: String): Long {
        val id = tagRepository.upsertTag(name.trim())
        Log.d(TAG, "Created picker tag; id=$id name=$name")
        return id
    }

    /** 把选中的联系人批量加入名片夹；已在夹中的跳过。完成后退出多选并提示。
     *  在 viewModelScope 内执行：确认后多选栏随 selection 退出而卸载，写入不受 UI 生命周期影响。 */
    fun addSelectedToCollections(collectionIds: List<Long>) {
        val selection = _selection.value
        if (!selection.enabled || selection.ids.isEmpty() || selection.selectingAll ||
            selection.deleting || selection.applying || collectionIds.isEmpty()) return
        val ids = selection.ids.toList()
        val pending = selection.copy(applying = true)
        _selection.value = pending
        viewModelScope.launch {
            try {
                val added = collectionRepository.addContactsToCollections(ids, collectionIds)
                Log.d(TAG, "Added $added collection links for ${ids.size} contacts")
                _message.value = if (added == 0) "所选联系人已在这些名片夹中"
                else "已将 ${ids.size} 位联系人加入 ${collectionIds.size} 个名片夹"
                if (_selection.value === pending) _selection.value = PersonSelectionState()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Batch add to collections failed", error)
                _message.value = "添加名片夹失败，请重试"
            } finally {
                if (_selection.value === pending) _selection.value = selection
            }
        }
    }

    /** 给选中的联系人批量打标签；已挂的跳过（保留原关联元数据）。完成后退出多选并提示。
     *  在 viewModelScope 内执行：确认后多选栏随 selection 退出而卸载，写入不受 UI 生命周期影响。 */
    fun tagSelectedContacts(tagIds: List<Long>) {
        val selection = _selection.value
        if (!selection.enabled || selection.ids.isEmpty() || selection.selectingAll ||
            selection.deleting || selection.applying || tagIds.isEmpty()) return
        val ids = selection.ids.toList()
        val pending = selection.copy(applying = true)
        _selection.value = pending
        viewModelScope.launch {
            try {
                val added = tagRepository.addTagsToContacts(tagIds, ids)
                Log.d(TAG, "Added $added tag links for ${ids.size} contacts")
                _message.value = if (added == 0) "所选联系人已有这些标签"
                else "已为 ${ids.size} 位联系人打上 ${tagIds.size} 个标签"
                if (_selection.value === pending) _selection.value = PersonSelectionState()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Batch tagging failed", error)
                _message.value = "打标签失败，请重试"
            } finally {
                if (_selection.value === pending) _selection.value = selection
            }
        }
    }

    /** Long-press menu deletion for one contact; the result surfaces through [message]. */
    fun deleteContact(id: Long) {
        viewModelScope.launch {
            try {
                repository.deleteByIds(listOf(id))
                Log.d(TAG, "Deleted contact $id from long-press menu")
                _message.value = "已删除联系人"
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Contact deletion failed", error)
                _message.value = "删除失败，请重试"
            }
        }
    }

    fun refreshUserProfile() {
        viewModelScope.launch {
            val row = userProfileRepository.getUserProfileOnce()
            val me = repository.getContactById(MY_CONTACT_ID)
            _userProfile.value = UserProfile(name = me?.name ?: row?.name.orEmpty(), avatarPath = me?.avatarPath,
                cardImagePath = row?.cardImagePath, bio = me?.bio, defaultPlatform = row?.defaultPlatform,
                updateTime = me?.updateTime ?: row?.updateTime ?: 0L)
            Log.d(TAG, "Refreshed profile header")
        }
    }

    companion object {
        private const val TAG = "PersonViewModelTester"
        private val ACCOUNT_ID_PATTERN = Regex("""@?[\p{L}\p{N}_][\p{L}\p{N}_.-]*""")
        private const val SEARCH_DEBOUNCE_MS = 300L
        private const val STOP_TIMEOUT_MS = 5_000L
        const val PAGE_SIZE = 30
        const val MAX_CACHED_CONTACTS = 180
        val PAGING_CONFIG = PagingConfig(pageSize = PAGE_SIZE, initialLoadSize = PAGE_SIZE * 2,
            prefetchDistance = PAGE_SIZE / 2, enablePlaceholders = true,
            maxSize = MAX_CACHED_CONTACTS, jumpThreshold = PAGE_SIZE * 3)
    }
}
