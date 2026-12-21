package top.mcxiafeng.badger.data

import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * QQ 邮箱授权的内存信箱：导入页发起登录时登记账号空间，QQ 客户端回调（由无界面的中转 Activity 交付）
 * 以事件流通知导入页 ViewModel 继续。
 *
 * 硬边界：纯内存、一次性事件（只发给当前等待的订阅者）。禁止落盘、禁止复用为“记住登录态”的凭据库。
 */
@Singleton
class QqMailWebSession @Inject constructor() {
    /** 授权票据：带 clientkey 的 ptlogin 跳转地址。toString 不输出票据值。 */
    class Ticket(val scopeKey: String, val jumpUrl: String, val deliveredAt: Long = System.currentTimeMillis()) {
        override fun toString() = "Ticket(scopeKey=${scopeKey.length}字符, url=${jumpUrl.length}字符)"
    }

    private val ticketEvents = MutableSharedFlow<Ticket>(replay = 1)
    private val events = ticketEvents.asSharedFlow()

    /** 授权事件：订阅者按 deliveredAt 过滤自己发起登录之前的旧票据。 */
    fun events(): SharedFlow<Ticket> = events

    /** 发起登录时登记等待的账号空间；客户端回调可能落在任何组件上，靠它补全归属。 */
    fun beginLogin(scopeKey: String) {
        synchronized(this) { loginScope = scopeKey }
        Log.d(TAG, "开始等待 QQ 邮箱授权")
    }

    /** 收到 QQ 客户端回调后发出票据事件；没有等待中的登录时丢弃。 */
    fun deliver(jumpUrl: String) {
        val key = synchronized(this) { loginScope } ?: run {
            Log.d(TAG, "没有等待中的导入流程，丢弃授权结果")
            return
        }
        ticketEvents.tryEmit(Ticket(key, jumpUrl))
        Log.d(TAG, "已发出 QQ 邮箱授权票据")
    }

    /** 导入流程结束或取消时调用，之后的回调将被丢弃。 */
    fun clear() {
        synchronized(this) { loginScope = null }
    }

    @Volatile
    private var loginScope: String? = null

    private companion object {
        const val TAG = "QqMailWebSessionTester"
    }
}
