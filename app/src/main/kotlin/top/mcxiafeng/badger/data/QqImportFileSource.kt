package top.mcxiafeng.badger.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountScopedContext
import top.mcxiafeng.badger.data.account.AccountStore
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.UUID
import javax.inject.Inject

/** 只在系统选择器返回的临时授权内读取一次，不保存 URI 或文件副本。 */
class QqImportFileSource @Inject constructor(
    @AccountScopedContext private val context: Context,
    private val scope: AccountScope,
    private val accountStore: AccountStore,
) {
    suspend fun read(uri: Uri): QqSourceBatch {
        val jobContext = currentCoroutineContext()
        val checkActive: () -> Unit = {
            jobContext.ensureActive()
            if (scope.key != accountStore.current().key) throw QqImportFileException(QqImportFileError.SCOPE_CHANGED)
        }
        try {
            return runInterruptible(Dispatchers.IO) {
                checkActive()
                if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw QqImportFileException(QqImportFileError.UNREADABLE)
                Log.d(TAG, "Reading selected friend file")
                val resolver = context.contentResolver
                val fileName = resolver.displayName(uri)
                checkActive()
                val text = resolver.openInputStream(uri)?.use { it.readUtf8(checkActive) }
                    ?: throw QqImportFileException(QqImportFileError.UNREADABLE)
                checkActive()
                val parsed = parse(text, checkActive)
                checkActive()
                QqSourceBatch(scope.key, UUID.randomUUID().toString(), fileName, parsed.entries, parsed.report)
            }
        } catch (error: CancellationException) {
            Log.d(TAG, "File selection read cancelled")
            throw error
        } catch (error: Exception) {
            jobContext.ensureActive()
            // Provider 异常和解析器消息都可能包含 URI、文件内容或账号，只记录类别。
            val failure = when (error) {
                is QqImportFileException -> error
                is CharacterCodingException -> QqImportFileException(QqImportFileError.INVALID_FORMAT)
                else -> QqImportFileException(QqImportFileError.UNREADABLE)
            }
            Log.e(TAG, "File read failed (${failure.reason}, ${error.javaClass.simpleName})")
            throw failure
        }
    }

    private fun parse(text: String, checkActive: () -> Unit): QAuxvFriendImporter.Parsed {
        try {
            val result = QAuxvFriendImporter.parseWithReport(text, checkActive)
            if (result.entries.isEmpty() && result.report.conflictingUins == 0 && result.report.invalidRows > 0) {
                throw QqImportFileException(QqImportFileError.INVALID_FORMAT)
            }
            return result
        } catch (error: CancellationException) {
            throw error
        } catch (error: RuntimeException) {
            Log.e(TAG, "Invalid friend file (${error.javaClass.simpleName})")
            throw QqImportFileException(QqImportFileError.INVALID_FORMAT)
        }
    }

    private fun ContentResolver.displayName(uri: Uri): String {
        val column = OpenableColumns.DISPLAY_NAME
        return try {
            query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(column)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
            }?.filterNot { it.isISOControl() }?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_NAME
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "File name unavailable (${error.javaClass.simpleName})")
            DEFAULT_NAME
        }
    }

    /** 不依赖提供方的 SIZE 或 available()，上限外只读一个字节以区分恰好到达上限与溢出。 */
    private fun InputStream.readUtf8(checkActive: () -> Unit): String {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            checkActive()
            val count = read(buffer, 0, minOf(buffer.size, MAX_BYTES - bytes.size() + 1))
            if (count < 0) break
            if (count == 0) throw QqImportFileException(QqImportFileError.UNREADABLE)
            if (bytes.size() + count > MAX_BYTES) throw QqImportFileException(QqImportFileError.TOO_LARGE)
            bytes.write(buffer, 0, count)
        }
        return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
    }

    companion object {
        private const val TAG = "QqImportFileSourceTester"
        private const val DEFAULT_NAME = "好友文件"
        internal const val MAX_BYTES = 4 * 1024 * 1024
    }
}
