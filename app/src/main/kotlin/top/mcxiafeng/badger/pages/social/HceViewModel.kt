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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import top.mcxiafeng.badger.nfc.hce.HomeNfcReception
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
    enum class ExchangePhase { Idle, Exchanging, Complete }

    /** 交换结果真值：区分双向成功与仅单向接收，动画不得把单向画成双向成功。 */
    enum class ExchangeOutcome { Mutual, IncomingOnly }

    @Immutable
    data class HceUiState(
        val supported: Boolean = false,
        val enabled: Boolean = false,
        val nfcOn: Boolean = false,
        val accepting: Boolean = true,
        val exchangePhase: ExchangePhase = ExchangePhase.Idle,
        val returning: Boolean = false,
        val outcome: ExchangeOutcome? = null,
        val contact: HceIncomingContact? = null,
        val saving: Boolean = false,
        val incomingMessage: String? = null,
        val message: String? = null,
        val retrySuggested: Boolean = false,
    ) {
        val receiving: Boolean get() = exchangePhase == ExchangePhase.Exchanging
    }

    private val _uiState = MutableStateFlow(HceUiState())
    val uiState: StateFlow<HceUiState> = _uiState.asStateFlow()
    private var readJob: Job? = null
    private var activeRead: HomeNfcReception.PrivateRead? = null

    init {
        refreshHardware()
        viewModelScope.launch {
            HcePrefs.revision.collect { refreshInbox() }
        }
    }

    fun refreshHardware() {
        val adapter = NfcAdapter.getDefaultAdapter(appContext)
        val state = _uiState.value
        _uiState.value = state.copy(
            supported = adapter != null && appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION),
            nfcOn = adapter?.isEnabled == true,
            enabled = HcePrefs.isEnabled(appContext, scope),
            accepting = HcePrefs.isAccepting(appContext, scope),
        )
    }

    fun setEnabled(enabled: Boolean) {
        if (!HcePrefs.setEnabled(appContext, scope, enabled)) {
            setMessage("无法更新碰一碰分享设置")
            return
        }
        _uiState.value = _uiState.value.copy(enabled = enabled)
        setMessage(null)
    }

    fun setAccepting(accepting: Boolean) {
        if (HcePrefs.setAccepting(appContext, scope, accepting)) {
            if (!accepting && activeRead != null) cancelReceive()
            _uiState.value = _uiState.value.copy(accepting = accepting)
        } else setMessage("无法更新名片接收设置")
    }

    private fun shareProfile(url: String?, name: String?, bio: String?) = BadgerExchangePayload(
        name.orEmpty(), bio?.takeIf(String::isNotBlank), url?.takeIf(BadgerExchangePayload::isShareUrl),
    )

    internal fun receiveShare(
        tag: Tag, window: HomeNfcReception.Window, url: String?, name: String?, bio: String?,
        isReplyCurrent: () -> Boolean,
    ): Boolean {
        fun acceptingNow() = isCurrent() && HcePrefs.isAccepting(appContext, scope)
        fun canReturn() = isReplyCurrent() && HcePrefs.isEnabled(appContext, scope)
        if (readJob != null || window.accountKey != scope.key || !acceptingNow()) return false
        val local = shareProfile(url, name, bio).takeIf { canReturn() && (it.name.isNotBlank() || it.url != null) }
        val read = HomeNfcReception.beginPrivateRead(window) ?: return false
        fun sessionCurrent() = HomeNfcReception.isCurrent(read) && acceptingNow()
        activeRead = read
        _uiState.value = _uiState.value.copy(
            exchangePhase = ExchangePhase.Exchanging, message = null, retrySuggested = false,
            returning = local != null, outcome = null,
        )
        Log.d(TAG, "开始探测 Badger 名片，携带回传=${local != null}")
        readJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var result: HceExchangeResult? = null
            try {
                result = HceReader.receiveShare(appContext, scope, tag, local, window, ::sessionCurrent, ::canReturn)
            } finally {
                val currentResult = result?.takeIf { sessionCurrent() }
                HomeNfcReception.finishPrivateRead(read, unsupported = currentResult == HceExchangeResult.Unsupported)
                if (activeRead === read) {
                    activeRead = null
                    readJob = null
                    currentResult?.let(::showResult)
                    val state = _uiState.value
                    if (state.receiving) _uiState.value = state.copy(exchangePhase = ExchangePhase.Idle)
                }
            }
        }
        readJob?.start()
        return true
    }

    fun cancelReceive() {
        activeRead?.let { HomeNfcReception.finishPrivateRead(it) }
        activeRead = null
        readJob?.cancel()
        readJob = null
        val state = _uiState.value
        if (state.receiving) _uiState.value = state.copy(exchangePhase = ExchangePhase.Idle, message = null)
        Log.d(TAG, "碰一碰窗口结束")
    }

    private fun showResult(result: HceExchangeResult) {
        val message = when (result) {
            is HceExchangeResult.Complete -> "已收到对方名片，对方也已收到你的名片"
            is HceExchangeResult.ReceivedOnly -> result.issue?.let { "已收到名片。${failureMessage(it)}" } ?: "已收到名片"
            HceExchangeResult.Unsupported -> return
            is HceExchangeResult.Failed -> failureMessage(result.reason)
        }
        val retrySuggested = result is HceExchangeResult.Failed ||
            (result is HceExchangeResult.ReceivedOnly && result.issue != null)
        val outcome = when (result) {
            is HceExchangeResult.Complete -> ExchangeOutcome.Mutual
            is HceExchangeResult.ReceivedOnly -> ExchangeOutcome.IncomingOnly
            else -> null
        }
        setMessage(message, retrySuggested, completed = !retrySuggested, outcome = outcome)
        Log.d(TAG, "交换反馈：完成=${!retrySuggested} 结果=$outcome")
    }

    private fun failureMessage(reason: HceExchangeResult.Failure): String = when (reason) {
        HceExchangeResult.Failure.COMMUNICATION -> "NFC 通信中断，请重新贴近"
        HceExchangeResult.Failure.PROTOCOL -> "未能识别对方的名片数据"
        HceExchangeResult.Failure.NO_PROFILE -> "没有可交换的名片资料"
        HceExchangeResult.Failure.INBOX -> "无法保留读到的名片，请处理待保存名片后重试"
        HceExchangeResult.Failure.REJECTED -> "对方未接受你的名片"
        HceExchangeResult.Failure.DELIVERY_UNKNOWN -> "回传送达未确认，可重新碰一碰"
    }

    private suspend fun refreshInbox() {
        val pending = withContext(Dispatchers.IO) { HcePrefs.pending(appContext, scope) }
        if (!isCurrent()) return
        val accepting = HcePrefs.isAccepting(appContext, scope)
        if (!accepting && activeRead != null) cancelReceive()
        _uiState.value = _uiState.value.copy(
            contact = pending?.let { HceIncomingContact(it.id, it.profile.name, it.profile.bio, it.profile.url) },
            enabled = HcePrefs.isEnabled(appContext, scope),
            accepting = accepting,
        )
    }

    fun saveIncoming(id: String) = consumeIncoming(id, save = true)
    fun dismissIncoming(id: String) = consumeIncoming(id, save = false)

    private fun consumeIncoming(id: String, save: Boolean) {
        if (_uiState.value.saving || _uiState.value.contact?.id != id || !isCurrent()) return
        _uiState.value = _uiState.value.copy(saving = true, incomingMessage = null)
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
                _uiState.value = _uiState.value.copy(incomingMessage = message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "处理待确认名片失败", e)
                _uiState.value = _uiState.value.copy(incomingMessage = "处理名片失败，请重试")
            } finally {
                _uiState.value = _uiState.value.copy(saving = false)
            }
        }
    }

    fun clearIncomingMessage(message: String) {
        if (_uiState.value.incomingMessage == message) _uiState.value = _uiState.value.copy(incomingMessage = null)
    }

    fun clearMessage() {
        Log.d(TAG, "返回名片封面")
        setMessage(null)
    }

    private fun setMessage(
        message: String?, retrySuggested: Boolean = false, completed: Boolean = false,
        outcome: ExchangeOutcome? = null,
    ) {
        val state = _uiState.value
        val phase = when {
            completed -> ExchangePhase.Complete
            state.receiving -> state.exchangePhase
            else -> ExchangePhase.Idle
        }
        _uiState.value = state.copy(exchangePhase = phase, message = message, retrySuggested = retrySuggested, outcome = outcome)
    }
    private fun isCurrent(): Boolean = accounts.current().key == scope.key

    override fun onCleared() {
        cancelReceive()
        super.onCleared()
    }

    private companion object {
        const val TAG = "HceViewModelTester"
    }
}
