package top.mcxiafeng.badger.pages.social

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class NfcTagWriter @Inject constructor() {
    private val ioLock = Mutex()

    internal data class Target(val id: List<Byte>, val previous: NdefMessage? = null, val format: Boolean = false) {
        fun matches(tag: Tag): Boolean = id.isNotEmpty() && id == identityOf(tag)
    }

    sealed interface Result {
        data object Verified : Result
        data object AlreadyMatches : Result
        data class Confirm(val target: Target) : Result
        data class Verify(val target: Target) : Result
        data class Failure(val message: String) : Result
    }

    suspend fun process(
        tag: Tag, url: String, expected: Target?, verifyOnly: Boolean, beforeWrite: suspend () -> Boolean,
    ): Result = withContext(Dispatchers.IO) {
        ioLock.withLock {
            var started: Target? = null
            try {
                val id = identityOf(tag)
                if (id.isEmpty()) return@withLock Result.Failure("无法确认标签身份")
                if (expected != null && !expected.matches(tag)) return@withLock Result.Failure("请贴回原来的标签")
                val message = NdefMessage(NdefRecord.createUri(url))
                val markStarted: suspend (Target) -> Boolean = { target ->
                    ensureActive()
                    beforeWrite().also { if (it) started = target }
                }
                Ndef.get(tag)?.use { technology ->
                    technology.connect()
                    writeNdef(technology, Target(id), message, expected, verifyOnly, markStarted)
                } ?: when {
                    verifyOnly -> Result.Verify(checkNotNull(expected))
                    else -> formatTag(tag, Target(id, format = true), message, expected, markStarted)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "NFC 标签连接或读写中断，已发出写入=${started != null}", e)
                started?.let(Result::Verify) ?: Result.Failure("读取标签失败，请重新贴近")
            }
        }
    }

    private suspend fun writeNdef(
        technology: Ndef, target: Target, message: NdefMessage, expected: Target?, verifyOnly: Boolean,
        markStarted: suspend (Target) -> Boolean,
    ): Result {
        val previous = technology.ndefMessage
        if (previous == message) return if (verifyOnly) Result.Verified else Result.AlreadyMatches
        if (verifyOnly) return Result.Verify(checkNotNull(expected))
        if (!technology.isWritable) return Result.Failure("标签为只读")
        if (message.toByteArray().size > technology.maxSize) return Result.Failure("标签容量不足")
        if (previous == null && technology.cachedNdefMessage != null) {
            return Result.Failure("无法核对标签原内容，请重新贴近")
        }
        val detected = target.copy(previous = previous)
        if (expected != null && detected != expected) return Result.Failure("标签内容已变化，请重新检查")
        if (previous != null && expected == null) return requireKnownTarget(detected)
        if (!markStarted(target)) return Result.Failure("写卡已取消")
        technology.writeNdefMessage(message)
        return if (technology.ndefMessage == message) Result.Verified else Result.Verify(target)
    }

    private suspend fun formatTag(
        tag: Tag, target: Target, message: NdefMessage, expected: Target?, markStarted: suspend (Target) -> Boolean,
    ): Result {
        val formatable = NdefFormatable.get(tag) ?: return Result.Failure("此设备未识别到可写的 NDEF 标签")
        if (expected == null) return requireKnownTarget(target)
        if (expected != target) return Result.Failure("标签状态已变化，请重新检查")
        return formatable.use {
            it.connect()
            if (!markStarted(target)) return Result.Failure("写卡已取消")
            it.format(message)
            // The original Tag has the technology list from before formatting.
            Result.Verify(target)
        }
    }

    private fun requireKnownTarget(target: Target): Result =
        if (target.id.isEmpty()) Result.Failure("无法确认同一张标签") else Result.Confirm(target)

    companion object {
        private const val TAG = "NfcTagWriterTester"
        fun identityOf(tag: Tag): List<Byte> = tag.id?.toList().orEmpty()
    }
}
