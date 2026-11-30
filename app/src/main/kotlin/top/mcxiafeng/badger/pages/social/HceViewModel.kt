package top.mcxiafeng.badger.pages.social

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ensureCollectionId
import top.mcxiafeng.badger.data.repository.CollectionRepository
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.data.repository.UserProfileRepository
import top.mcxiafeng.badger.domain.SaveScannedContactUseCase
import top.mcxiafeng.badger.nfc.hce.BadgerExchangePayload
import top.mcxiafeng.badger.nfc.hce.HcePrefs
import top.mcxiafeng.badger.nfc.hce.HceReader
import top.mcxiafeng.badger.nfc.hce.HceState
import top.mcxiafeng.badger.network.ContactNetworkResolver
import top.mcxiafeng.badger.network.ContactType
import top.mcxiafeng.badger.network.adapter.PlatformAdapterRegistry
import top.mcxiafeng.badger.ocr.ExtractedContactInfo
import javax.inject.Inject

/**
 * NFC 碰一碰接收结果的展示类型
 *
 * exchange：对方也是 Badger，拿到完整互换数据（双向名片互换）
 * url：对方是普通 URL（或 Badger 关闭时的 NDEF），按 Scanner 命中规则解析后展示
 */
@Immutable
data class HceIncomingContact(
    val name: String,
    val bio: String?,
    val url: String?,
    val isBadgerExchange: Boolean,
    /** Scanner 规则命中的平台类型名（未命中/解析中为 null） */
    val matchedPlatform: String? = null,
    /** 网络解析出的昵称/头像等（命中时才有） */
    val avatarUrl: String? = null,
)

sealed class HceReceiveOutcome {
    data class WaitingInput(val contact: HceIncomingContact) : HceReceiveOutcome()
    data class NotMatched(val url: String) : HceReceiveOutcome()
}

/**
 * HCE 卡模拟 ViewModel
 *
 * - 开关：写入 HcePrefs + 设置 HceState 常驻模拟内容（随平台切换刷新）
 * - 接收：30s 窗口内启用 ReaderMode 读对方，结果经 HceState → 本 VM → 首页 Card Row
 * - 保存：复用 SaveScannedContactUseCase（与扫码保存同一链路）
 */
