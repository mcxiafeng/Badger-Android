package top.mcxiafeng.badger.pages.social

import android.content.Context
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.content.pm.PackageManager
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.domain.SaveNfcContactUseCase
import top.mcxiafeng.badger.nfc.hce.BadgerExchangePayload
import top.mcxiafeng.badger.nfc.hce.HceExchangeResult
import top.mcxiafeng.badger.nfc.hce.HcePrefs
import top.mcxiafeng.badger.nfc.hce.HceReader
import javax.inject.Inject

@Immutable
data class HceIncomingContact(val id: String, val name: String, val bio: String?, val url: String?)

@HiltViewModel
class HceViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val scope: AccountScope,
    private val accounts: AccountStore,
    private val saveContact: SaveNfcContactUseCase,
) : ViewModel() {
    @Immutable
    data class HceUiState(
        val supported: Boolean = false,
        val enabled: Boolean = false,
        val accepting: Boolean = true,
        val receiving: Boolean = false,
        val contact: HceIncomingContact? = null,
        val saving: Boolean = false,
        val retryAvailable: Boolean = false,
        val message: String? = null,
    )

    private val _uiState = MutableStateFlow(HceUiState())
    val uiState: StateFlow<HceUiState> = _uiState.asStateFlow()
    private var active: HceActivityHandler? = null
    private var readJob: Job? = null
    private var timeout: Job? = null
    private var generation = 0L

    init {
        refreshHardware()
        _uiState.value = _uiState.value.copy(enabled = HcePrefs.isEnabled(appContext, scope),
            accepting = HcePrefs.isAccepting(appContext, scope))
        viewModelScope.launch {
            HcePrefs.revision.collect { refreshInbox() }
        }
    }

    fun refreshHardware() {
        val supported = NfcAdapter.getDefaultAdapter(appContext) != null &&
            appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)
        _uiState.value = _uiState.value.copy(supported = supported)
    }

    fun setEnabled(enabled: Boolean, url: String?, name: String?, bio: String?) {
        if (!enabled) cancelReceive()
        if (!HcePrefs.setEnabled(appContext, scope, enabled, shareProfile(url, name, bio))) {
            setMessage("无法更新碰一碰分享设置")
            return
        }
        _uiState.value = _uiState.value.copy(enabled = enabled, message = null)
    }

    fun setAccepting(accepting: Boolean) {
        if (HcePrefs.setAccepting(appContext, scope, accepting)) {
            _uiState.value = _uiState.value.copy(accepting = accepting)
        } else setMessage("无法更新名片接收设置")
    }

    fun refreshEmulation(url: String?, name: String?, bio: String?) {
        if (!_uiState.value.enabled || !isCurrent()) return
        if (!HcePrefs.saveProfile(appContext, scope, shareProfile(url, name, bio))) setMessage("无法更新 NFC 分享名片")
    }

    private fun shareProfile(url: String?, name: String?, bio: String?) = BadgerExchangePayload(
        name.orEmpty(), bio?.takeIf(String::isNotBlank), url?.takeIf(BadgerExchangePayload::isShareUrl),
    )

    fun startReceive(handler: HceActivityHandler, retry: Boolean = false) {
        if (!_uiState.value.enabled || active != null || !isCurrent()) return
        if (NfcAdapter.getDefaultAdapter(appContext)?.isEnabled != true) {
            setMessage("请先在系统设置中开启 NFC")
            return
        }
        val token = ++generation
        val started = handler.enableReaderMode { tag ->
            viewModelScope.launch { onTag(tag, token, retry) }
        }
        if (!started) {
            setMessage("无法启动 NFC 交换，请结束当前 NFC 操作后重试")
            return
        }
        active = handler
        _uiState.value = _uiState.value.copy(receiving = true, message = null)
        timeout = viewModelScope.launch {
            delay(HceReader.RECEIVE_MODE_WINDOW_MS)
            if (generation == token) {
                cancelReceive()
                setMessage("等待超时，请重新发起交换")
            }
        }
        Log.d(TAG, "发起 NFC 交换，retry=$retry")
    }

    private fun onTag(tag: Tag, token: Long, retry: Boolean) {
        if (generation != token || active == null || readJob != null || !isCurrent()) return
        readJob = viewModelScope.launch {
            val result = HceReader.exchange(appContext, scope, tag, retry)
            if (generation != token || !isCurrent()) return@launch
            readJob = null
            cancelReceive()
            showResult(result)
        }
    }

    fun cancelReceive() {
        ++generation
        timeout?.cancel()
        timeout = null
        readJob?.cancel()
        readJob = null
        active?.disableReaderMode()
        active = null
        _uiState.value = _uiState.value.copy(receiving = false)
        Log.d(TAG, "交换读卡窗口结束")
    }

    private fun showResult(result: HceExchangeResult) {
        val message = when (result) {
            is HceExchangeResult.Complete -> "已收到对方名片，对方也已收到你的名片"
            HceExchangeResult.SentOnly -> "名片已发送"
            is HceExchangeResult.ReceivedOnly -> result.issue?.let { "已收到名片。${failureMessage(it)}" } ?: "已收到名片"
            is HceExchangeResult.PublicLink -> "已读取对方分享的链接"
            is HceExchangeResult.Unsupported -> if (result.incompatibleVersion) "对方的交换协议版本不兼容" else "没有读到可用名片，可请对方出示二维码"
            is HceExchangeResult.Failed -> failureMessage(result.reason)
        }
        setMessage(message)
    }

    private fun failureMessage(reason: HceExchangeResult.Failure): String = when (reason) {
        HceExchangeResult.Failure.COMMUNICATION -> "NFC 通信中断，请重新贴近"
        HceExchangeResult.Failure.PROTOCOL -> "未能识别对方的名片数据"
        HceExchangeResult.Failure.NO_PROFILE -> "没有可交换的名片资料"
        HceExchangeResult.Failure.INBOX -> "无法保留读到的名片，请处理待保存名片后重试"
        HceExchangeResult.Failure.REJECTED -> "对方未接受你的名片"
        HceExchangeResult.Failure.DELIVERY_UNKNOWN -> "未收到送达确认，可与同一部手机重试"
        HceExchangeResult.Failure.STORAGE -> "无法保存本次发送记录"
        HceExchangeResult.Failure.DIFFERENT_PEER -> "请贴近上次交换的手机重试"
        HceExchangeResult.Failure.RETRY_PENDING -> "请先处理上次未确认的发送"
    }

    private suspend fun refreshInbox() {
        val (pending, outgoing) = withContext(Dispatchers.IO) {
            HcePrefs.pending(appContext, scope) to HcePrefs.outgoing(appContext, scope)
        }
        if (!isCurrent()) return
        _uiState.value = _uiState.value.copy(contact = pending?.let {
            HceIncomingContact(it.id, it.profile.name, it.profile.bio, it.profile.url)
        }, retryAvailable = outgoing != null)
    }

    fun discardRetry() {
        viewModelScope.launch {
            val cleared = withContext(Dispatchers.IO) {
                val pending = HcePrefs.outgoing(appContext, scope) ?: return@withContext true
                HcePrefs.clearOutgoing(appContext, scope, pending.id)
            }
            setMessage(if (cleared) "已放弃重试" else "无法清除上次发送记录")
        }
    }

    fun saveIncoming(id: String) = consumeIncoming(id, save = true)
    fun dismissIncoming(id: String) = consumeIncoming(id, save = false)

    private fun consumeIncoming(id: String, save: Boolean) {
        if (_uiState.value.saving || _uiState.value.contact?.id != id || !isCurrent()) return
        _uiState.value = _uiState.value.copy(saving = true)
        viewModelScope.launch {
            try {
                val message = withContext(Dispatchers.IO) {
                    val record = HcePrefs.pending(appContext, scope)?.takeIf { it.id == id } ?: return@withContext null
                    val inserted = save && saveContact(record)
                    check(HcePrefs.clearPending(appContext, scope, id)) { "Pending receipt could not be cleared" }
                    when {
                        !save -> "已忽略名片"
                        inserted -> "联系人已保存"
                        else -> "这张名片已保存"
                    }
                }
                setMessage(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "处理待确认名片失败", e)
                setMessage("处理名片失败，请重试")
            } finally {
                _uiState.value = _uiState.value.copy(saving = false)
            }
        }
    }

    private fun setMessage(message: String?) { _uiState.value = _uiState.value.copy(message = message) }
    private fun isCurrent(): Boolean = accounts.current().key == scope.key

    override fun onCleared() {
        cancelReceive()
        super.onCleared()
    }

    private companion object { const val TAG = "HceViewModelTester" }
}
