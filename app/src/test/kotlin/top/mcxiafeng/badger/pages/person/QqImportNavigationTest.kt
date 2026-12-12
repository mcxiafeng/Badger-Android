package top.mcxiafeng.badger.pages.person

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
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
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.CardCollection
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.QAuxvFriendEntry
import top.mcxiafeng.badger.data.QqImportAction
import top.mcxiafeng.badger.data.QqImportCommitResult
import top.mcxiafeng.badger.data.QqImportCounts
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqImportFileSource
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
import top.mcxiafeng.badger.domain.QqEnrichmentProgress
import top.mcxiafeng.badger.domain.QqImportEnrichment
import top.mcxiafeng.badger.ui.navigation.Route
import top.mcxiafeng.badger.ui.navigation.pushUnique
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.nav.core.NavController
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h1000dp-mdpi")
class QqImportNavigationTest {
    @get:Rule val compose = createComposeRule()
    private val fixture = QqImportFixture()
    private val controller = NavController(navBackStackOf(Route.MainTabs, Route.QAuxvImport))
    private val owner = object : NavigationEventDispatcherOwner {
        override val navigationEventDispatcher = NavigationEventDispatcher()
    }
    private val back = DirectNavigationEventInput().also { owner.navigationEventDispatcher.addInput(it) }
    private lateinit var vm: QAuxvImportViewModel

    @After fun close() = owner.navigationEventDispatcher.dispose()

    @Test fun savedIdOpensDetailBackToSameReceiptThenExitsAndReentryIsClean() {
        mount()
        val plan = importWithConsent()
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
        fixture.progress.value = QqEnrichmentProgress(total = 2, processed = 2, updated = 1)
        systemBack()
        compose.onNodeWithText("已存本机").assertExists()
        compose.onNodeWithText("已补全 1 位 · 无变化 1 位").assertExists()
        assertEquals(0, fixture.progress.subscriptionCount.value)
        compose.onNodeWithContentDescription("返回", useUnmergedTree = true).assertDoesNotExist()
        assertSame(receipt, vm.state.value.receipt)
        compose.runOnIdle { vm.confirm(plan) }
        systemBack()
        assertEquals(listOf(Route.MainTabs), controller.backStack.toList())
        compose.runOnIdle { controller.pushUnique(Route.QAuxvImport) }
        compose.onNodeWithText("选择文件").assertExists()
        assertNotSame(original, vm)
        assertEquals(QAuxvImportUiState(), vm.state.value)
        coVerify(exactly = 1) { fixture.repository.commit(any()) }
        verify(exactly = 1) { fixture.enrichment.start(receipt) }
    }

    @Test fun newBatchAndChangedSpaceDetachFromProgressAndNeverReuseConsent() {
        mount()
        importWithConsent()
        assertEquals(1, fixture.progress.subscriptionCount.value)
        compose.onNodeWithText("开始新一批导入").performClick()
        compose.onNodeWithText("选择文件").assertExists()
        assertEquals(0, fixture.progress.subscriptionCount.value)
        assertEquals(QAuxvImportUiState(), vm.state.value)

        val next = MutableStateFlow(QqEnrichmentProgress(total = 2))
        every { fixture.enrichment.start(any()) } returns next
        fixture.batch = fixture.batch.copy(batchId = "batch-2")
        importWithConsent()
        assertEquals(1, next.subscriptionCount.value)
        fixture.progress.value = QqEnrichmentProgress(total = 2, processed = 2, failed = 2)
        compose.waitForIdle()
        assertEquals(next.value, vm.state.value.enrichmentProgress)
        compose.runOnIdle { fixture.active.value = AccountScope.local("other") }
        compose.onNodeWithText(SPACE_CHANGED).assertExists()
        assertEquals(0, next.subscriptionCount.value)
        next.value = QqEnrichmentProgress(total = 2, processed = 2, updated = 2)
        compose.waitForIdle()
        assertEquals(QAuxvImportUiState(QAuxvImportStage.Invalidated, notice = SPACE_CHANGED), vm.state.value)
        verify(exactly = 2) { fixture.enrichment.start(any()) }
    }

    private fun importWithConsent(): QqImportPlan {
        compose.onNodeWithText("选择文件").performClick()
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithText("预览导入（3）").performClick()
        val plan = requireNotNull(vm.state.value.plan)
        compose.onNodeWithContentDescription("返回").assertExists()
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOff().performClick()
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOn()
        compose.onNodeWithText("同意").assertDoesNotExist()
        verify(exactly = 0) { fixture.enrichment.start(match { it.batchId == plan.batchId }) }
        compose.onNodeWithText("确认导入").performClick()
        compose.onNodeWithText("正在补全资料 0/2").assertExists()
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
                            }) { fixture.pick(model) }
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

internal const val ENRICHMENT_OPTION = "联网补全昵称和头像"

/** Synthetic repository responses for UI tests only. Matching and persistence use separate Room tests. */
internal class QqImportFixture {
    val source = mockk<QqImportFileSource>()
    val repository = mockk<QqImportRepository>()
    val enrichment = mockk<QqImportEnrichment>()
    val progress = MutableStateFlow(QqEnrichmentProgress(total = 2))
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
        every { enrichment.start(any()) } returns progress
    }

    fun create(handle: SavedStateHandle = SavedStateHandle()) =
        QAuxvImportViewModel(source, repository, scope, accounts, handle, enrichment)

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
                    linked = true, addedQq = true, addedNickname = entry.rawNick)
                else -> QqImportRow(entry, QqImportAction.CREATE, addedQq = true, addedNickname = entry.rawNick)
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
            val account = id?.let { ContactPlatform(id = it, contactId = it, platformKey = "qq",
                value = row.entry.uin.toString(), displayName = row.addedNickname) }
            QqImportResultRow(row, id, account, missingAvatar = id != null)
        }
        return QqImportCommitResult.Saved(QqImportReceipt(plan.scopeKey, plan.batchId, rows, plan.counts, selectionVersion.value))
    }
}
