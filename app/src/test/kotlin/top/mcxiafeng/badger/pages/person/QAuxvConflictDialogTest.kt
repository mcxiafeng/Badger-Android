package top.mcxiafeng.badger.pages.person

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.mcxiafeng.badger.data.CardCollection
import top.mcxiafeng.badger.data.QqImportAssignment
import top.mcxiafeng.badger.data.QqImportOptions
import top.mcxiafeng.badger.data.QqImportCommitResult
import top.mcxiafeng.badger.data.QqImportCounts
import top.mcxiafeng.badger.data.QqImportFileError
import top.mcxiafeng.badger.data.QqImportFileException
import top.mcxiafeng.badger.data.QqImportSkipReason
import top.mcxiafeng.badger.data.QqImportTargetPage
import top.mcxiafeng.badger.data.QqSourceBatch
import top.mcxiafeng.badger.data.QqSourceGroup
import top.mcxiafeng.badger.data.QqSourceReport
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.domain.QqEnrichmentProgress
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp-mdpi")
class QAuxvConflictDialogTest {
    @get:Rule val compose = createComposeRule()
    private val fixture = QqImportFixture()
    private val repository = fixture.repository
    private var handle = SavedStateHandle()
    private val store = ViewModelStore()
    private lateinit var vm: QAuxvImportViewModel
    private val screen get() = vm.state.value
    private val draft get() = requireNotNull(screen.draft)
    private val plan get() = requireNotNull(screen.plan)
    private val owner = object : NavigationEventDispatcherOwner {
        override val navigationEventDispatcher = NavigationEventDispatcher()
    }
    private val back = DirectNavigationEventInput().also { owner.navigationEventDispatcher.addInput(it) }

    @Before fun setup() {
        vm = fixture.create(handle)
        store.put("import", vm)
    }

    @After fun close() {
        compose.runOnIdle { store.clear() }
        owner.navigationEventDispatcher.dispose()
    }

    @Test fun flatFileStartsEmptyExcludesUncheckedFriendsAndRequiresPreviewEvenWithoutMatches() {
        fixture.batch = fixture.batch.copy(report = QqSourceReport(1, 1, 1))
        load()
        compose.onNodeWithText("已选 0 / 3").assertIsDisplayed()
        compose.onNodeWithText("合并 1 条重复记录，排除 1 个冲突号码、1 条无效记录").assertExists()
        compose.onNodeWithText("批量设置").assertDoesNotExist()
        compose.onNodeWithText("预览导入（0）").assertIsNotEnabled()
        click("全选")
        click("好友甲")
        click("好友丙")
        click("预览导入（1）")
        assertEquals(listOf(10002L), plan.rows.map { it.entry.uin })
        assertEquals(QqImportCounts(1, 1, 0, 0), plan.counts)
        coVerify(exactly = 0) { repository.commit(any()) }
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOff()
        click("确认导入")
        compose.onNodeWithText("已存本机").assertIsDisplayed()
        assertNoEnrichment()
        assertNull(screen.draft)
        assertNull(screen.plan)
        assertNull(screen.panel)
        assertTrue(handle.keys().isEmpty())
        click("开始新一批导入")
        assertEquals(QAuxvImportUiState(), screen)
    }

