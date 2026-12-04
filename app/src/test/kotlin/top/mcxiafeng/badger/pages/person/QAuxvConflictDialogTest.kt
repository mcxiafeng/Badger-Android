package top.mcxiafeng.badger.pages.person

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.ComposeTimeoutException
import org.robolectric.shadows.ShadowLog
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelStore
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.QAuxvConflictAction
import top.mcxiafeng.badger.data.QAuxvFriendEntry
import top.mcxiafeng.badger.data.QAuxvImportProgress
import top.mcxiafeng.badger.data.QAuxvImportSummary
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp")
class QAuxvConflictDialogTest {
    @get:Rule val compose = createComposeRule()
    private val repository = mockk<ContactRepository>()
    private val context = mockk<Context>()
    private val resolver = mockk<ContentResolver>(relaxed = true)
    private val store = ViewModelStore()
    private lateinit var vm: QAuxvImportViewModel
    private var fileText = """[{"uin":10001,"nick":"好友甲","status":4},{"uin":10002,"nick":"好友乙","status":4},{"uin":10003,"nick":"好友丙","status":4}]"""
    private var decisions: List<Triple<QAuxvFriendEntry, Long?, QAuxvConflictAction>> = emptyList()
    private var returned = 0
    private val owner = object : NavigationEventDispatcherOwner {
        override val navigationEventDispatcher = NavigationEventDispatcher()
    }
    private val back = DirectNavigationEventInput().also { owner.navigationEventDispatcher.addInput(it) }

    @Before fun setup() {
        every { context.contentResolver } returns resolver
        every { resolver.openInputStream(any()) } answers { fileText.byteInputStream() }
        coEvery { repository.findExistingQQContacts(any()) } answers {
            val ids = firstArg<List<QAuxvFriendEntry>>().map { it.uin }.toSet()
            mapOf(10001L to 11L, 10003L to 33L).filterKeys { it in ids }
        }
        coEvery { repository.importQAuxvFriends(any(), any(), any()) } coAnswers {
            decisions = firstArg()
            QAuxvImportSummary(
                inserted = decisions.count { it.third == QAuxvConflictAction.InsertAnyway },
                replaced = decisions.count { it.third == QAuxvConflictAction.Replace },
                skipped = decisions.count { it.third == QAuxvConflictAction.Skip },
            )
        }
        vm = QAuxvImportViewModel(repository, context)
        store.put("import", vm)
    }

    @After fun close() { compose.runOnIdle { store.clear() }; owner.navigationEventDispatcher.dispose() }

    @Test fun filePreviewDefaultSkipAndPersistentResult() {
        mount()
        loadFile()
        compose.onNodeWithText("已选 3 / 3").assertIsDisplayed()
        compose.onNodeWithText("处理重复 (2)").performClick()
        coVerify(exactly = 0) { repository.importQAuxvFriends(any(), any(), any()) }
        compose.onNodeWithText("确认导入").performClick()
        awaitStage(QAuxvImportStage.Finished)
        compose.onNodeWithText("导入完成").assertIsDisplayed()
        assertEquals(listOf(10001L, 10002L, 10003L), decisions.map { it.first.uin })
        assertEquals(listOf(11L, null, 33L), decisions.map { it.second })
        assertEquals(listOf(QAuxvConflictAction.Skip, QAuxvConflictAction.InsertAnyway, QAuxvConflictAction.Skip), decisions.map { it.third })
        compose.onNodeWithText("返回联系人").performClick()
        assertEquals(1, returned)
    }

    @Test fun selectionControlsExcludeUncheckedFriendsAndBypassConflictStep() {
        mount(); loadFile()
        compose.onNodeWithText("全不选").performClick()
        compose.onNodeWithText("导入 (0)").assertIsNotEnabled()
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithText("好友甲").performClick()
        compose.onNodeWithText("好友丙").performClick()
        compose.onNodeWithText("导入 (1)").performClick()
        awaitStage(QAuxvImportStage.Finished)
        assertEquals(listOf(10002L), decisions.map { it.first.uin })
        assertEquals(QAuxvConflictAction.InsertAnyway, decisions.single().third)
    }

