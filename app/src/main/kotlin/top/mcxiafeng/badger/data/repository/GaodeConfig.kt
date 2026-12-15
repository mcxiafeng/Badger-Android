package top.mcxiafeng.badger.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import top.mcxiafeng.badger.utils.CountryCatalog
import top.mcxiafeng.badger.utils.EncryptedPrefs

enum class GaodeService(val label: String, internal val preferenceKey: String, internal val testCountry: String) {
    Domestic("国内", "api_key", "中国"),
    Overseas("海外", "overseas_api_key", "日本");

    companion object {
        internal fun forCatalogCountry(country: String): GaodeService? = when {
            country !in CountryCatalog.ALL -> null
            CountryCatalog.domesticAdcode(country) != null -> Domestic
            else -> Overseas
        }
    }
}

/** 高德配置和请求可安全向用户显示的错误。 */
internal class GaodeException(message: String) : IllegalStateException(message)

@Singleton
class GaodeConfig internal constructor(openPrefs: () -> SharedPreferences) {
    @Inject constructor(@ApplicationContext context: Context) : this({ openEncryptedPrefs(context) })

    private val prefs by lazy(openPrefs)
    private val keyMutex = Mutex()
    private val savedKeys = mutableMapOf<GaodeService, String>()

    suspend fun getApiKey(service: GaodeService = GaodeService.Domestic): String = withContext(Dispatchers.IO) {
        keyMutex.withLock {
            storageOperation("读取") { readSavedKey(service) }
        }
    }

    suspend fun setApiKey(apiKey: String, service: GaodeService = GaodeService.Domestic) = withContext(Dispatchers.IO) {
        keyMutex.withLock {
            storageOperation("保存") {
                // SharedPreferences 即使写盘失败，也可能已经更新进程内的值。
                // 写入前保留已确认的值，只有写盘成功后才提供新 Key。
                val confirmed = GaodeService.entries.associateWith(::readSavedKey)
                val editor = prefs.edit()
                (confirmed + (service to apiKey)).forEach { (target, value) ->
                    if (value.isEmpty()) editor.remove(target.preferenceKey)
                    else editor.putString(target.preferenceKey, value)
                }
                check(editor.commit())
                savedKeys[service] = apiKey
                Log.d(TAG, "已保存高德配置，服务=${service.name}")
            }
        }
    }

    private fun readSavedKey(service: GaodeService): String = savedKeys.getOrPut(service) {
        prefs.getString(service.preferenceKey, "").orEmpty()
    }

    private inline fun <T> storageOperation(operation: String, block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "高德 Key $operation 失败，类型=${e.javaClass.simpleName}")
        throw GaodeException("无法${operation}高德 Key，请检查设备的安全存储后重试")
    }

    companion object {
        internal const val ENCRYPTED_PREFS_NAME = "gaode_credentials"
        private const val TAG = "GaodeConfigTester"

        private fun openEncryptedPrefs(context: Context): SharedPreferences =
            EncryptedPrefs.open(context, ENCRYPTED_PREFS_NAME)
    }
}
