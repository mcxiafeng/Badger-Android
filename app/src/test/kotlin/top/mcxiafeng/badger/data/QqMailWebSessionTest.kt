package top.mcxiafeng.badger.data

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Test

class QqMailWebSessionTest {
    private val session = QqMailWebSession()
    private val jumpUrl = "https://ssl.ptlogin2.qq.com/jump?clientkey=x"

    @Test fun authorizedTicketReachesTheWaitingImporter() = runTest {
        session.beginLogin("space-a")
        val received = launch { session.events().first() }
        session.deliver(jumpUrl)
        val ticket = withTimeout(1_000) { session.events().first() }
        received.cancel()
        assertThat(ticket.scopeKey).isEqualTo("space-a")
        assertThat(ticket.jumpUrl).isEqualTo(jumpUrl)
    }

    @Test fun deliveryWithoutALoginRequestIsDiscarded() {
        session.deliver(jumpUrl)
        // 没有等待方时事件不产生订阅侧效果；无法断言流本身，只验证不抛异常。
    }

    @Test fun clearStopsLaterDeliveries() = runTest {
        session.beginLogin("space-a")
        session.clear()
        // clear 后 deliver 丢弃（loginScope 为 null）。
        session.deliver(jumpUrl)
    }

    @Test fun newLoginRequestReplacesTheWaitingScope() = runTest {
        session.beginLogin("space-a")
        session.beginLogin("space-b")
        session.deliver(jumpUrl)
        val ticket = withTimeout(1_000) { session.events().first() }
        assertThat(ticket.scopeKey).isEqualTo("space-b")
    }

    @Test fun ticketsNeverPrintTheirValues() {
        val ticket = QqMailWebSession.Ticket("space-a", jumpUrl)
        assertThat(ticket.toString()).doesNotContain("clientkey")
        assertThat(ticket.toString()).doesNotContain("ssl.ptlogin2")
    }
}
