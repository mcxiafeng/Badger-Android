package top.mcxiafeng.badger.pages.person

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.CardCollection
import top.mcxiafeng.badger.data.QAuxvFriendEntry
import top.mcxiafeng.badger.data.QqImportAction
import top.mcxiafeng.badger.data.QqImportCommitResult
import top.mcxiafeng.badger.data.QqImportCounts
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqImportFileError
import top.mcxiafeng.badger.data.QqImportFileSource
import top.mcxiafeng.badger.data.QqMailAddressListSource
import top.mcxiafeng.badger.data.QqMailCredentials
import top.mcxiafeng.badger.data.QqMailLoginChain
import top.mcxiafeng.badger.data.QqMailWebSession
import top.mcxiafeng.badger.data.QqImportOptions
import top.mcxiafeng.badger.data.QqImportPlan
import top.mcxiafeng.badger.data.QqImportReceipt
import top.mcxiafeng.badger.data.QqImportResultRow
import top.mcxiafeng.badger.data.QqImportRow
import top.mcxiafeng.badger.data.QqImportSkipReason
import top.mcxiafeng.badger.data.QqImportTarget
import top.mcxiafeng.badger.data.QqImportTargetPage
import top.mcxiafeng.badger.data.QqSourceBatch
import top.mcxiafeng.badger.data.QqTargetBlock
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.repository.QqImportRepository
import top.mcxiafeng.badger.ui.navigation.Route
import top.mcxiafeng.badger.ui.navigation.pushUnique
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.nav.core.NavController
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "en-rUS-w400dp-h820dp")
class QqImportNavigationTest {
    @get:Rule val compose = createComposeRule()
    private val fixture = QqImportFixture()
    private val controller = NavController(navBackStackOf(Route.MainTabs, Route.QAuxvImport))
    private val owner = object : NavigationEventDispatcherOwner {
        override val navigationEventDispatcher = NavigationEventDispatcher()
    }
    private val back = DirectNavigationEventInput().also { owner.navigationEventDispatcher.addInput(it) }
    private lateinit var vm: QAuxvImportViewModel
    private var mailRequests = 0

    @After fun close() = owner.navigationEventDispatcher.dispose()

    @Test fun savedIdOpensDetailBackToSameReceiptThenExitsAndReentryIsClean() {
        mount()
        val plan = importAndConfirm()
        compose.onNodeWithText("已存本机").assertExists()
        compose.onNodeWithContentDescription("返回", useUnmergedTree = true).assertDoesNotExist()
        val original = vm
        val receipt = requireNotNull(vm.state.value.receipt)
        assertFalse(vm.canOpen(receipt, 10002L))
        assertFalse(vm.canOpen(receipt.copy(), 72L))
        compose.onNodeWithText("好友丙").assertHasNoClickAction()
        compose.onNodeWithText("好友乙").performClick()
        compose.onNodeWithText("联系人 72").assertExists()
        assertEquals(listOf(Route.MainTabs, Route.QAuxvImport, Route.ContactDetail(72L)), controller.backStack.toList())
        systemBack()
        compose.onNodeWithText("已存本机").assertExists()
        compose.onNodeWithContentDescription("返回", useUnmergedTree = true).assertDoesNotExist()
        assertSame(receipt, vm.state.value.receipt)
        compose.runOnIdle { vm.confirm(plan) }
        systemBack()
        assertEquals(listOf(Route.MainTabs), controller.backStack.toList())
        compose.runOnIdle { controller.pushUnique(Route.QAuxvImport) }
        compose.onNodeWithText("从文件导入").assertExists()
        assertNotSame(original, vm)
        assertEquals(QAuxvImportUiState(), vm.state.value)
        coVerify(exactly = 1) { fixture.repository.commit(any()) }
    }

    @Test fun newBatchResetsTheWholeFlowAndChangedSpaceInvalidates() {
        mount()
        importAndConfirm()
        compose.onNodeWithText("开始新一批导入").performClick()
        compose.onNodeWithText("从文件导入").assertExists()
        assertEquals(QAuxvImportUiState(), vm.state.value)

        fixture.batch = fixture.batch.copy(batchId = "batch-2")
        importAndConfirm()
        compose.runOnIdle { fixture.active.value = AccountScope.local("other") }
        compose.onNodeWithText(SPACE_CHANGED).assertExists()
        assertEquals(QAuxvImportUiState(QAuxvImportStage.Invalidated, notice = SPACE_CHANGED), vm.state.value)
    }

