package top.mcxiafeng.badger.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.compose.runtime.Immutable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** 外观属于设备，不随账号或资料空间切换。 */
enum class AppearanceMode(val label: String) {
    System("跟随系统"), Light("浅色"), Dark("深色")
}

/**
 * 强调色保存为不透明 ARGB；深色主题使用同一色相推导出的浅色变体，由主题层负责。
 */
@Immutable
data class AppearanceState(
    val mode: AppearanceMode = AppearanceMode.System,
    val accent: Long = DEFAULT_ACCENT,
) {
    companion object {
        /** 鸢尾蓝，与旧版首个预设的浅色值一致。 */
        const val DEFAULT_ACCENT = 0xFF6A7BD6L
    }
}

@Singleton
class AppearancePreferences @Inject constructor(@ApplicationContext context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val writeMutex = Mutex()

    fun read(): AppearanceState = AppearanceState(
        mode = readOption(KEY_MODE, AppearanceMode.System),
        accent = readAccent(),
    )

    /** 先注册再读取，避免首次订阅丢更新；停止订阅时释放监听器。 */
    val changes: Flow<AppearanceState> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == KEY_MODE || key == KEY_ACCENT) {
                val state = read()
                Log.d(TAG, "外观偏好更新：${state.mode}/${state.accent}")
                trySend(state)
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        Log.d(TAG, "开始观察外观偏好")
        trySend(read())
        awaitClose {
            preferences.unregisterOnSharedPreferenceChangeListener(listener)
            Log.d(TAG, "停止观察外观偏好")
        }
    }.conflate().distinctUntilChanged()

    suspend fun setMode(mode: AppearanceMode) {
        save(KEY_MODE, mode.name)
    }

    suspend fun setAccent(accent: Long) {
        save(KEY_ACCENT, formatAccent(accent))
    }

    private fun formatAccent(accent: Long): String =
        ACCENT_HEX_PREFIX + (accent and MAX_RGB).toString(16).uppercase().padStart(6, '0')

    private suspend fun save(key: String, value: String) = writeMutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                if (!preferences.edit().putString(key, value).commit()) {
                    throw IOException("无法持久化外观偏好：$key")
                }
                Log.d(TAG, "已保存外观偏好：$key=$value")
            } catch (e: Exception) {
                Log.e(TAG, "保存外观偏好失败：$key", e)
                throw e
            }
        }
    }

    private fun readAccent(): Long {
        val value = try {
            preferences.getString(KEY_ACCENT, null)
        } catch (e: ClassCastException) {
            Log.e(TAG, "强调色偏好类型错误，使用默认值", e)
            return AppearanceState.DEFAULT_ACCENT
        }
        if (value == null) return AppearanceState.DEFAULT_ACCENT
        return parseAccent(value) ?: AppearanceState.DEFAULT_ACCENT.also {
            Log.w(TAG, "未知强调色，使用默认值：$value")
        }
    }

    /** 兼容旧版枚举名（如 Forest），新值统一存 #RRGGBB。 */
    private fun parseAccent(value: String): Long? {
        if (value.startsWith(ACCENT_HEX_PREFIX)) {
            return value.removePrefix(ACCENT_HEX_PREFIX)
                .toLongOrNull(16)
                ?.takeIf { it in 0..MAX_RGB }
                ?.let { OPAQUE_MASK or it }
        }
        return LEGACY_ACCENTS[value]
    }

    private inline fun <reified T : Enum<T>> readOption(key: String, fallback: T): T {
        val value = try {
            preferences.getString(key, null)
        } catch (e: ClassCastException) {
            Log.e(TAG, "外观偏好类型错误，使用默认值：$key", e)
            return fallback
        }
        if (value == null) return fallback
        return enumValues<T>().firstOrNull { it.name == value } ?: fallback.also {
            Log.w(TAG, "未知外观选项，使用默认值：$key=$value")
        }
    }

    private companion object {
        const val TAG = "AppearancePreferencesTester"
        const val PREFS_NAME = "badger_appearance"
        const val KEY_MODE = "color_mode"
        const val KEY_ACCENT = "accent"
        const val ACCENT_HEX_PREFIX = "#"
        const val OPAQUE_MASK = 0xFF000000L
        const val MAX_RGB = 0xFFFFFFL

        /** 旧版以枚举名保存强调色，升级后映射到对应浅色值。 */
        val LEGACY_ACCENTS = mapOf(
            "Badger" to 0xFF6A7BD6L,
            "Forest" to 0xFF3E8A66L,
            "Ocean" to 0xFF2F86A8L,
            "Rose" to 0xFFC0506FL,
            "Amber" to 0xFFAD6B1EL,
        )
    }
}
