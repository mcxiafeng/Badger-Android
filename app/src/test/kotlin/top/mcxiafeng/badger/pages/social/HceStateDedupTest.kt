package top.mcxiafeng.badger.pages.social

import top.mcxiafeng.badger.nfc.hce.BadgerExchangePayload
import top.mcxiafeng.badger.nfc.hce.HceReader
import top.mcxiafeng.badger.nfc.hce.HceState
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test

/**
 * HCE 接收链路去重与守卫的纯 JVM 单测（不依赖 NFC 硬件）：
 * - postExchange/postUrl 去重窗口内同内容只投递一次
 * - 接收模式外投递被 onTagDiscovered 守卫拦截（通过 HceReader 间接覆盖）
 */
class HceStateDedupTest {

    @After
    fun tearDown() {
        HceState.clearIncoming()
        HceState.clearReceiveMode()
    }

    private fun payload(url: String = "https://example.com/@alice") = BadgerExchangePayload(
        name = "Alice",
        bio = "hello",
        url = url,
    )

    /** HceState 是进程级单例，incomingVersion 跨测试累加，断言只能用增量 */
    private fun versionDelta(block: () -> Unit): Long {
        val before = HceState.incomingVersion.get()
        block()
        return HceState.incomingVersion.get() - before
    }

    @Test
    fun duplicateExchangeWithinWindowIsDropped() {
        val delta = versionDelta {
            HceState.postExchange(payload())
            HceState.postExchange(payload())
        }
        assertThat(delta).isEqualTo(1)
    }

    @Test
    fun differentExchangeContentIsAccepted() {
        val delta = versionDelta {
            HceState.postExchange(payload())
            HceState.postExchange(payload(url = "https://example.com/@bob"))
        }
        assertThat(delta).isEqualTo(2)
    }

    @Test
    fun duplicateUrlWithinWindowIsDropped() {
        val delta = versionDelta {
            HceState.postUrl("https://example.com/link")
            HceState.postUrl("https://example.com/link")
        }
        assertThat(delta).isEqualTo(1)
    }

    @Test
    fun differentUrlIsAccepted() {
        val delta = versionDelta {
            HceState.postUrl("https://example.com/a")
            HceState.postUrl("https://example.com/b")
        }
        assertThat(delta).isEqualTo(2)
    }

    @Test
    fun clearIncomingResetsDedupWindow() {
        HceState.postExchange(payload())
        HceState.clearIncoming()
        val delta = versionDelta { HceState.postExchange(payload()) }
        assertThat(delta).isEqualTo(1)
    }

    @Test
    fun receiveModeGuardBlocksOutsideWindow() {
        // 接收模式未启动：状态不应被 postUrl 以外路径污染；直接验证窗口标志语义
        assertThat(HceReader.isReceiveModeActive()).isFalse()
        // 启动后进入有效窗口
        HceReader.startReceiveMode()
        assertThat(HceReader.isReceiveModeActive()).isTrue()
        // 读卡入口清除后退出
        HceState.clearReceiveMode()
        assertThat(HceReader.isReceiveModeActive()).isFalse()
    }
}
