package top.mcxiafeng.badger.pages.person.contact

import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import top.mcxiafeng.badger.data.PlatformEntry

/**
 * Miuix Nav 没有路由结果通道：名片编辑器打开平台选择页时用 token 记住回传箱，
 * 选择页把所选平台发布到这里，编辑器恢复时消费（并清除）后并入草稿。
 * 草稿页离开时丢弃未消费的 token，避免结果串到下一次编辑。
 */
internal object ContactDraftPlatformResults {
    private val results = ConcurrentHashMap<String, Map<String, PlatformEntry>>()

    fun publish(token: String, platforms: Map<String, PlatformEntry>) {
        Log.d(TAG, "Published draft platforms; count=${platforms.size}")
        results[token] = platforms
    }

    /** 取回并清除结果，保证同一次返回只应用一次。 */
    fun consume(token: String): Map<String, PlatformEntry>? = results.remove(token).also {
        if (it != null) Log.d(TAG, "Consumed draft platforms; count=${it.size}")
    }

    fun discard(token: String) {
        results.remove(token)
    }

    private const val TAG = "ContactDraftPlatformResults"
}