    @Test fun batchChoicesAndIndividualExceptionRemainDraftUntilConfirmation() {
        mount(); loadFile(); compose.onNodeWithText("处理重复 (2)").performClick()
        batchPick("仍新增")
        assertEquals(3, vm.state.value.insertCount)
        batchPick("跳过")
        assertEquals(2, vm.state.value.skipCount)
        batchPick("替换")
        compose.onNodeWithContentDescription("处理 QQ 10001").performClick(); pick("跳过")
        assertEquals(1, vm.state.value.replaceCount)
        coVerify(exactly = 0) { repository.importQAuxvFriends(any(), any(), any()) }
        compose.onNodeWithText("确认导入").performClick()
        awaitStage(QAuxvImportStage.Finished)
        assertEquals(listOf(QAuxvConflictAction.Skip, QAuxvConflictAction.InsertAnyway, QAuxvConflictAction.Replace), decisions.map { it.third })
    }

    @Test fun predictiveBackPreservesSelectionAndDoesNotLeaveImport() {
        mount(); loadFile(); compose.onNodeWithText("处理重复 (2)").performClick()
        batchPick("替换")
        compose.runOnIdle { back.backStarted(NavigationEvent(progress = 0f)) }
        compose.runOnIdle { back.backProgressed(NavigationEvent(progress = 0.8f)) }
        compose.runOnIdle { back.backCancelled() }
        assertEquals(QAuxvImportStage.Conflicts, vm.state.value.stage)
        assertEquals(2, vm.state.value.replaceCount)
        compose.runOnIdle { back.backStarted(NavigationEvent(progress = 0f)) }
        compose.runOnIdle { back.backProgressed(NavigationEvent(progress = 0.9f)) }
        compose.runOnIdle { back.backCompleted() }
        compose.onNodeWithText("已选 3 / 3").assertIsDisplayed()
        assertEquals(0, returned)
        compose.onNodeWithText("处理重复 (2)").performClick()
        assertEquals(2, vm.state.value.skipCount)
        coVerify(exactly = 0) { repository.importQAuxvFriends(any(), any(), any()) }
    }

