package top.mcxiafeng.badger.pages.social

import android.content.Context
import android.nfc.Tag
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountScopedContext
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.domain.PrepareNfcWriteUseCase
import top.mcxiafeng.badger.network.ShortLinkService
import javax.inject.Inject

internal interface NfcWriteReader {
    val supported: Boolean
    val enabled: Boolean
    fun start(onTag: (Tag) -> Unit): Boolean
    fun stop(verified: Boolean = false)
}

@HiltViewModel
internal class NfcWriteViewModel @Inject constructor(
    @AccountScopedContext private val context: Context,
    private val scope: AccountScope,
    private val accounts: AccountStore,
    private val prepare: PrepareNfcWriteUseCase,
    private val writer: NfcTagWriter,
) : ViewModel() {
    enum class Phase { Idle, Waiting, Working, Confirm, Verify, Done, Failed, NoNfc, NfcOff, ShortLinkSettings, ShortLinkUnknown }

    enum class Processing { Inspecting, Writing, Verifying }

    @Immutable
    data class UiState(
        val phase: Phase = Phase.Idle,
        val url: String? = null,
        val text: String? = null,
        val processing: Processing? = null,
    )

    @Immutable
    internal data class WriteTarget(val platformKey: String, val url: String, val visible: Boolean = true)

    private val _writeTarget = MutableStateFlow<WriteTarget?>(null)
    internal val writeTarget = _writeTarget.asStateFlow()

    internal fun openWriteTarget(target: WriteTarget) {
        if (_writeTarget.value != null) return
        resetForNewSession()
        _writeTarget.value = target
        Log.d(TAG, "打开写卡会话")
    }

    internal fun closeWriteTarget(userRequested: Boolean) {
        if (_state.value.phase == Phase.Done) {
            leave(keepVerifiedRelease = true)
            _writeTarget.value = null
        } else if (requestBack(keepVerification = true)) {
            _writeTarget.value = null
        } else if (userRequested) {
            _writeTarget.value = _writeTarget.value?.copy(visible = false)
            Log.d(TAG, "收起写卡，保留上次处理结果")
        }
    }

    internal fun resumeWriteTarget() {
        _writeTarget.value = _writeTarget.value?.copy(visible = true)
        Log.d(TAG, "恢复上次写卡会话")
    }

    internal fun leaveForShortLinkSettings() {
        closeWriteTarget(userRequested = true)
        if (_state.value.phase == Phase.ShortLinkUnknown) _writeTarget.value = null
    }

    private data class Request(val original: String, val useShortLink: Boolean, val isTargetCurrent: () -> Boolean)
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()
    private var reader: NfcWriteReader? = null
    private var request: Request? = null
    private var target: NfcTagWriter.Target? = null
    private var operation: Job? = null
    @Volatile private var version = 0L
    private var autoStarted = false
    private var pendingWrite: PendingWrite? = null
    private var requiresVerification = false

    private class PendingWrite(val target: NfcTagWriter.Target) {
        private var allowed = true
        private var issued = false
        private var redirectMayHaveChanged = false

        @Synchronized
        fun claim(canProceed: () -> Boolean): Boolean = (allowed && canProceed()).also { issued = it }

        @Synchronized
        fun claimRedirect(canProceed: () -> Boolean): Boolean =
            (allowed && canProceed()).also { if (it) redirectMayHaveChanged = true }

        @Synchronized
        fun revoke(): Phase? {
            allowed = false
            return when {
                issued -> Phase.Verify
                redirectMayHaveChanged -> Phase.ShortLinkUnknown
                else -> null
            }
        }
    }

    fun resetForNewSession() {
        leave()
        target = null
        autoStarted = false
        requiresVerification = false
        _state.value = UiState()
        Log.d(TAG, "准备新的写卡会话")
    }

    fun enter(reader: NfcWriteReader, original: String, useShortLink: Boolean, isTargetCurrent: () -> Boolean) {
        if (this.reader != null) return
        this.reader = reader
        val current = _state.value
        if (!reader.supported) return show(Phase.NoNfc, "此设备不支持 NFC")
        if (!reader.enabled) return show(Phase.NfcOff, "请开启系统 NFC")
        if (current.phase == Phase.ShortLinkUnknown) return
        if (requiresVerification) {
            request = Request(original, false, isTargetCurrent)
            return show(Phase.Verify, VERIFY_PROMPT)
        }
        val configuredMode = useShortLink && ShortLinkService.isEnabled(context)
        request = Request(original, configuredMode, isTargetCurrent)
        val preview = if (configuredMode) ShortLinkService.getShortUrl(context) else original
        _state.value = current.copy(url = preview)
        if (configuredMode && (preview == null || !ShortLinkService.isConfigured(context))) {
            return show(Phase.ShortLinkSettings, "请先配置短链接")
        }
        if (current.phase in listOf(Phase.NoNfc, Phase.NfcOff, Phase.ShortLinkSettings)) show(Phase.Idle)
        if (!autoStarted) {
            autoStarted = true
            start()
        }
    }

    fun start() {
        val reader = reader ?: return
        val request = request ?: return
        if (_state.value.phase !in START_PHASES) return
        if (!reader.enabled) return show(Phase.NfcOff, "请开启系统 NFC")
        if (!canContinue(request)) return show(Phase.Failed, "平台链接已变化，请返回重新选择")
        val url = _state.value.url ?: return
        autoStarted = true
        target = null
        reader.stop()
        arm(reader, request, url)
    }

    fun confirmOrVerify() {
        val phase = _state.value.phase
        val reader = reader ?: return
        val request = request ?: return
        val url = _state.value.url ?: return
        val expected = target ?: return
        if (phase != Phase.Confirm && phase != Phase.Verify) return
        arm(reader, request, url, expected, verifyOnly = phase == Phase.Verify)
    }

    private fun arm(
        reader: NfcWriteReader, request: Request, uri: String,
        expected: NfcTagWriter.Target? = null, verifyOnly: Boolean = false,
    ) {
        val token = ++version
        show(Phase.Waiting, if (expected != null) "请移开，再贴近同一张标签" else "请贴近 NFC 标签")
        if (!reader.start { tag ->
                viewModelScope.launch { onTag(tag, reader, request, token, uri, expected, verifyOnly) }
            }) {
            show(if (verifyOnly) Phase.Verify else Phase.Failed, "无法启动 NFC，请检查系统 NFC 或稍后重试")
        }
    }

    private fun onTag(
        tag: Tag, reader: NfcWriteReader, request: Request, token: Long, uri: String,
        expected: NfcTagWriter.Target?, verifyOnly: Boolean,
    ) {
        if (version != token || _state.value.phase != Phase.Waiting) return
        show(Phase.Working, "请保持贴靠", if (verifyOnly) Processing.Verifying else Processing.Inspecting)
        val write = PendingWrite(NfcTagWriter.Target(NfcTagWriter.identityOf(tag)))
        pendingWrite = write
        operation = viewModelScope.launch {
            var preparationError: String? = null
            suspend fun prepareUri(): Boolean = !request.useShortLink ||
                (write.claimRedirect { canContinue(request) } &&
                    prepareShortLink(request.original, uri) { preparationError = it })
            val detected = writer.process(tag, uri, expected, verifyOnly) {
                val allowed = canContinue(request) && prepareUri() && write.claim { canContinue(request) }
                if (allowed) markWriting(token)
                allowed
            }
            val result = if (detected == NfcTagWriter.Result.AlreadyMatches && !prepareUri()) {
                NfcTagWriter.Result.Failure(preparationError ?: "未能确认短链接指向")
            } else detected
            if (version != token) return@launch
            pendingWrite = null
            reader.stop(verified = result == NfcTagWriter.Result.Verified)
            publishResult(preparationError?.let(NfcTagWriter.Result::Failure) ?: result, expected.takeIf { verifyOnly })
        }
    }

    private fun markWriting(token: Long) {
        _state.update { state ->
            if (version == token && state.phase == Phase.Working) state.copy(processing = Processing.Writing)
            else state
        }
        Log.d(TAG, "已授权写入当前标签")
    }

    private suspend fun prepareShortLink(source: String, expected: String, onError: (String) -> Unit): Boolean = try {
        if (ShortLinkService.getShortUrl(context) != expected) {
            onError("短链接设置已变化，请返回重新选择")
            false
        } else {
            prepare(context, source, onError) == expected
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "无法准备写入链接", e)
        onError("短链接准备失败")
        false
    }

    private fun publishResult(result: NfcTagWriter.Result, verificationTarget: NfcTagWriter.Target?) {
        when (result) {
            NfcTagWriter.Result.Verified, NfcTagWriter.Result.AlreadyMatches -> {
                requiresVerification = false
                target = null
                show(Phase.Done, "已读回本次链接")
            }
            is NfcTagWriter.Result.Confirm -> {
                target = result.target
                show(Phase.Confirm, if (result.target.format) "此标签需要格式化，原有数据可能被替换"
                    else "此标签已有内容，确认后将替换原内容")
            }
            is NfcTagWriter.Result.Verify -> {
                target = result.target
                requiresVerification = true
                show(Phase.Verify, VERIFY_PROMPT)
            }
            is NfcTagWriter.Result.Failure -> {
                target = verificationTarget
                show(if (verificationTarget != null) Phase.Verify else Phase.Failed, result.message)
            }
        }
    }

    fun requestBack(keepVerification: Boolean = false): Boolean {
        if (_state.value.phase != Phase.Working && !keepVerification) {
            leave()
            return true
        }
        val resumedReader = reader
        val resumedRequest = request
        leave()
        if (!requiresVerification && _state.value.phase != Phase.ShortLinkUnknown) return true
        reader = resumedReader
        request = resumedRequest
        return false
    }

    fun leave(keepVerifiedRelease: Boolean = false) {
        ++version
        val write = pendingWrite
        pendingWrite = null
        val interrupted = write?.revoke()
        operation?.cancel()
        operation = null
        if (!keepVerifiedRelease) reader?.stop()
        reader = null
        request = null
        if (interrupted == Phase.Verify) {
            target = checkNotNull(write).target
            requiresVerification = true
        }
        if (requiresVerification) show(Phase.Verify, VERIFY_PROMPT)
        else if (interrupted == Phase.ShortLinkUnknown) show(Phase.ShortLinkUnknown, "请在 NFC 设置核对当前指向")
        else if (_state.value.phase in IN_PROGRESS) show(Phase.Idle)
        Log.d(TAG, "结束写卡页面的读卡会话")
    }

    private fun canContinue(request: Request): Boolean = accounts.current().key == scope.key && request.isTargetCurrent()

    private fun show(phase: Phase, message: String? = null, processing: Processing? = null) {
        _state.value = _state.value.copy(phase = phase, text = message, processing = processing)
        Log.d(TAG, "写卡状态=$phase")
    }

    override fun onCleared() {
        leave()
        super.onCleared()
    }

    private companion object {
        const val TAG = "NfcWriteViewModelTester"
        const val VERIFY_PROMPT = "写入结果待核对，请重新贴近同一张标签读回"
        val START_PHASES = setOf(Phase.Idle, Phase.Done, Phase.Failed)
        val IN_PROGRESS = setOf(Phase.Waiting, Phase.Working, Phase.Confirm)
    }
}
