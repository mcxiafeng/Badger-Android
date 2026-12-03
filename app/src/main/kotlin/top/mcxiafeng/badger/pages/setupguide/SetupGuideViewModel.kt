package top.mcxiafeng.badger.pages.setupguide

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import top.mcxiafeng.badger.domain.ResolvePlatformEntryUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.MY_CONTACT_ID
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.domain.platformNicknameOrNull
import top.mcxiafeng.badger.network.adapter.PlatformAdapterRegistry
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import javax.inject.Inject

private const val STEP_KEY = "setup_step"
private const val NAME_KEY = "setup_name"
private const val AVATAR_KEY = "setup_avatar"
private const val CROP_KEY = "setup_crop"
private const val ORDER_KEY = "setup_platform_order"

@HiltViewModel
class SetupGuideViewModel @Inject constructor(
    private val contactRepository: ContactRepository,
    private val assets: SetupGuideAssets,
    private val savedState: SavedStateHandle,
    private val profileResolver: ResolvePlatformEntryUseCase,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SetupGuideUiState(
        step = SetupStep.entries.firstOrNull { it.name == savedState.get<String>(STEP_KEY) } ?: SetupStep.Welcome,
        nameInput = savedState[NAME_KEY], manualAvatarPath = savedState[AVATAR_KEY], cropUri = savedState[CROP_KEY],
    ))
    internal val uiState = _uiState.asStateFlow()
    private var profileJob: Job? = null
    private var enrichmentJob: Job? = null
    private var enrichmentRequest: SetupProfileRequest? = null
    private val profileAttempts = mutableMapOf<SetupProfileRequest, SetupProfileStatus>()

    init {
        Log.d(TAG, "初始化三步引导")
        retryLoad()
        observeAvatar()
    }

    internal fun retry() {
        val pending = _uiState.value.failedPlatform
        if (pending == null) retryLoad() else persistPlatform(pending.key, pending.entry)
    }

    internal fun retryLoad() {
        profileJob?.cancel()
        _uiState.update { it.copy(error = null) }
        profileJob = viewModelScope.launch {
            try {
                combine(contactRepository.observeContactById(MY_CONTACT_ID),
                    contactRepository.observeContactPlatforms(MY_CONTACT_ID)) { me, platforms -> me to platforms }
                    .collect { (me, platforms) -> applyProfile(requireNotNull(me), platforms) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "读取引导资料失败", e)
                _uiState.update { it.copy(isLoaded = false, error = "资料读取失败，请重试") }
            }
        }
    }

    private fun applyProfile(me: Contact, platforms: List<ContactPlatform>) {
        val valid = platforms.filter { it.jumpLink.isNotBlank() || !it.value.isNullOrBlank() }
        val order = savedState.get<ArrayList<String>>(ORDER_KEY).orEmpty().toMutableList()
        valid.sortedBy { it.id }.forEach { if (it.platformKey !in order) order.add(it.platformKey) }
        savedState[ORDER_KEY] = ArrayList(order)
        val ordered = valid.sortedBy { order.indexOf(it.platformKey) }.map { it.toSetupPlatform() }
        _uiState.update { it.copy(isLoaded = true, platforms = ordered,
            existingName = me.name.trim().takeIf { name -> name.isNotEmpty() && name != DEFAULT_PROFILE_NAME },
            existingAvatarPath = me.avatarPath?.takeIf(String::isNotBlank),
            existingAvatarUrl = me.avatarUrl?.takeIf(String::isNotBlank)) }
        Log.d(TAG, "引导资料更新: platforms=${ordered.size}, manualName=${_uiState.value.nameInput != null}")
        refreshProfileSuggestion()
    }

    private fun refreshProfileSuggestion() {
        val state = _uiState.value
        val platform = state.platforms.firstOrNull()
        if (state.step != SetupStep.Profile || state.isSaving || state.isCompleted || platform == null) {
            cancelProfileFetch()
            return
        }
        if (enrichmentRequest != platform.request) cancelProfileFetch()
        enrichmentRequest = platform.request
        val status = profileAttempts[platform.request] ?: when {
            platform.nickname != null && !platform.entry.avatarUrl.isNullOrBlank() -> SetupProfileStatus.Available
            !profileResolver.canFetchProfile(platform.key) -> SetupProfileStatus.Unsupported
            else -> SetupProfileStatus.Idle
        }
        _uiState.update { it.copy(profileStatus = status) }
        if (status == SetupProfileStatus.Idle) fetchProfile(platform)
    }

    private fun cancelProfileFetch() {
        enrichmentJob?.cancel()
        enrichmentJob = null
        enrichmentRequest?.let { if (profileAttempts[it] == SetupProfileStatus.Fetching) profileAttempts.remove(it) }
        enrichmentRequest = null
        _uiState.update { it.copy(profileStatus = SetupProfileStatus.Idle) }
    }

    private fun fetchProfile(platform: SetupPlatform) {
        val request = platform.request
        profileAttempts[request] = SetupProfileStatus.Fetching
        _uiState.update { it.copy(profileStatus = SetupProfileStatus.Fetching) }
        Log.d(TAG, "开始补全首个平台资料: platform=${platform.key}")
        enrichmentJob = viewModelScope.launch {
            try {
                val resolved = profileResolver(platform.key, platform.entry)
                currentCoroutineContext().ensureActive()
                val saved = resolved?.let {
                    contactRepository.enrichContactPlatform(MY_CONTACT_ID, platform.key, platform.entry, it)
                }?.toSetupPlatform()
                currentCoroutineContext().ensureActive()
                val hasMetadata = saved?.nickname != null || !saved?.entry?.avatarUrl.isNullOrBlank()
                val status = if (hasMetadata) SetupProfileStatus.Available else SetupProfileStatus.Unavailable
                profileAttempts[request] = status
                _uiState.update { state -> state.copy(profileStatus = status,
                    platforms = state.platforms.map {
                        if (it.request == request && saved != null) saved else it
                    }) }
                Log.d(TAG, "首个平台资料获取结束: platform=${platform.key}, status=$status")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "首个平台资料获取失败，允许使用当前资料继续", e)
                profileAttempts[request] = SetupProfileStatus.Failed
                _uiState.update { it.copy(profileStatus = SetupProfileStatus.Failed) }
            }
        }
    }

    private fun observeAvatar() {
        viewModelScope.launch {
            uiState.map { it.avatarPath to it.avatarUrl }.distinctUntilChanged().collectLatest { (path, url) ->
                _uiState.update { it.copy(avatarBitmap = null, isLoadingAvatar = path != null || url != null) }
                try {
                    val bitmap = assets.loadAvatar(path, url)
                    _uiState.update { it.copy(avatarBitmap = bitmap) }
                    Log.d(TAG, "头像预览更新: available=${bitmap != null}")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "头像预览加载失败，保留资料与图片引用", e)
                } finally {
                    _uiState.update { it.copy(isLoadingAvatar = false) }
                }
            }
        }
    }

    internal fun next() {
        val state = _uiState.value
        if (state.isBusy || state.isCompleted || state.cropUri != null || state.editingPlatform != null) return
        when (state.step) {
            SetupStep.Welcome -> changeStep(SetupStep.Platforms)
            SetupStep.Platforms -> if (state.isLoaded) changeStep(SetupStep.Profile)
            SetupStep.Profile -> complete()
        }
    }

    internal fun back() {
        val state = _uiState.value
        if (state.isBusy || state.isCompleted) return
        when (state.step) {
            SetupStep.Profile -> changeStep(SetupStep.Platforms)
            SetupStep.Platforms -> changeStep(SetupStep.Welcome)
            SetupStep.Welcome -> Unit
        }
    }

    private fun changeStep(step: SetupStep) {
        savedState[STEP_KEY] = step.name
        _uiState.update { it.copy(step = step) }
        Log.d(TAG, "引导步骤: $step")
        refreshProfileSuggestion()
    }

    internal fun updateName(name: String) {
        if (_uiState.value.isBusy) return
        savedState[NAME_KEY] = name
        _uiState.update { it.copy(nameInput = name, error = null) }
        Log.d(TAG, "昵称已手动编辑: empty=${name.isBlank()}")
    }

    internal fun selectAvatar(uri: String?) {
        if (_uiState.value.isBusy) return
        savedState[CROP_KEY] = uri
        _uiState.update { it.copy(cropUri = uri) }
        Log.d(TAG, "头像裁剪状态: active=${uri != null}")
    }

    internal fun saveAvatar(bitmap: Bitmap) {
        if (_uiState.value.isBusy) return
        savedState[CROP_KEY] = null
        _uiState.update { it.copy(isSavingAvatar = true, cropUri = null, error = null) }
        viewModelScope.launch {
            try {
                val path = assets.saveAvatar(bitmap)
                savedState[AVATAR_KEY] = path
                _uiState.update { it.copy(manualAvatarPath = path) }
                Log.d(TAG, "手动头像已保存，后续平台资料不覆盖")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "保存头像失败", e)
                _uiState.update { it.copy(error = "头像保存失败，请重新选择") }
            } finally {
                _uiState.update { it.copy(isSavingAvatar = false) }
            }
        }
    }

    internal fun editPlatform(platform: SetupPlatform?) {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(editingPlatform = platform, error = null) }
        Log.d(TAG, "平台编辑状态: active=${platform != null}")
    }

    internal fun savePlatform(key: String, entry: PlatformEntry) {
        if (_uiState.value.isBusy) return
        val original = _uiState.value.editingPlatform ?: return
        persistPlatform(key, entry, original.entry)
    }

    private fun persistPlatform(key: String, entry: PlatformEntry, previous: PlatformEntry? = null) {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(isSyncing = true, editingPlatform = null,
            failedPlatform = null, error = null) }
        viewModelScope.launch {
            var submission = entry
            try {
                if (previous != null) submission = resolvePlatform(key, entry, previous)
                contactRepository.updateContactPlatform(MY_CONTACT_ID, key, submission)
                _uiState.update { it.copy(editingPlatform = null) }
                Log.d(TAG, "平台资料已保存")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "保存平台失败", e)
                _uiState.update { it.copy(editingPlatform = null, failedPlatform = SetupPlatform(key, submission),
                    error = "平台保存失败，请重试") }
            } finally {
                _uiState.update { it.copy(isSyncing = false) }
            }
        }
    }

    private suspend fun resolvePlatform(key: String, entry: PlatformEntry, previous: PlatformEntry): PlatformEntry {
        val adapter = FIELD_DEF_MAP[key]?.contactType?.let(PlatformAdapterRegistry::getAdapter)
        if (adapter?.canSync != true) return entry
        val changed = previous.value != entry.value || previous.jumpLink != entry.jumpLink
        if (!changed && !entry.displayName.isNullOrBlank() && !entry.avatarUrl.isNullOrBlank()) return entry
        return try {
            val result = withContext(Dispatchers.IO) {
                adapter.resolve(entry.jumpLink.ifBlank { entry.value.orEmpty() })
            } ?: return entry
            val manualName = entry.displayName?.takeIf { it.isNotBlank() && it != previous.displayName }
            entry.copy(displayName = manualName ?: platformNicknameOrNull(key, result.name, entry) ?: entry.displayName,
                avatarUrl = result.avatarUrl ?: entry.avatarUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "平台信息获取失败，保留手动资料", e)
            entry
        }
    }

    private fun complete() {
        val state = _uiState.value
        if (!state.canContinue) return
        cancelProfileFetch()
        _uiState.update { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            try {
                val avatar = avatarForSave(state)
                val name = if (state.nameInput != null) state.effectiveName ?: DEFAULT_PROFILE_NAME
                    else state.effectiveName
                contactRepository.updateContactIdentity(MY_CONTACT_ID, name, avatar, state.avatarUrl)
                assets.complete()
                _uiState.update { it.copy(isCompleted = true) }
                Log.d(TAG, "名片确认成功")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "名片确认失败", e)
                _uiState.update { it.copy(error = "保存失败，请重试") }
            } finally {
                _uiState.update { it.copy(isSaving = false) }
            }
        }
    }

    private suspend fun avatarForSave(state: SetupGuideUiState): String? {
        if (state.avatarPath != null) return state.avatarPath
        if (state.avatarUrl == null) return null
        val bitmap = state.avatarBitmap
        if (bitmap == null) {
            Log.d(TAG, "使用当前资料完成引导，保留头像引用但不等待下载")
            return null
        }
        return assets.saveAvatar(bitmap)
    }
}
