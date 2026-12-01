package top.mcxiafeng.badger.pages.social

import android.content.Context
import android.nfc.Tag
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.domain.PrepareNfcWriteUseCase
import top.mcxiafeng.badger.network.ShortLinkService
import top.mcxiafeng.badger.pages.social.NfcWriteViewModel.Phase
import top.mcxiafeng.badger.pages.social.NfcWriteViewModel.Processing
import top.mcxiafeng.badger.testutil.MainDispatcherRule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@OptIn(ExperimentalCoroutinesApi::class)
class NfcWriteViewModelTest {
    @get:Rule val dispatcherRule = MainDispatcherRule()

    private val account = AccountScope.local("test-nfc-write")
    private val accounts = mockk<AccountStore> { every { current() } returns account }
    private val writer = mockk<NfcTagWriter>()
    private val context = mockk<Context>()
    private val prepare = mockk<PrepareNfcWriteUseCase>()
    private val model = NfcWriteViewModel(context, account, accounts, prepare, writer)
    private val reader = FakeReader()
    private val uri = "https://example.test/qq"
    private val tag = mockk<Tag> { every { id } returns byteArrayOf(1, 2, 3) }
    private val target = NfcTagWriter.Target(listOf(1, 2, 3).map(Int::toByte))

    @After fun close() { model.leave(); model.viewModelScope.cancel() }

    @Test
    fun duplicateCallbacksDoNotRetryFailedWriteAndStaleCallbackCannotWriteNextRound() = runTest {
        val result = CompletableDeferred<NfcTagWriter.Result>()
        coEvery { writer.process(tag, uri, null, false, any()) } coAnswers { result.await() }
        enter()
        runCurrent()
        val first = reader.callbacks.single()
        first(tag)
        first(tag)
        runCurrent()
        assertThat(model.state.value.phase).isEqualTo(Phase.Working)
        assertThat(model.state.value.processing).isEqualTo(Processing.Inspecting)
        result.complete(NfcTagWriter.Result.Failure("标签为只读"))
        runCurrent()
        first(tag)
        assertThat(model.state.value.text).isEqualTo("标签为只读")
        runCurrent()
        coVerify(exactly = 1) { writer.process(any(), any(), any(), any(), any()) }

        model.start()
        model.start()
        runCurrent()
        assertThat(reader.callbacks).hasSize(2)
        first(tag)
        runCurrent()
        assertThat(model.state.value.phase).isEqualTo(Phase.Waiting)
        coVerify(exactly = 1) { writer.process(any(), any(), any(), any(), any()) }
    }

    @Test
    fun confirmationBindsTargetAndUnverifiedWriteOnlyAllowsReadBack() = runTest {
        coEvery { writer.process(tag, uri, null, false, any()) } returns NfcTagWriter.Result.Confirm(target)
        coEvery { writer.process(tag, uri, target, false, any()) } returns NfcTagWriter.Result.Verify(target)
        coEvery { writer.process(tag, uri, target, true, any()) } coAnswers {
            assertThat(model.state.value.processing).isEqualTo(Processing.Verifying)
            NfcTagWriter.Result.Verified
        }
        val writeTarget = NfcWriteViewModel.WriteTarget("qq", uri)
        model.openWriteTarget(writeTarget)
        enter()
        runCurrent()
        reader.callbacks.last()(tag)
        runCurrent()
        assertThat(model.state.value.phase).isEqualTo(Phase.Confirm)

        model.confirmOrVerify()
        model.confirmOrVerify()
        assertThat(reader.callbacks).hasSize(2)
        reader.callbacks.last()(tag)
        runCurrent()
        assertThat(model.state.value.phase).isEqualTo(Phase.Verify)
        model.start()
        assertThat(reader.callbacks).hasSize(2)

        model.closeWriteTarget(userRequested = true)
        assertThat(model.writeTarget.value).isEqualTo(writeTarget.copy(visible = false))
        model.leave()
        model.openWriteTarget(NfcWriteViewModel.WriteTarget("other", "https://example.test/other"))
        model.resumeWriteTarget()
        assertThat(model.writeTarget.value).isEqualTo(writeTarget)
        model.enter(reader, uri, useShortLink = false) { false }
        assertThat(model.state.value.phase).isEqualTo(Phase.Verify)
        assertThat(model.state.value.url).isEqualTo(uri)
        model.confirmOrVerify()
        reader.callbacks.last()(tag)
        runCurrent()
        assertThat(model.state.value.phase).isEqualTo(Phase.Done)
        assertThat(reader.verifiedStops).isEqualTo(1)
        coVerify(exactly = 1) { writer.process(tag, uri, target, false, any()) }
        coVerify(exactly = 1) { writer.process(tag, uri, target, true, any()) }
    }

    @Test
    fun writingProgressStartsOnlyAfterAuthorization() = runTest {
        val writeResult = CompletableDeferred<NfcTagWriter.Result>()
        coEvery { writer.process(tag, uri, null, false, any()) } coAnswers {
            assertThat(model.state.value.processing).isEqualTo(Processing.Inspecting)
            val authorize = arg<suspend () -> Boolean>(4)
            assertThat(authorize()).isTrue()
            writeResult.await()
        }
        enter()
        reader.callbacks.single()(tag)
        runCurrent()
        assertThat(model.state.value.processing).isEqualTo(Processing.Writing)
        assertThat(model.state.value.phase).isEqualTo(Phase.Working)
        writeResult.complete(NfcTagWriter.Result.Verified)
        runCurrent()
        assertThat(model.state.value.phase).isEqualTo(Phase.Done)
        assertThat(model.state.value.processing).isNull()
        val immediateStops = reader.immediateStops
        model.closeWriteTarget(userRequested = true)
        model.leave()
        assertThat(reader.verifiedStops).isEqualTo(1)
        assertThat(reader.immediateStops).isEqualTo(immediateStops)
    }