    // API 28 上 Miuix 底部面板的非对称圆角靠 Path.op 判断触点，Robolectric 旧图形模式未实现此运算。
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun groupDisclosureIsIndependentAndBatchOnlyAppendsToSelectedSections() {
        fixture.batch = fixture.batch.copy(entries = fixture.batch.entries.mapIndexed { index, entry ->
            entry.copy(group = if (index < 2) QqSourceGroup("a", "同好") else QqSourceGroup("b", "工作"))
        })
        load()
        val group = compose.onNodeWithContentDescription("选择同好的好友")
        group.assertIsOff().performClick()
        group.assertIsOn()
        click("好友甲")
        group.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Indeterminate))
        click("同好")
        compose.onNodeWithText("好友乙").assertDoesNotExist()
        assertEquals(setOf(10002L), draft.selectedUins)
        compose.runOnIdle {
            assign("a", QqImportAssignment(1L, setOf(5L)))
            assign("b", QqImportAssignment(2L))
        }
        click("批量设置")
        compose.onNodeWithText("摄影").assertIsDisplayed().assertIsOff()
        click("摄影")
        compose.onNodeWithText("摄影").assertIsOn()
        assertEquals(setOf(6L), (screen.panel as QqAssignmentPanel).value.tagIds)
        click("应用")
        assertNull(screen.panel)
        assertEquals(QqImportAssignment(1L, setOf(5L, 6L)), draft.assignments["a"])
        assertEquals(QqImportAssignment(2L), draft.assignments["b"])
        compose.runOnIdle { assign(null, QqImportAssignment(), bulk = true) }
        assertEquals(QqImportAssignment(null, setOf(5L, 6L)), draft.assignments["a"])
        assertEquals(2L, draft.assignments["b"]?.collectionId)
        coVerify(exactly = 0) { repository.commit(any()) }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun searchLinkUndoSkipRestoreAndPredictiveBackPreserveTheCurrentDraft() {
        load()
        click("好友甲")
        click("预览导入（1）")
        action("关联已有联系人 好友甲")
        compose.onNodeWithText("已有账号").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("摄影")
        compose.waitForIdle()
        coVerify { repository.targets(any(), 10001L, "摄影", 0) }
        assertEquals("摄影", (screen.panel as QqTargetPanel).query)
        compose.onNodeWithText("小林老师").assertIsDisplayed()
        click("小林老师")
        assertNull(screen.panel)
        assertEquals(mapOf(10001L to 81L), draft.links)
        assertEquals(QqImportCounts(1, 0, 1, 0), plan.counts)
        authorizeEnrichment()
        action("撤销关联 好友甲")
        assertTrue(draft.links.isEmpty())
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOff()
        action("关联已有联系人 好友甲")
        click("小林老师")
        action("变更明细 好友甲")
        compose.onNodeWithText("原姓名和平台资料").assertExists()
        action("跳过 好友甲")
        assertEquals(QqImportSkipReason.USER, plan.rows.single().skipReason)
        compose.onNodeWithContentDescription("撤销关联 好友甲").assertDoesNotExist()
        compose.onNodeWithText("原姓名和平台资料").assertDoesNotExist()
        action("恢复导入 好友甲")
        compose.onNodeWithContentDescription("撤销关联 好友甲").assertExists()
        val current = draft
        val previous = plan
        compose.runOnIdle { back.backStarted(NavigationEvent(progress = 0f)) }
        compose.runOnIdle { back.backProgressed(NavigationEvent(progress = 0.8f)) }
        compose.runOnIdle { back.backCancelled() }
        assertSame(previous, plan)
        compose.runOnIdle { back.backStarted(NavigationEvent(progress = 0f)) }
        compose.runOnIdle { back.backCompleted() }
        compose.onNodeWithText("已选 1 / 3").assertIsDisplayed()
        compose.runOnIdle { back.backCompleted() }
        click("继续选择好友")
        assertSame(current, draft)
        click("预览导入（1）")
        assertEquals(81L, plan.rows.single().target?.contactId)
        compose.runOnIdle { vm.confirm(previous) }
        coVerify(exactly = 0) { repository.commit(any()) }
    }

    @Test fun skippedAndReselectedLinksCannotTakeAnOccupiedTarget() {
        load()
        click("全选")
        click("预览导入（3）")
        compose.runOnIdle {
            associate(0)
            vm.toggleSkip(plan, plan.rows.first())
            associate(1)
            vm.toggleSkip(plan, plan.rows.first())
            assertEquals(mapOf(10002L to 81L), draft.links)
            vm.back()
            vm.toggle(draft, 10002L)
            vm.preview(draft)
            associate(0)
            vm.back()
            vm.toggle(draft, 10002L)
            vm.preview(draft)
            assertEquals(mapOf(10001L to 81L), draft.links)
            assertEquals(QqImportSkipReason.SELF, plan.rows.last().skipReason)
            vm.linkPicker(plan, plan.rows.last())
            assertNull(screen.panel)
        }
        coVerify(exactly = 0) { repository.commit(any()) }
    }

    @Test fun cancelledAndSupersededSearchCannotReplaceNewTargets() {
        val pending = CompletableDeferred<QqImportTargetPage>()
        coEvery { repository.targets(any(), any(), "旧", any()) } coAnswers { pending.await() }
        load()
        click("好友甲")
        click("预览导入（1）")
        compose.runOnIdle {
            vm.linkPicker(plan, plan.rows.first())
            val original = screen.panel as QqTargetPanel
            vm.search(original, "旧")
            vm.search(screen.panel as QqTargetPanel, "新")
            pending.complete(QqImportTargetPage(emptyList(), null))
            vm.link(original, fixture.target)
            val latest = screen.panel as QqTargetPanel
            assertEquals("新", latest.query)
            assertEquals(fixture.target, latest.items.first())
            vm.link(latest, fixture.blocked)
            assertTrue(draft.links.isEmpty())
        }
    }

    @Test fun singleTapTogglesEnrichmentWithoutDialogAndStalePreviewCannotReenableIt() {
        previewOne()
        val old = plan
        compose.onNodeWithText("QQ 号将发送至 xiaoapi.cn 和 qlogo.cn").assertIsDisplayed().performClick()
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOn()
        compose.onNodeWithText("同意").assertDoesNotExist()
        compose.onNodeWithText("暂不").assertDoesNotExist()
        coVerify(exactly = 0) { repository.commit(any()) }
        assertNoEnrichment()
        click(ENRICHMENT_OPTION)
        assertNull(screen.enrichmentConsent)
        compose.runOnIdle { vm.back() }
        click("预览导入（1）")
        compose.runOnIdle { vm.setEnrichment(old, true) }
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOff()
        click("确认导入")
        compose.onNodeWithText("已存本机").assertExists()
        assertNoEnrichment()
    }

    @Test fun disablingConsentAndReturningToSamePreviewNeverStartsEnrichment() {
        previewOne()
        authorizeEnrichment()
        click(ENRICHMENT_OPTION)
        compose.runOnIdle { vm.back() }
        click("预览导入（1）")
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOff()
        click("确认导入")
        compose.onNodeWithText("已存本机").assertExists()
        assertNoEnrichment()
    }

    @Test fun changingFriendsWithSameCountAndDiscardingResetConsent() {
        previewOne()
        authorizeEnrichment()
        compose.runOnIdle {
            vm.back()
            vm.toggle(draft, 10001L)
            vm.toggle(draft, 10002L)
            vm.preview(draft)
        }
        assertEquals(10002L, plan.rows.single().entry.uin)
        authorizeEnrichment()
        click("取消")
        click("放弃")
        assertEquals(QAuxvImportUiState(), screen)
        assertNoEnrichment()
    }

    @Test fun switchingAwayAndBackBeforeConfirmationInvalidatesTheWholeGrant() {
        previewOne()
        authorizeEnrichment()
        val reviewed = plan
        compose.runOnIdle {
            // scopeFlow 仍是原空间，提交回调可能先于账号观察协程执行。
            fixture.selectionVersion.value += 2
            vm.confirm(reviewed)
        }
        compose.waitForIdle()
        assertEquals(QAuxvImportStage.Invalidated, screen.stage)
        assertNull(screen.enrichmentConsent)
        coVerify(exactly = 0) { repository.commit(any()) }
        assertNoEnrichment()
    }

    @Test fun allSkippedDisablesConsentButCanStillFinishLocalReview() {
        previewOne()
        authorizeEnrichment()
        action("跳过 好友甲")
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOff().assertIsNotEnabled()
        compose.runOnIdle { vm.setEnrichment(plan, true) }
        assertNull(screen.enrichmentConsent)
        click("确认导入")
        compose.onNodeWithText("已跳过全部好友").assertExists()
        assertNoEnrichment()
    }

    @Test fun enrichmentStartupFailureKeepsTheReceiptAndCannotResubmit() {
        every { fixture.enrichment.start(any()) } throws IllegalStateException()
        previewOne()
        authorizeEnrichment()
        val reviewed = plan
        click("确认导入")
        compose.onNodeWithText("已存本机").assertIsDisplayed()
        compose.onNodeWithText("资料补全未能启动").assertIsDisplayed()
        val receipt = requireNotNull(screen.receipt)
        compose.runOnIdle { vm.confirm(reviewed); vm.back() }
        assertSame(receipt, screen.receipt)
        assertEquals(QAuxvImportStage.Finished, screen.stage)
        assertFalse(screen.handlesBack)
        assertNull(screen.enrichmentProgress)
        coVerify(exactly = 1) { repository.commit(any()) }
        verify(exactly = 1) { fixture.enrichment.start(receipt) }
    }

    @Test fun pendingSaveBlocksBackAndDoubleSubmitThenLeavesOnlyTheReceipt() {
        val response = CompletableDeferred<QqImportCommitResult>()
        coEvery { repository.commit(any()) } coAnswers { response.await() }
        load()
        click("全选")
        click("预览导入（3）")
        val pending = plan
        authorizeEnrichment()
        click("确认导入")
        compose.onNodeWithText("正在核对并保存联系人").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").assertIsNotEnabled()
        assertNoEnrichment()
        compose.runOnIdle {
            vm.confirm(pending)
            back.backCompleted()
            assertEquals(QAuxvImportStage.Saving, screen.stage)
            response.complete(fixture.saved(pending))
        }
        compose.waitForIdle()
        compose.runOnIdle { vm.confirm(pending) }
        assertEquals(QqImportCounts(3, 2, 0, 1), screen.receipt?.counts)
        assertFalse(screen.handlesBack)
        assertNull(screen.draft)
        assertNull(screen.plan)
        assertNull(screen.enrichmentConsent)
        val receipt = requireNotNull(screen.receipt)
        compose.onNodeWithText("正在补全资料 0/2").assertIsDisplayed()
        fixture.progress.value = QqEnrichmentProgress(total = 2, processed = 1, failed = 1)
        compose.onNodeWithText("正在补全资料 1/2 · 失败 1 位").assertExists()
        fixture.progress.value = QqEnrichmentProgress(total = 2, processed = 2, updated = 1, failed = 1)
        compose.onNodeWithText("已补全 1 位 · 失败 1 位").assertIsDisplayed()
        compose.onNodeWithText("已存本机").assertIsDisplayed()
        assertSame(receipt, screen.receipt)
        assertEquals(0, fixture.progress.subscriptionCount.value)
        verify(exactly = 1) { fixture.enrichment.start(receipt) }
        coVerify(exactly = 1) { repository.commit(any()) }
    }

    @Test fun changedTargetsAndWriteFailureRequireNewReviewAndNeverCountAsSkipped() {
        coEvery { repository.commit(any()) } returns QqImportCommitResult.ReviewRequired andThenThrows IllegalStateException()
        previewOne()
        authorizeEnrichment()
        val old = plan
        click("确认导入")
        compose.onNodeWithText("联系人或归属已变化，请重新预览").assertExists()
        assertNull(screen.plan)
        click("预览导入（1）")
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOn()
        compose.runOnIdle { vm.confirm(old) }
        coVerify(exactly = 1) { repository.commit(any()) }
        click("确认导入")
        compose.onNodeWithText("保存失败，请重新预览后再试").assertExists()
        assertNull(screen.receipt)
        assertNull(screen.plan)
        assertEquals(setOf(10001L), draft.selectedUins)
        coVerify(exactly = 2) { repository.commit(any()) }
        assertNoEnrichment()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun collectionChoicesDistinguishDuplicateNamesAndCancelDoesNotApply() {
        val folders = listOf(CardCollection(1, "同学", "大学"), CardCollection(2, "同学", "高中"), CardCollection(3, "不设置"))
        coEvery { repository.options() } returns QqImportOptions(folders, emptyList())
        load()
        click("好友甲")
        click("名片夹与标签")
        compose.onNodeWithText("不设置 · 名片夹").assertExists()
        click("同学 · 大学")
        compose.onNodeWithContentDescription("关闭").performClick()
        compose.waitForIdle()
        assertTrue(draft.assignments.isEmpty())
        click("名片夹与标签")
        click("同学 · 高中")
        click("应用")
        assertEquals(2L, draft.assignments[null]?.collectionId)
        compose.onNodeWithText("同学 · 高中").assertExists()
    }

    @Test fun reselectSameFileKeepsAssignmentsAndLinksButRequiresFreshPreview() {
        load()
        click("全选")
        compose.runOnIdle { assign(null, QqImportAssignment(1L, setOf(5L))) }
        click("预览导入（3）")
        compose.runOnIdle {
            associate(0)
            vm.toggleSkip(plan, plan.rows[1])
        }
        authorizeEnrichment()
        val previous = draft
        val stale = plan
        compose.runOnIdle { vm.back(); vm.back() }
        fixture.batch = fixture.batch.copy(batchId = "read-again")
        click("重新选择文件")
        assertEquals(previous.copy(source = fixture.batch, revision = previous.revision + 1), draft)
        assertNull(screen.plan)
        click("预览导入（3）")
        assertEquals(81L, plan.rows.first().target?.contactId)
        assertEquals(QqImportSkipReason.USER, plan.rows[1].skipReason)
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOn()
        compose.runOnIdle { vm.confirm(stale) }
        coVerify(exactly = 0) { repository.commit(any()) }
        compose.runOnIdle { vm.toggleSkip(plan, plan.rows[1]) }
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOff()
        click("确认导入")
        compose.onNodeWithText("已存本机").assertExists()
        assertNoEnrichment()
    }

    @Test fun matchingFileNameCannotRestoreChoicesForDifferentContentOrUri() {
        previewOne()
        authorizeEnrichment()
        compose.runOnIdle { vm.back(); vm.back() }
        fixture.batch = fixture.batch.copy(batchId = "edited", entries = fixture.batch.entries.reversed())
        click("重新选择文件")
        assertTrue(draft.selectedUins.isEmpty())
        assertNull(screen.enrichmentConsent)
        click("好友甲")
        click("预览导入（1）")
        authorizeEnrichment()
        compose.runOnIdle {
            vm.back()
            vm.back()
            assertTrue(vm.requestFile("another"))
            vm.acceptFile("another", Uri.parse("content://other/friends.txt"))
        }
        compose.waitForIdle()
        assertTrue(draft.selectedUins.isEmpty())
        assertNull(screen.enrichmentConsent)
        coVerify(exactly = 0) { repository.commit(any()) }
        assertNoEnrichment()
    }

    @Test fun obsoletePreviewAndUnreadableReplacementPreserveCurrentChoicesWithoutAllowingSave() {
        load()
        click("好友甲")
        val stale = fixture.preview(draft)
        click("好友乙")
        val selected = draft
        coEvery { repository.preview(any()) } returns stale
        click("预览导入（2）")
        compose.onNodeWithText("预览已过期，请重新预览").assertExists()
        assertNull(screen.plan)
        coEvery { fixture.source.read(any()) } throws QqImportFileException(QqImportFileError.UNREADABLE)
        compose.runOnIdle {
            vm.confirm(stale)
            vm.back()
            fixture.pick(vm)
        }
        compose.onNodeWithText("无法读取文件，请重新选择").assertExists()
        click("继续选择好友")
        assertSame(selected, draft)
        coVerify(exactly = 0) { repository.commit(any()) }
    }

    @Test fun pickerRestoredWithoutItsDraftExplainsWhyTheFileMustBeSelectedAgain() {
        load()
        click("好友甲")
        compose.runOnIdle {
            vm.back()
            assertTrue(vm.requestFile("replacement"))
            recreate()
            vm.acceptFile("replacement", fixture.uri)
            assertEquals("上次的选择已失效，请重新选择文件", screen.notice)
            assertTrue(handle.keys().isEmpty())
            assertNull(screen.draft)
            fixture.pick(vm)
        }
        compose.waitForIdle()
        assertTrue(draft.selectedUins.isEmpty())
        coVerify(exactly = 0) { repository.commit(any()) }
    }

    @Test fun cancelledPickerLateReadAndChangedAccountCannotReviveWork() {
        val pending = CompletableDeferred<QqSourceBatch>()
        coEvery { fixture.source.read(any()) } coAnswers { pending.await() }
        mount()
        compose.runOnIdle {
            assertTrue(vm.requestFile("cancel"))
            vm.acceptFile("cancel", null)
            assertTrue(vm.requestFile("launch"))
            vm.acceptFile("cancel", fixture.uri)
            vm.acceptFile("launch", null, launchFailed = true)
            assertTrue(vm.requestFile("read"))
            vm.acceptFile("read", fixture.uri)
            assertEquals(QAuxvImportStage.Reading, screen.stage)
            vm.back()
            pending.complete(fixture.batch)
        }
        compose.waitForIdle()
        assertEquals(QAuxvImportUiState(), screen)
        compose.runOnIdle {
            assertTrue(vm.requestFile("cross"))
            fixture.active.value = AccountScope.local("other")
            vm.acceptFile("cross", fixture.uri)
        }
        assertEquals(QAuxvImportStage.Invalidated, screen.stage)
        assertTrue(handle.keys().isEmpty())
        coVerify(exactly = 1) { fixture.source.read(any()) }
        coVerify(exactly = 0) { repository.commit(any()) }
    }

    @Test fun recreationRestoresOnlyPendingRequestAndRejectsAnOldPlan() {
        mount()
        compose.runOnIdle {
            assertTrue(vm.requestFile("pending"))
            recreate()
            vm.acceptFile("other", fixture.uri)
            vm.acceptFile("pending", fixture.uri)
            vm.toggleGroup(draft)
            vm.preview(draft)
            val stale = plan
            recreate()
            vm.confirm(stale)
            vm.acceptFile("pending", fixture.uri)
            assertEquals(QAuxvImportUiState(), screen)
        }
        coVerify(exactly = 1) { fixture.source.read(any()) }
        coVerify(exactly = 0) { repository.commit(any()) }
    }

    @Test @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun emptyBadAndConflictingFilesExplainExclusionsWithoutScrollableEmptyList() {
        fixture.batch = fixture.batch.copy(entries = emptyList(), report = QqSourceReport(conflictingUins = 1))
        coEvery { fixture.source.read(any()) } throws QqImportFileException(QqImportFileError.INVALID_FORMAT) andThen fixture.batch
        mount(fontScale = 2f)
        click("选择文件")
        compose.onNodeWithText("无法识别好友文件，请检查格式后重新选择").assertExists()
        click("重新选择文件")
        compose.onNodeWithText("未找到好友\n已排除 1 个资料冲突的号码").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).assertDoesNotExist()
        coVerify(exactly = 0) { repository.preview(any()) }
    }

    @Test @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun largeTextAndLongNamesKeepLastFriendAndConfirmationReachable() {
        val name = "这是一位姓名很长需要完整显示的联系人"
        fixture.batch = fixture.batch.copy(entries = fixture.batch.entries.map { it.copy(displayName = name + it.displayName) })
        load(fontScale = 2f)
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(name + "好友乙"))
        click(name + "好友乙")
        click("预览导入（1）")
        val label = "关联已有联系人 ${name}好友乙"
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription(label))
        compose.onNodeWithContentDescription(label).assertIsDisplayed()
        compose.onNodeWithText("确认导入").assertIsDisplayed().performClick()
        compose.onNodeWithText("开始新一批导入").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w320dp-h360dp-mdpi")
    fun shortWindowWithLargeTextCanToggleEnrichmentAndConfirmInline() {
        mount(fontScale = 2f)
        compose.runOnIdle {
            fixture.pick(vm)
            vm.toggle(draft, 10001L)
            vm.preview(draft)
        }
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("好友甲"))
        compose.onNodeWithText("好友甲").assertIsDisplayed()
        list.performScrollToNode(hasText(ENRICHMENT_OPTION))
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsDisplayed().performClick()
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOn()
        compose.onNodeWithText("qlogo.cn", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("同意").assertDoesNotExist()
        assertNoEnrichment()
        val confirm = compose.onNodeWithText("确认导入")
        if (!confirm.isDisplayed()) list.performScrollToNode(hasText("确认导入"))
        confirm.assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(QAuxvImportStage.Finished, screen.stage)
        verify(exactly = 1) { fixture.enrichment.start(any()) }
    }

    private fun previewOne() {
        load()
        click("好友甲")
        click("预览导入（1）")
    }

    private fun authorizeEnrichment() {
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOff().performClick()
        compose.onNodeWithText(ENRICHMENT_OPTION).assertIsOn()
        assertTrue(handle.keys().isEmpty())
        assertNoEnrichment()
    }

    private fun assertNoEnrichment() {
        verify(exactly = 0) { fixture.enrichment.start(any()) }
        assertNull(screen.enrichmentProgress)
    }

    private fun recreate() {
        handle = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
        vm = fixture.create(handle)
        store.put("import", vm)
    }

    private fun associate(index: Int) {
        vm.linkPicker(plan, plan.rows[index])
        vm.link(screen.panel as QqTargetPanel, fixture.target)
    }

    private fun assign(key: String?, value: QqImportAssignment, bulk: Boolean = false) {
        vm.assignments(draft, key, bulk)
        val panel = screen.panel as QqAssignmentPanel
        vm.editAssignment(panel, panel.copy(value = value, keepCollection = false))
        vm.applyAssignment(screen.panel as QqAssignmentPanel)
    }

    private fun mount(fontScale: Float = 1f) {
        compose.setContent {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner,
                LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MiuixTheme {
                    QAuxvImportScreen(vm, onBack = { error("unexpected exit") }, onContact = { error("unexpected detail") }) {
                        fixture.pick(vm)
                    }
                }
            }
        }
    }

    private fun load(fontScale: Float = 1f) {
        mount(fontScale)
        click("选择文件")
        assertEquals(QAuxvImportStage.Selection, screen.stage)
    }

    private fun click(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    private fun action(description: String) {
        compose.onNodeWithContentDescription(description).performClick()
        compose.waitForIdle()
    }
}