@HiltViewModel
class HceViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val contactRepository: ContactRepository,
    private val userProfileRepository: UserProfileRepository,
    private val collectionRepository: CollectionRepository,
    private val saveScannedContactUseCase: SaveScannedContactUseCase,
) : ViewModel() {

    private val TAG = "HceViewModelTester"

    /** ReaderMode 激活保持时长（接收模式自动退出后延迟禁用，防系统标签弹窗） */
    private val READER_MODE_DISABLE_DELAY_MS = 3000L

    @Immutable
    data class HceUiState(
        val supported: Boolean = false,
        val enabled: Boolean = false,
        /** 开关打开但名片内容尚未就绪（无平台数据），卡模拟暂时只回私有 AID */
        val emulating: Boolean = false,
        val receiving: Boolean = false,
        val outcome: HceReceiveOutcome? = null,
        val saving: Boolean = false,
    )

    private val _uiState = MutableStateFlow(HceUiState())
    val uiState: StateFlow<HceUiState> = _uiState.asStateFlow()

    private var receiveTimeoutJob: Job? = null
    private var disableReaderJob: Job? = null

    init {
        _uiState.value = _uiState.value.copy(
            supported = isHceSupported(),
            enabled = HcePrefs.isEnabled(appContext),
        )
        HcePrefs.loadProfile(appContext)?.let { HceState.setEmulatedProfile(it.url, it.name, it.bio) }
        HcePrefs.loadPendingIncoming(appContext)?.let(HceState::postExchange)
        observeIncoming()
    }

    /** HCE 支持 = 设备有 NFC 且声明了卡模拟特性 */
    private fun isHceSupported(): Boolean {
        val adapter = android.nfc.NfcAdapter.getDefaultAdapter(appContext) ?: return false
        return appContext.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)
                && adapter.isEnabled
    }

    // --- 开关 ---

    /**
     * 切换卡模拟开关。
     * @param emulatedUrl 当前选中平台的跳转链接（jumpLink）；为空时仅开启私有 AID 互换
     * @param name/bio 我的资料，写入互换载荷
     */
    fun setEnabled(enabled: Boolean, emulatedUrl: String?, name: String?, bio: String?, handler: HceActivityHandler? = null) {
        Log.d(TAG, "HCE 开关切换: enabled=$enabled, url=$emulatedUrl")
        HcePrefs.setEnabled(appContext, enabled)
        if (enabled) applyEmulation(emulatedUrl, name, bio) else {
            HceState.setEmulatedProfile(null, null, null)
            HcePrefs.saveProfile(appContext, null)
        }
        _uiState.value = _uiState.value.copy(enabled = enabled, emulating = enabled && emulatedUrl != null)
        // 开/关即时同步前台分发持有状态（页面可见时）
        if (enabled && !HceReader.isReceiveModeActive()) {
            handler?.enableForegroundDispatch()
        } else {
            handler?.disableForegroundDispatch()
        }
    }

    /** 平台切换/资料变化时刷新常驻模拟内容（开关开着才需要刷新） */
    fun refreshEmulation(emulatedUrl: String?, name: String?, bio: String?) {
        if (!_uiState.value.enabled) return
        applyEmulation(emulatedUrl, name, bio)
        _uiState.value = _uiState.value.copy(emulating = emulatedUrl != null)
    }

    private fun applyEmulation(url: String?, name: String?, bio: String?) {
        val normalizedUrl = url?.takeIf { it.isNotBlank() }
        HceState.setEmulatedProfile(normalizedUrl, name, bio)
        HcePrefs.saveProfile(appContext, HcePrefs.Profile(name.orEmpty(), bio, normalizedUrl))
    }

    // --- 前台分发生命周期 ---

    /**
     * 页面可见且卡模拟开启时启用前台分发（Activity onResume 侧调用）；
     * 接收模式中不启用（ReaderMode 物理互斥）。
     */
    fun onResumeForegroundDispatch(handler: HceActivityHandler) {
        if (_uiState.value.enabled && !HceReader.isReceiveModeActive()) {
            handler.enableForegroundDispatch()
        }
    }

    /** 页面不可见（Activity onPause 侧调用）必须关闭，前台分发只在可见时持有 */
    fun onPauseForegroundDispatch(handler: HceActivityHandler) {
        handler.disableForegroundDispatch()
    }

    // --- 接收模式 ---

    /** 启动 30s 接收窗口：读卡器角色去碰对方（本机卡模拟临时暂停） */
    fun startReceive(handler: HceActivityHandler) {
        if (!_uiState.value.enabled) {
            Log.d(TAG, "卡模拟未开启，忽略接收请求")
            return
        }
        if (HceReader.isReceiveModeActive()) {
            Log.d(TAG, "已在接收模式中，忽略重复启动")
            return
        }
        Log.d(TAG, "启动接收模式")
        // ReaderMode 与前台分发物理互斥：先禁 F-D，ReaderMode 延迟禁用后再恢复
        handler.disableForegroundDispatch()
        HceReader.startReceiveMode()
        _uiState.value = _uiState.value.copy(receiving = true)

        handler.enableReaderMode { tag ->
            Log.d(TAG, "接收模式发现标签: ${tag.techList.toList()}")
            viewModelScope.launch(Dispatchers.IO) {
                HceReader.onTagDiscovered(tag)
                withContext(Dispatchers.Main) { exitReceiveMode(handler) }
            }
        }

        // 窗口超时自动退出；读到结果时 HceReader 会先 clearReceiveMode，此协程随后禁用 ReaderMode
        receiveTimeoutJob?.cancel()
        receiveTimeoutJob = viewModelScope.launch {
            delay(HceReader.RECEIVE_MODE_WINDOW_MS)
            Log.d(TAG, "接收窗口超时，退出")
            exitReceiveMode(handler)
        }
    }

    fun cancelReceive(handler: HceActivityHandler) {
        Log.d(TAG, "手动取消接收模式")
        HceReader.cancelReceiveMode()
        exitReceiveMode(handler)
    }

    private fun exitReceiveMode(handler: HceActivityHandler) {
        receiveTimeoutJob?.cancel()
        receiveTimeoutJob = null
        // 延迟禁用 ReaderMode：标签仍在场时立即禁用会让系统抢到分发权弹"选择操作"；
        // 期间再次启动接收会先取消本任务，避免新会话被旧延迟禁用杀掉
        disableReaderJob?.cancel()
        disableReaderJob = viewModelScope.launch {
            delay(READER_MODE_DISABLE_DELAY_MS)
            try {
                handler.disableReaderMode()
                // ReaderMode 释放后恢复前台分发，接管系统标签 intent
                handler.enableForegroundDispatch()
                Log.d(TAG, "ReaderMode 已禁用，卡模拟恢复，前台分发重新接管")
            } catch (e: Exception) {
                Log.e(TAG, "禁用 ReaderMode 失败", e)
            }
        }
        _uiState.value = _uiState.value.copy(receiving = false)
    }

    /**
     * 前台分发送来的系统标签：本机 NFC 轮询侧赢得角色竞争、把对方手机当
     * 标签读到时走这里（代替系统弹浏览器/选择框）。走被动路径读对方，
     * 不占用也不清除显式接收模式窗口。
     */
    fun onNfcIntent(tag: android.nfc.Tag?) {
        if (tag == null) {
            Log.w(TAG, "前台分发 intent 无 Tag（可能为 immutable PendingIntent 旧问题），忽略")
            return
        }
        if (!_uiState.value.enabled) {
            Log.d(TAG, "前台分发收到标签但卡模拟未开启，忽略")
            return
        }
        Log.d(TAG, "前台分发收到标签: ${tag.techList.toList()}")
        viewModelScope.launch(Dispatchers.IO) {
            HceReader.onTagDiscoveredPassively(tag)
        }
    }

    // --- 接收结果 → UI ---

    private fun observeIncoming() {
        viewModelScope.launch {
            HceState.incomingExchange.collect { payload ->
                if (payload != null) {
                    _uiState.value = _uiState.value.copy(
                        outcome = HceReceiveOutcome.WaitingInput(
                            HceIncomingContact(
                                name = payload.name,
                                bio = payload.bio,
                                url = payload.url,
                                isBadgerExchange = true,
                            )
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            HceState.incomingUrl.collect { url ->
                if (url != null) {
                    _uiState.value = _uiState.value.copy(outcome = null)
                    resolveUrlToOutcome(url)
                }
            }
        }
    }

    /** URL 命中 Scanner 平台规则 → 网络解析昵称/头像；未命中 → NotMatched（单向传输提示） */
    private fun resolveUrlToOutcome(url: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val (type, resolvedUrl) = PlatformAdapterRegistry.resolveContentType(url)
                if (type == ContactType.None) {
                    Log.d(TAG, "URL 未命中平台规则: $url")
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(outcome = HceReceiveOutcome.NotMatched(url))
                    }
                    return@launch
                }
                val result = ContactNetworkResolver.getResultInfo(resolvedUrl, mutableMapOf(), type)
                val contact = if (result != null && result.nickname.isNotBlank()) {
                    HceIncomingContact(
                        name = result.nickname,
                        bio = result.description.ifBlank { null },
                        url = resolvedUrl,
                        isBadgerExchange = false,
                        matchedPlatform = type.name,
                        avatarUrl = result.avatarUrl.ifBlank { null },
                    )
                } else {
                    // 平台类型命中但网络解析失败：仍给 Card Row，名字用 URL 兜底
                    HceIncomingContact(
                        name = type.name,
                        bio = null,
                        url = resolvedUrl,
                        isBadgerExchange = false,
                        matchedPlatform = type.name,
                    )
                }
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(outcome = HceReceiveOutcome.WaitingInput(contact))
                }
            } catch (e: Exception) {
                Log.e(TAG, "URL 解析失败: $url", e)
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(outcome = HceReceiveOutcome.NotMatched(url))
                }
            }
        }
    }

    // --- 保存/忽略 ---

    /** √：保存对方名片（互换含对方 URL 平台条目；纯 URL 落 website 条目），复用扫码保存链路 */
    fun saveIncoming() {
        val outcome = _uiState.value.outcome as? HceReceiveOutcome.WaitingInput ?: return
        val contact = outcome.contact
        Log.d(TAG, "保存碰一碰联系人: name=${contact.name}")
        _uiState.value = _uiState.value.copy(saving = true)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val platforms = contact.url?.takeIf { it.startsWith("http") }?.let { mapOf("website" to it) } ?: emptyMap()
                val info = ExtractedContactInfo(
                    name = contact.name,
                    rawText = contact.url ?: contact.name,
                    platforms = platforms,
                )
                val newContact = Contact(
                    name = contact.name,
                    bio = contact.bio,
                    note = if (contact.isBadgerExchange) "Badger 碰一碰互换" else "NFC 碰一碰",
                )
                saveScannedContactUseCase(
                    contact = newContact,
                    extractedInfo = info,
                    collectionId = ensureCollectionId(collectionRepository, null),
                    sourceType = "nfc_hce",
                    rawData = contact.url,
                )
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(outcome = null, saving = false)
                    HceState.clearIncoming()
                    HcePrefs.clearPendingIncoming(appContext)
                }
            } catch (e: Exception) {
                Log.e(TAG, "保存碰一碰联系人失败", e)
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(saving = false)
                }
            }
        }
    }

    /** X：不保存，直接丢弃当前结果 */
    fun dismissIncoming() {
        Log.d(TAG, "丢弃碰一碰接收结果")
        _uiState.value = _uiState.value.copy(outcome = null)
        HceState.clearIncoming()
        HcePrefs.clearPendingIncoming(appContext)
    }

    override fun onCleared() {
        super.onCleared()
        // VM 销毁不关卡模拟——Service 常驻由系统管理，开关状态在 HcePrefs
    }
}