    @Test fun finishingTheReceiptExitsTheImportPage() {
        mount()
        importAndConfirm()
        compose.onNodeWithText("完成").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf(Route.MainTabs), controller.backStack.toList())
    }

    @Test fun mailLoginIsThePrimaryEntryAndFeedsTheSameSelectionFlow() {
        mount()
        compose.onNodeWithText("一键导入").performClick()
        assertEquals(1, mailRequests)
        coEvery { fixture.mailExchange.exchange(any(), any()) } returns QqMailCredentials(fixture.scope.key, "sid=x", "abc")
        coEvery { fixture.mailSource.fetch(any()) } returns fixture.batch.copy(batchId = "mail-1", fileName = "QQ 邮箱通讯录")
        // 授权回调由无界面中转直接写入信箱，导入页经事件流收到后继续。
        compose.runOnIdle { assertNotNull(vm.requestMailLogin()) }
        compose.runOnIdle { fixture.mailSession.deliver("https://ssl.ptlogin2.qq.com/jump?clientkey=k") }
        compose.onNodeWithText("全选").assertExists()
        assertEquals(QAuxvImportStage.Selection, vm.state.value.stage)
        assertEquals("mail-1", vm.state.value.draft?.source?.batchId)
        coVerify(exactly = 1) { fixture.mailExchange.exchange(any(), any()) }
        coVerify(exactly = 1) { fixture.mailSource.fetch(any()) }
        coVerify(exactly = 0) { fixture.source.read(any()) }
    }

    @Test fun switchingToFileEntryAbandonsTheMailWaitAndMailEntryCanRestart() {
        mount()
        compose.runOnIdle {
            // 二选一：重复点击一键导入视为重新发起。
            assertNotNull(vm.requestMailLogin())
            assertNotNull(vm.requestMailLogin())
            // 切到文件入口时自动放弃未完成的授权等待，文件入口不再被锁死。
            assertTrue(vm.requestFile("pick"))
            vm.acceptFile("pick", null)
            assertNotNull(vm.requestMailLogin())
        }
        assertEquals(QAuxvImportStage.File, vm.state.value.stage)
        coVerify(exactly = 0) { fixture.mailSource.fetch(any()) }
    }

    @Test fun mailLoginResultIsDroppedWhenItsSpaceDoesNotMatch() {
        mount()
        val jumpUrl = "https://ssl.ptlogin2.qq.com/jump?clientkey=k"
        compose.runOnIdle {
            vm.requestMailLogin()
            // 授权票据属于其他账号空间，到达后本空间不读取，等待结束可再次发起。
            fixture.mailSession.beginLogin("other")
            fixture.mailSession.deliver(jumpUrl)
        }
        // 跨空间票据被丢弃：读取从未发生，且新的登录等待可以立即建立。
        compose.runOnIdle { }
        Thread.sleep(200)
        assertEquals(QAuxvImportStage.File, vm.state.value.stage)
        assertNull(vm.state.value.notice)
        coVerify(exactly = 0) { fixture.mailSource.fetch(any()) }
    }

    private fun importAndConfirm(): QqImportPlan {
        compose.onNodeWithText("从文件导入").performClick()
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithText("预览导入（3）").performClick()
        val plan = requireNotNull(vm.state.value.plan)
        compose.onNodeWithContentDescription("返回").assertExists()
        compose.onNodeWithText("确认导入").performClick()
        compose.onNodeWithText("已存本机").assertExists()
        return plan
    }

    private fun mount() {
        compose.setContent {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                MiuixTheme {
                    NavDisplay(navController = controller, transition = NavTransitions.None, onBack = { controller.pop() }) {
                        entry<Route.MainTabs> { Text("来源页面") }
                        entry<Route.QAuxvImport> {
                            val model = viewModel<QAuxvImportViewModel> { fixture.create() }
                            vm = model
                            QAuxvImportScreen(model, onBack = { controller.pop() }, onContact = { id ->
                                if (controller.backStack.lastOrNull() == Route.QAuxvImport) controller.pushUnique(Route.ContactDetail(id))
                            }, onMailLogin = { mailRequests++ }) { fixture.pick(model) }
                        }
                        entry<Route.ContactDetail> { route -> Text("联系人 ${route.contactId}") }
                    }
                }
            }
        }
    }

    private fun systemBack() {
        compose.runOnIdle { back.backCompleted() }
        compose.waitForIdle()
    }
}