    @Test
    fun backDuringIssuedWriteReturnsToCardAndKeepsOriginalTagVerification() = runTest {
        val writeResult = CompletableDeferred<NfcTagWriter.Result>()
        coEvery { writer.process(tag, uri, null, false, any()) } coAnswers {
            assertThat(arg<suspend () -> Boolean>(4)()).isTrue()
            writeResult.await()
        }
        val writeTarget = NfcWriteViewModel.WriteTarget("qq", uri)
        model.openWriteTarget(writeTarget)
        enter()
        reader.callbacks.single()(tag)
        runCurrent()
        assertThat(model.state.value.processing).isEqualTo(Processing.Writing)
        model.closeWriteTarget(userRequested = true)
        assertThat(model.writeTarget.value).isEqualTo(writeTarget.copy(visible = false))
        assertThat(model.state.value.phase).isEqualTo(Phase.Verify)
        assertThat(model.state.value.url).isEqualTo(uri)
    }

    @Test
    fun leavingRevokesWritePermissionBeforeHardwareWriteCanStart() = runTest {
        var permission: (suspend () -> Boolean)? = null
        val pending = CompletableDeferred<NfcTagWriter.Result>()
        coEvery { writer.process(tag, uri, null, false, any()) } coAnswers {
            permission = arg(4)
            pending.await()
        }
        enter()
        runCurrent()
        val callback = reader.callbacks.single()
        callback(tag)
        runCurrent()
        assertThat(model.state.value.phase).isEqualTo(Phase.Working)

        model.leave()
        assertThat(checkNotNull(permission).invoke()).isFalse()
        callback(tag)
        runCurrent()
        assertThat(model.state.value.phase).isEqualTo(Phase.Idle)
        coVerify(exactly = 1) { writer.process(any(), any(), any(), any(), any()) }
    }

    @Test
    fun existingShortUrlStillUpdatesItsDestinationAfterTagDiscovery() = runTest {
        val short = "https://example.test/s"
        mockkObject(ShortLinkService)
        try {
            every { ShortLinkService.isEnabled(context) } returns true
            every { ShortLinkService.getShortUrl(context) } returns short
            every { ShortLinkService.isConfigured(context) } returns true
            coEvery { prepare(context, uri, any()) } returns short
            coEvery { writer.process(tag, short, null, false, any()) } returns NfcTagWriter.Result.AlreadyMatches
            model.enter(reader, uri, useShortLink = true) { true }
            model.start()
            runCurrent()
            coVerify(exactly = 0) { prepare(any(), any(), any()) }
            reader.callbacks.last()(tag)
            runCurrent()
            coVerify(exactly = 1) { prepare(context, uri, any()) }
            assertThat(model.state.value.phase).isEqualTo(Phase.Done)
        } finally {
            unmockkObject(ShortLinkService)
        }
    }

    @Test
    fun backingOutOfPendingRedirectUpdateKeepsTheUncertainResultVisible() = runTest {
        val short = "https://example.test/s"
        val remote = CompletableDeferred<String?>()
        mockkObject(ShortLinkService)
        try {
            every { ShortLinkService.isEnabled(context) } returns true
            every { ShortLinkService.getShortUrl(context) } returns short
            every { ShortLinkService.isConfigured(context) } returns true
            coEvery { prepare(context, uri, any()) } coAnswers { remote.await() }
            coEvery { writer.process(tag, short, null, false, any()) } returns NfcTagWriter.Result.AlreadyMatches
            model.enter(reader, uri, useShortLink = true) { true }
            model.start()
            reader.callbacks.last()(tag)
            runCurrent()
            assertThat(model.requestBack()).isFalse()
            assertThat(model.state.value.phase).isEqualTo(Phase.ShortLinkUnknown)
        } finally {
            unmockkObject(ShortLinkService)
        }
    }

    @Test
    fun reopeningTheSameCardStartsAFreshSession() = runTest {
        enter()
        runCurrent()
        val oldCallback = reader.callbacks.single()
        assertThat(model.requestBack()).isTrue()
        model.resetForNewSession()
        enter()
        runCurrent()
        oldCallback(tag)
        runCurrent()

        assertThat(reader.callbacks).hasSize(2)
        assertThat(model.state.value.phase).isEqualTo(Phase.Waiting)
        coVerify(exactly = 0) { writer.process(any(), any(), any(), any(), any()) }
    }

    private fun enter() = model.enter(reader, uri, useShortLink = false) { true }

    private class FakeReader : NfcWriteReader {
        override val supported = true
        override val enabled = true
        val callbacks = mutableListOf<(Tag) -> Unit>()
        var verifiedStops = 0
        var immediateStops = 0
        override fun start(onTag: (Tag) -> Unit) = callbacks.add(onTag)
        override fun stop(verified: Boolean) {
            if (verified) verifiedStops++ else immediateStops++
        }
    }
}