    @Test @Config(qualifiers = "w640dp-h360dp")
    fun emptyFileHasReselectActionAndNoScrollableList() {
        fileText = "[]"
        mount(fontScale = 2f); chooseFile(); awaitStage(QAuxvImportStage.Empty)
        compose.onNodeWithText("未找到好友").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).assertDoesNotExist()
        fileText = """[{"uin":10002,"nick":"好友乙","status":4}]"""
        compose.onNodeWithText("重新选择文件").performClick()
        awaitStage(QAuxvImportStage.Selection)
        compose.onNodeWithText("好友乙").assertIsDisplayed()
    }

    @Test fun badFileShowsFailureAndCanSelectAgainWithoutOldResults() {
        fileText = "[{bad json"
        mount(); chooseFile(); awaitStage(QAuxvImportStage.ReadError)
        compose.onNodeWithText("无法准备导入").assertIsDisplayed()
        coVerify(exactly = 0) { repository.importQAuxvFriends(any(), any(), any()) }
        fileText = """[{"uin":10002,"nick":"好友乙","status":4}]"""
        compose.onNodeWithText("重新选择文件").performClick()
        awaitStage(QAuxvImportStage.Selection)
        compose.onNodeWithText("导入 (1)").assertIsDisplayed()
    }

    @Test fun progressBlocksRepeatedSubmitAndBackThenSeparatesFailedWrites() {
        val finish = CompletableDeferred<QAuxvImportSummary>()
        coEvery { repository.importQAuxvFriends(any(), any(), any()) } coAnswers {
            val report = thirdArg<(QAuxvImportProgress) -> Unit>()
            report(QAuxvImportProgress(QAuxvImportProgress.Phase.Writing, 2, 3))
            finish.await()
        }
        mount(); loadFile(); compose.onNodeWithText("处理重复 (2)").performClick()
        compose.onNodeWithText("确认导入").performClick()
        awaitStage(QAuxvImportStage.Importing)
        compose.onNodeWithText("写入联系人").assertIsDisplayed()
        compose.onNodeWithText("已处理 2 / 3").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").assertIsNotEnabled()
        compose.runOnIdle { vm.confirmImport(); back.backCompleted() }
        assertEquals(0, returned)
        compose.runOnIdle { finish.complete(QAuxvImportSummary(skipped = 3)) }
        awaitStage(QAuxvImportStage.Finished)
        compose.onNodeWithText("导入未完成").assertIsDisplayed()
        assertEquals(QAuxvImportResult(0, 0, 2, 1), vm.state.value.result)
        coVerify(exactly = 1) { repository.importQAuxvFriends(any(), any(), any()) }
    }

    @Test fun fatalWriteFailureDoesNotOfferBlindRetryOrClaimSuccess() {
        coEvery { repository.importQAuxvFriends(any(), any(), any()) } throws IllegalStateException("write failed")
        mount(); loadFile(); compose.onNodeWithText("处理重复 (2)").performClick()
        compose.onNodeWithText("确认导入").performClick(); awaitStage(QAuxvImportStage.WriteError)
        compose.onNodeWithText("导入未正常完成").assertIsDisplayed()
        compose.onNodeWithText("导入完成").assertDoesNotExist()
        compose.onNodeWithText("返回联系人").assertIsDisplayed()
    }

    @Test fun cancelledFilePickerAndLateReadDoNotRestoreAbandonedDraft() {
        val existing = CompletableDeferred<Map<Long, Long>>()
        val entered = CompletableDeferred<Unit>()
        coEvery { repository.findExistingQQContacts(any()) } coAnswers { entered.complete(Unit); existing.await() }
        mount()
        compose.runOnIdle { assertTrue(vm.requestFile()); vm.acceptFile(null) }
        assertEquals(QAuxvImportStage.File, vm.state.value.stage)
        chooseFile(); awaitStage(QAuxvImportStage.Reading)
        compose.waitUntil(WAIT_TIMEOUT_MS) { compose.waitForIdle(); entered.isCompleted }
        compose.onNodeWithContentDescription("返回").performClick()
        compose.runOnIdle { existing.complete(emptyMap()) }
        assertEquals(QAuxvImportStage.File, vm.state.value.stage)
        assertEquals(1, returned)
    }

    @Test @Config(qualifiers = "w640dp-h360dp")
    fun longNamesAndLargeTextKeepLastFriendAndConfirmationReachable() {
        fileText = fileText.replace("好友", "这是一位姓名很长需要完整显示的联系人")
        mount(fontScale = 2f); loadFile()
        compose.onNodeWithText("处理重复 (2)").performClick()
        scrollTo(hasContentDescription("处理 QQ 10003"))
        compose.onNodeWithContentDescription("处理 QQ 10003").assertIsDisplayed().performClick()
        pick("仍新增")
        compose.onNodeWithText("确认导入").assertIsDisplayed().performClick()
        awaitStage(QAuxvImportStage.Finished)
        compose.onNodeWithText("返回联系人").performScrollTo().assertIsDisplayed()
        assertEquals(QAuxvConflictAction.InsertAnyway, decisions.last().third)
    }

    @Test fun repeatedQqInSourceIsRejectedWithoutDiscardingOneEntry() {
        fileText = """[{"uin":10001,"nick":"名字甲","status":4},{"uin":10001,"nick":"名字乙","status":4}]"""
        mount(); chooseFile(); awaitStage(QAuxvImportStage.ReadError)
        compose.onNodeWithText("无法准备导入").assertIsDisplayed()
        coVerify(exactly = 0) { repository.findExistingQQContacts(any()) }
        coVerify(exactly = 0) { repository.importQAuxvFriends(any(), any(), any()) }
    }

    @Test fun changedDuplicateTargetsRequireNewReviewBeforeAnyWrite() {
        mount(); loadFile(); compose.onNodeWithText("处理重复 (2)").performClick()
        batchPick("替换")
        coEvery { repository.findExistingQQContacts(any()) } returns mapOf(10001L to 111L, 10002L to 22L)
        compose.onNodeWithText("确认导入").performClick()
        awaitStage(QAuxvImportStage.Conflicts)
        assertEquals(mapOf(10001L to 111L, 10002L to 22L), vm.state.value.existing)
        assertEquals(2, vm.state.value.skipCount)
        assertEquals(0, vm.state.value.replaceCount)
        coVerify(exactly = 0) { repository.importQAuxvFriends(any(), any(), any()) }
        compose.onNodeWithText("确认导入").performClick(); awaitStage(QAuxvImportStage.Finished)
        assertEquals(listOf(111L, 22L, null), decisions.map { it.second })
    }

    @Test fun ownProfileCannotBeReplacedIndividuallyOrInBatch() {
        coEvery { repository.findExistingQQContacts(any()) } returns mapOf(10001L to -1L, 10003L to 33L)
        mount(); loadFile(); compose.onNodeWithText("处理重复 (2)").performClick()
        compose.onNodeWithContentDescription("处理 QQ 10001").performClick()
        compose.onNode(hasText("替换") and isSelectable()).assertIsNotEnabled()
        pick("跳过")
        compose.runOnIdle {
            vm.chooseAction(10001L, QAuxvConflictAction.Replace)
            vm.chooseAction(null, QAuxvConflictAction.Replace)
        }
        assertEquals(0, vm.state.value.replaceCount)
        compose.onNodeWithContentDescription("处理 QQ 10003").performClick(); pick("替换")
        compose.onNodeWithText("确认导入").performClick(); awaitStage(QAuxvImportStage.Finished)
        assertEquals(QAuxvConflictAction.Skip, decisions.first().third)
        assertEquals(QAuxvConflictAction.Replace, decisions.last().third)
    }

    private fun mount(fontScale: Float = 1f) {
        compose.setContent {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner,
                LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MiuixTheme {
                    val state by vm.state.collectAsState()
                    QAuxvImportScreen(state, onBack = {
                        if (state.stage == QAuxvImportStage.Conflicts) vm.backToSelection()
                        else { vm.cancelReading(); returned++ }
                    }, onPickFile = { if (vm.requestFile()) vm.acceptFile(Uri.parse("content://test/friends.json")) },
                        onToggle = vm::toggle, onToggleAll = vm::toggleAll, onContinue = vm::continueImport,
                        onChooseAction = vm::chooseAction, onConfirm = vm::confirmImport)
                }
            }
        }
    }

    private fun chooseFile() { compose.onNodeWithText("选择文件").performScrollTo().performClick() }
    private fun loadFile() { chooseFile(); awaitStage(QAuxvImportStage.Selection) }
    private fun awaitStage(stage: QAuxvImportStage) {
        try {
            compose.waitUntil(WAIT_TIMEOUT_MS) {
                compose.waitForIdle()
                vm.state.value.stage == stage
            }
        } catch (error: ComposeTimeoutException) {
            throw AssertionError("Expected $stage, actual=${vm.state.value.stage}; logs=" +
                ShadowLog.getLogsForTag("QAuxvImportViewModelTester").joinToString { it.msg }, error)
        }
        compose.waitForIdle()
    }
    private fun scrollTo(matcher: SemanticsMatcher) { compose.onNode(hasScrollToIndexAction()).performScrollToNode(matcher) }
    private fun batchPick(label: String) { compose.onNodeWithContentDescription("批量设置重复项").performClick(); pick(label) }
    private fun pick(label: String) { compose.onNode(hasText(label) and isSelectable()).performClick() }
    private companion object { const val WAIT_TIMEOUT_MS = 10_000L }
}
