package top.mcxiafeng.badger.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.account.AccountScopedContext
import top.mcxiafeng.badger.utils.EncryptedPrefs
import javax.inject.Inject

/** 存储字段与发送目标始终由同一个服务决定。原 api_key 就地作为本地空间的国内凭据。 */
enum class GaodeService(
    val label: String,
    internal val preferenceKey: String,
    internal val endpoint: String,
    internal val testCountry: String,
) {
    Domestic("国内", "api_key", "https://restapi.amap.com/v3/config/district", "中国"),
    // https://mapsplatform.opnavi.com/api/web-service/guide/administrative 要求另行申请海外权限。
    Overseas("海外", "overseas_api_key", "https://sg-restapi.opnavi.com/v5/district/global", "日本"),
}

/** 高德配置和请求可安全向用户显示的错误。 */
internal class GaodeException(message: String) : IllegalStateException(message)

@ViewModelScoped
class GaodeConfig internal constructor(openPrefs: () -> SharedPreferences) {
    @Inject constructor(@AccountScopedContext context: Context) : this({
        EncryptedPrefs.open(context, ENCRYPTED_PREFS_NAME)
    })

    private val prefs by lazy(openPrefs)

    suspend fun getApiKey(service: GaodeService = GaodeService.Domestic): String = storageOperation("读取") {
        prefs.getString(service.preferenceKey, "").orEmpty()
    }

    suspend fun setApiKey(apiKey: String, service: GaodeService = GaodeService.Domestic) = storageOperation("保存") {
        val key = service.preferenceKey
        val previous = prefs.getString(key, "").orEmpty()
        try {
            check(commitKey(key, apiKey.trim()))
        } catch (failure: Exception) {
            // Tink 和 SharedPreferences 在 commit 返回 false 前可能已改内存。撤回该字段，
            // 否则其他 ViewModel 会读到失败的值，下一次保存另一项时还可能将它带到磁盘。
            Log.w(TAG, "高德配置写入失败，恢复原值，服务=${service.name}")
            if (!commitKey(key, previous)) Log.e(TAG, "高德配置回滚未写入磁盘，服务=${service.name}")
            throw failure
        }
        Log.d(TAG, "高德配置已更新，服务=${service.name}，移除=${apiKey.isBlank()}")
        Unit
    }

    private fun commitKey(key: String, value: String): Boolean {
        val editor = prefs.edit()
        if (value.isEmpty()) editor.remove(key) else editor.putString(key, value)
        return editor.commit()
    }

    private suspend fun <T> storageOperation(operation: String, block: () -> T): T = withContext(Dispatchers.IO) {
        // 同一空间的各个 ViewModel 共享加密偏好实例，不在 ViewModel 中缓存已解密的凭据。
        keyMutex.withLock {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "高德 Key $operation 失败，类型=${e.javaClass.simpleName}")
                throw GaodeException("无法${operation}高德 Key，请检查设备的安全存储后重试")
            }
        }
    }

    companion object {
        internal const val ENCRYPTED_PREFS_NAME = "gaode_credentials"
        private const val TAG = "GaodeConfigTester"
        private val keyMutex = Mutex()
    }
}
