package top.mcxiafeng.badger.nfc.hce

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong
import android.os.SystemClock

/**
 * HCE 卡模拟的进程内共享状态
 *
 * 三个消费方通过同一单例协调：
 * - [BadgerApduService]：读 [emulatedUrl] 响应读卡器 APDU，命中 [BadgerExchangePayload.MAGIC] 时写 [incomingExchange]
 * - HceViewModel：写 [emulatedUrl]（随平台切换刷新）、订阅 [incomingExchange] 弹 Card Row
 * - HceReader：读完对方卡片后调用 [clearReceiveMode] / [notifyReceiveResult]
 */
object HceState {

    private const val TAG = "HceStateTester"

    /** 常驻模拟的 NDEF URI；null 表示卡模拟内容未就绪（服务仍注册，返回不可读） */
    @Volatile
    var emulatedUrl: String? = null

    /** 互换载荷里的名字/签名；UI 侧开关打开时写入 */
    @Volatile
    var emulatedName: String? = null

    @Volatile
    var emulatedBio: String? = null

    /**
     * 临时接收模式剩余时长（毫秒时间戳）。> SystemClock 时本机主动读对方（读卡器角色），
     * NFC 控制器会暂停卡模拟；读完后必须调 [clearReceiveMode] 恢复。
     */
    @Volatile
    var receiveModeUntil: Long = 0L

    fun isInReceiveMode(): Boolean = receiveModeUntil > SystemClock.elapsedRealtime()

    fun setEmulatedProfile(url: String?, name: String?, bio: String?) {
        emulatedUrl = url?.takeIf { it.isNotBlank() }
        emulatedName = name
        emulatedBio = bio
    }

    fun hasEmulatedProfile(): Boolean = !emulatedUrl.isNullOrBlank() || !emulatedName.isNullOrBlank()

    fun currentPayload(): BadgerExchangePayload? {
        val name = emulatedName.orEmpty()
        val url = emulatedUrl
        if (name.isBlank() && url.isNullOrBlank()) return null
        return BadgerExchangePayload(name, emulatedBio, url)
    }

    /** 对方 Badger 卡片送来的互换数据（Card Row 数据源）；带序号去重，重复触碰只更新内容 */
    private val _incomingExchange = MutableStateFlow<BadgerExchangePayload?>(null)
    val incomingExchange: StateFlow<BadgerExchangePayload?> = _incomingExchange.asStateFlow()

    private val _incomingUrl = MutableStateFlow<String?>(null)
    val incomingUrl: StateFlow<String?> = _incomingUrl.asStateFlow()

    /** 接收结果版本号：同一内容重复触碰时让 UI 可感知刷新 */
    val incomingVersion = AtomicLong(0)

    /** 同内容去重窗口时长：贴靠时射频场抖动会反复触发同一次读取 */
    private const val DEDUP_WINDOW_MS = 3_000L

    private var lastPostAtMs: Long = 0L
    private var lastPostKey: String? = null

    fun postExchange(payload: BadgerExchangePayload) {
        Log.d(TAG, "收到对方 Badger 互换数据: name=${payload.name}")
        if (isDuplicate("exchange:${payload.name}|${payload.url}")) return
        incomingVersion.incrementAndGet()
        _incomingExchange.value = payload
    }

    fun postUrl(url: String) {
        Log.d(TAG, "收到对方 URL: $url")
        if (isDuplicate("url:$url")) return
        incomingVersion.incrementAndGet()
        _incomingUrl.value = url
    }

    /** 去重窗口内相同内容的重复投递直接丢弃 */
    private fun isDuplicate(key: String): Boolean {
        val now = System.currentTimeMillis()
        val dup = key == lastPostKey && now - lastPostAtMs < DEDUP_WINDOW_MS
        if (dup) {
            Log.d(TAG, "去重窗口内重复投递，丢弃: $key")
        } else {
            lastPostKey = key
            lastPostAtMs = now
        }
        return dup
    }

    /** 清除待处理结果（保存/忽略后调用），同时清去重记录以便下次触碰即时生效 */
    fun clearIncoming() {
        _incomingExchange.value = null
        _incomingUrl.value = null
        lastPostKey = null
        lastPostAtMs = 0L
    }

    fun clearReceiveMode() {
        receiveModeUntil = 0L
        Log.d(TAG, "接收模式已退出，卡模拟恢复")
    }
}
