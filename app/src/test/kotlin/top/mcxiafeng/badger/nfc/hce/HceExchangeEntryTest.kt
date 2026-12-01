package top.mcxiafeng.badger.nfc.hce

import android.content.Context
import android.nfc.Tag
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.pages.social.HceViewModel
import top.mcxiafeng.badger.testutil.MainDispatcherRule
import top.mcxiafeng.badger.utils.EncryptedPrefs
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@OptIn(ExperimentalCoroutinesApi::class)
class HceExchangeEntryTest {
    @get:Rule val dispatcher = MainDispatcherRule()

    @Test
    fun foregroundReceptionUsesLiveConsentAndRejectsDuplicateOrStaleTags() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = AccountScope.local(UUID.randomUUID().toString())
        val accounts = mockk<AccountStore> { every { current() } returns scope }
        val tag = mockk<Tag>()
        var onHome = true
        val window = HomeNfcReception.open(scope.key, isActive = { onHome })
        mockkObject(EncryptedPrefs, HceReader)
        val store = context.getSharedPreferences("hce-entry-${scope.key}", Context.MODE_PRIVATE)
        every { EncryptedPrefs.open(any(), HcePrefs.ENCRYPTED_PREFS_NAME) } returns store
        val delivery = CompletableDeferred<HceExchangeResult>()
        coEvery { HceReader.receiveShare(context, scope, tag, null, window, any(), any()) } coAnswers { delivery.await() }
        val viewModel = HceViewModel(context, scope, accounts, mockk())
        try {
            val url = "https://example.com/current"
            assertThat(viewModel.receiveShare(tag, window, url, "本人名片", null) { true }).isTrue()
            assertThat(viewModel.receiveShare(tag, window, url, "本人名片", null) { true }).isFalse()
            runCurrent()
            assertThat(viewModel.uiState.value.receiving).isTrue()
            delivery.complete(HceExchangeResult.ReceivedOnly(BadgerExchangePayload("对方名片", null, url)))
            runCurrent()
            assertThat(viewModel.uiState.value.message).isEqualTo("已收到名片")
            assertThat(viewModel.uiState.value.receiving).isFalse()
            onHome = false
            assertThat(viewModel.receiveShare(tag, window, url, "本人名片", null) { true }).isFalse()
            coVerify(exactly = 1) { HceReader.receiveShare(context, scope, tag, null, window, any(), any()) }
        } finally {
            viewModel.viewModelScope.cancel()
            HomeNfcReception.close(window)
            unmockkObject(HceReader, EncryptedPrefs)
        }
    }
}