/** Synthetic repository responses for UI tests only. Matching and persistence use separate Room tests. */
internal class QqImportFixture {
    val source = mockk<QqImportFileSource>()
    val mailSource = mockk<QqMailAddressListSource>()
    val mailExchange = mockk<QqMailLoginChain>()
    val mailSession = QqMailWebSession()
    val repository = mockk<QqImportRepository>()
    val scope = AccountScope.local("ui")
    val active = MutableStateFlow(scope)
    val selectionVersion = MutableStateFlow(0L)
    private val accounts = mockk<AccountStore>()
    val uri: Uri = Uri.parse("content://test/friends.txt")
    val target = QqImportTarget(81L, "小林老师", platformName = "B 站", platformValue = "摄影")
    val blocked = QqImportTarget(82L, "已有账号", block = QqTargetBlock.HAS_QQ)
    var batch = QqSourceBatch(scope.key, "batch-1", "好友.txt", listOf(
        QAuxvFriendEntry(10001L, "好友甲", "好友甲", "小林", 4),
        QAuxvFriendEntry(10002L, "好友乙", null, "好友乙", 4),
        QAuxvFriendEntry(10003L, "好友丙", null, "好友丙", 4),
    ))
    private var request = 0

    init {
        every { accounts.scopeFlow } returns active
        every { accounts.selectionVersion } returns selectionVersion
        every { accounts.current() } answers { active.value }
        coEvery { source.read(any()) } answers { batch }
        coEvery { repository.options() } returns QqImportOptions(
            listOf(CardCollection(1L, "同学"), CardCollection(2L, "同事")), listOf(Tag(5L, "绘画"), Tag(6L, "摄影")))
        coEvery { repository.targets(any(), any(), any(), any()) } returns QqImportTargetPage(listOf(target, blocked), null)
        coEvery { repository.preview(any()) } answers { preview(firstArg()) }
        coEvery { repository.commit(any()) } answers { saved(firstArg()) }
    }

    fun create(handle: SavedStateHandle = SavedStateHandle()) =
        QAuxvImportViewModel(source, repository, scope, accounts, handle, mailSource, mailExchange, mailSession)

    fun pick(vm: QAuxvImportViewModel) {
        val id = "pick-${++request}"
        check(vm.requestFile(id))
        vm.acceptFile(id, uri)
    }

    fun preview(draft: QqImportDraft): QqImportPlan = object : QqImportPlan {
        override val revision = draft.revision
        override val batchId = draft.source.batchId
        override val scopeKey = draft.source.scopeKey
        override val rows = draft.source.entries.filter { it.uin in draft.selectedUins }.map { entry ->
            when {
                entry.uin in draft.skippedUins -> QqImportRow(entry, QqImportAction.SKIP, skipReason = QqImportSkipReason.USER)
                entry.uin == 10003L -> QqImportRow(entry, QqImportAction.SKIP, skipReason = QqImportSkipReason.SELF)
                draft.links[entry.uin] == target.contactId -> QqImportRow(entry, QqImportAction.UPDATE, target,
                    linked = true, addedQq = true)
                else -> QqImportRow(entry, QqImportAction.CREATE, addedQq = true,
                    addedNickname = entry.rawRemark ?: entry.rawNick,
                    addedAvatarUrl = "https://q1.qlogo.cn/g?b=qq&nk=${entry.uin}&s=100")
            }
        }
        override val counts = QqImportCounts(rows.size, rows.count { it.action == QqImportAction.CREATE },
            rows.count { it.action == QqImportAction.UPDATE }, rows.count { it.action == QqImportAction.SKIP })
    }

    fun saved(plan: QqImportPlan): QqImportCommitResult.Saved {
        val rows = plan.rows.map { row ->
            val id = when (row.action) {
                QqImportAction.SKIP -> null
                QqImportAction.UPDATE -> row.target?.contactId
                QqImportAction.CREATE -> if (row.entry.uin == 10002L) 72L else 71L
            }
            QqImportResultRow(row, id)
        }
        return QqImportCommitResult.Saved(QqImportReceipt(plan.scopeKey, plan.batchId, rows, plan.counts, selectionVersion.value))
    }
}
