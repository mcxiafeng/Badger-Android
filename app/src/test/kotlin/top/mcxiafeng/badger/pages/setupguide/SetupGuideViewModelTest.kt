package top.mcxiafeng.badger.pages.setupguide

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import top.mcxiafeng.badger.domain.ResolvePlatformEntryUseCase
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.first
import top.mcxiafeng.badger.network.adapter.PlatformAdapter
import top.mcxiafeng.badger.network.adapter.PlatformAdapterRegistry
import top.mcxiafeng.badger.network.adapter.PlatformResolveResult
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.MY_CONTACT_ID
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.testutil.MainDispatcherRule
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SetupGuideViewModelTest {
    @get:Rule val dispatcher = MainDispatcherRule()
    private val repository = mockk<ContactRepository>()
    private val assets = mockk<SetupGuideAssets>()
    private val resolver = mockk<ResolvePlatformEntryUseCase>()
    private val me = MutableStateFlow<Contact?>(Contact(id = MY_CONTACT_ID, name = "用户"))
    private val platforms = MutableStateFlow<List<ContactPlatform>>(emptyList())
    private val handle = SavedStateHandle()
    private lateinit var vm: SetupGuideViewModel

    @Before
    fun setup() {
        every { repository.observeContactById(MY_CONTACT_ID) } returns me
        every { repository.observeContactPlatforms(MY_CONTACT_ID) } returns platforms
        coEvery { repository.updateContactIdentity(any(), any(), any(), any()) } returns Unit
        coEvery { assets.loadAvatar(any(), any()) } returns null
        coEvery { assets.saveAvatar(any()) } returns "manual.webp"
        every { assets.complete() } returns Unit
        every { resolver.canFetchProfile(any()) } returns false
        vm = SetupGuideViewModel(repository, assets, handle, resolver)
    }

    @Test
    fun firstPlatformSuppliesPlaceholderAndConfirmedIdentityWithoutTyping() = runTest {
        platforms.value = listOf(platform(1, "github", "First"), platform(2, "telegram", "Second"))
        advanceUntilIdle()
        vm.next()
        vm.next()
        assertThat(vm.uiState.value.nameInput).isNull()
        assertThat(vm.uiState.value.suggestedName).isEqualTo("First")
        vm.next()
        advanceUntilIdle()
        coVerify { repository.updateContactIdentity(MY_CONTACT_ID, "First", null, null) }
        assertThat(vm.uiState.value.isCompleted).isTrue()
        verify(exactly = 1) { assets.complete() }
    }

    @Test
    fun missingFirstPlatformInfoDoesNotBorrowFromLaterPlatform() = runTest {
        platforms.value = listOf(platform(1, "wechat", null),
            platform(2, "github", "Second").copy(avatarUrl = "https://example.com/second.png"))
        advanceUntilIdle()
        assertThat(vm.uiState.value.suggestedName).isNull()
        assertThat(vm.uiState.value.avatarUrl).isNull()
        vm.next()
        vm.next()
        vm.next()
        advanceUntilIdle()
        coVerify { repository.updateContactIdentity(MY_CONTACT_ID, null, null, null) }
        assertThat(vm.uiState.value.isCompleted).isTrue()
    }

    @Test
    fun firstPlatformRemainsSourceAfterEditingReordersDatabaseRows() = runTest {
        platforms.value = listOf(platform(1, "github", "First"), platform(2, "telegram", "Second"))
        advanceUntilIdle()
        platforms.value = listOf(platform(2, "telegram", "Second"), platform(9, "github", "Updated"))
        advanceUntilIdle()
        assertThat(vm.uiState.value.suggestedName).isEqualTo("Updated")
        assertThat(vm.uiState.value.platforms.first().key).isEqualTo("github")
    }

    @Test
    fun manualNameAndDeliberateClearSurvivePlatformUpdatesBackAndRestoration() = runTest {
        platforms.value = listOf(platform(1, "github", "First"))
        advanceUntilIdle()
        vm.next()
        vm.next()
        vm.updateName("Manual")
        vm.back()
        platforms.value = listOf(platform(1, "github", "Changed"))
        advanceUntilIdle()
        vm.next()
        assertThat(vm.uiState.value.effectiveName).isEqualTo("Manual")
        vm.updateName("")
        val restored = SetupGuideViewModel(repository, assets,
            SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) }), resolver)
        advanceUntilIdle()
        assertThat(restored.uiState.value.step).isEqualTo(SetupStep.Profile)
        assertThat(restored.uiState.value.nameInput).isEmpty()
        assertThat(restored.uiState.value.effectiveName).isNull()
        restored.next()
        advanceUntilIdle()
        coVerify { repository.updateContactIdentity(MY_CONTACT_ID, "用户", null, null) }
    }

    @Test
    fun existingIdentityTakesPriorityOverPlatformSuggestions() = runTest {
        me.value = Contact(id = MY_CONTACT_ID, name = "Existing", avatarPath = "existing.webp")
        platforms.value = listOf(platform(1, "github", "First").copy(avatarUrl = "https://example.com/a.png"))
        advanceUntilIdle()
        assertThat(vm.uiState.value.effectiveName).isEqualTo("Existing")
        assertThat(vm.uiState.value.avatarPath).isEqualTo("existing.webp")
        assertThat(vm.uiState.value.avatarUrl).isNull()
    }

    @Test
    fun manualAvatarWinsOverDelayedPlatformImage() = runTest {
        val oldImage = CompletableDeferred<Bitmap?>()
        val manual = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        coEvery { assets.loadAvatar(null, "https://example.com/first.png") } coAnswers { oldImage.await() }
        coEvery { assets.loadAvatar("manual.webp", null) } returns manual
        platforms.value = listOf(platform(1, "github", "First").copy(avatarUrl = "https://example.com/first.png"))
        runCurrent()
        vm.saveAvatar(manual)
        runCurrent()
        oldImage.complete(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888))
        advanceUntilIdle()
        assertThat(vm.uiState.value.avatarPath).isEqualTo("manual.webp")
        assertThat(vm.uiState.value.avatarUrl).isNull()
        assertThat(vm.uiState.value.avatarBitmap).isSameInstanceAs(manual)
    }

    @Test
    fun downloadedPlatformAvatarIsPersistedWithTheName() = runTest {
        val image = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        coEvery { assets.loadAvatar(null, any()) } returns image
        platforms.value = listOf(platform(1, "github", "First").copy(avatarUrl = "https://example.com/a.png"))
        advanceUntilIdle()
        vm.next()
        vm.next()
        vm.next()
        advanceUntilIdle()
        coVerify { assets.saveAvatar(image) }
        coVerify { repository.updateContactIdentity(MY_CONTACT_ID, "First", "manual.webp", "https://example.com/a.png") }
    }

    @Test
    fun failedSaveKeepsDraftAndOnlySuccessfulRetryMarksCompletion() = runTest {
        advanceUntilIdle()
        vm.next()
        vm.next()
        vm.updateName("Manual")
        coEvery { repository.updateContactIdentity(any(), any(), any(), any()) } throws IOException("disk")
        vm.next()
        advanceUntilIdle()
        assertThat(vm.uiState.value.error).contains("保存失败")
        assertThat(vm.uiState.value.nameInput).isEqualTo("Manual")
        assertThat(vm.uiState.value.isCompleted).isFalse()
        verify(exactly = 0) { assets.complete() }
        coEvery { repository.updateContactIdentity(any(), any(), any(), any()) } returns Unit
        vm.next()
        advanceUntilIdle()
        assertThat(vm.uiState.value.isCompleted).isTrue()
        verify(exactly = 1) { assets.complete() }
    }

    @Test
    fun duplicateSubmitAndBackWaitForSaveAndCompletedFlowCannotSubmitAgain() = runTest {
        val gate = CompletableDeferred<Unit>()
        coEvery { repository.updateContactIdentity(any(), any(), any(), any()) } coAnswers { gate.await() }
        advanceUntilIdle()
        vm.next()
        vm.next()
        vm.next()
        runCurrent()
        vm.next()
        vm.back()
        assertThat(vm.uiState.value.step).isEqualTo(SetupStep.Profile)
        assertThat(vm.uiState.value.isCompleted).isFalse()
        gate.complete(Unit)
        advanceUntilIdle()
        vm.next()
        coVerify(exactly = 1) { repository.updateContactIdentity(any(), any(), any(), any()) }
        verify(exactly = 1) { assets.complete() }
    }

    @Test
    fun failedPlatformEditCanRetryTheSameDraft() = runTest {
        platforms.value = listOf(platform(1, "custom", "Original"))
        advanceUntilIdle()
        vm.editPlatform(vm.uiState.value.platforms.first())
        val edited = PlatformEntry(value = "new", displayName = "New", jumpLink = "")
        coEvery { repository.updateContactPlatform(any(), any(), any()) } throws IOException("disk")
        vm.savePlatform("custom", edited)
        advanceUntilIdle()
        assertThat(vm.uiState.value.failedPlatform?.entry).isEqualTo(edited)
        coEvery { repository.updateContactPlatform(any(), any(), any()) } returns Unit
        vm.retry()
        advanceUntilIdle()
        assertThat(vm.uiState.value.failedPlatform).isNull()
        assertThat(vm.uiState.value.error).isNull()
        coVerify(exactly = 2) { repository.updateContactPlatform(MY_CONTACT_ID, "custom", edited) }
    }

    @Test
    fun retryOfResolvedPlatformKeepsManualNicknameAndDoesNotFetchAgain() = runTest {
        mockkObject(PlatformAdapterRegistry)
        try {
            val adapter = mockk<PlatformAdapter>()
            every { PlatformAdapterRegistry.getAdapter(any()) } returns adapter
            every { adapter.canSync } returns true
            coEvery { adapter.resolve(any()) } returns PlatformResolveResult("Remote", null, null, emptyMap())
            platforms.value = listOf(platform(1, "github", "Original"))
            advanceUntilIdle()
            vm.editPlatform(vm.uiState.value.platforms.first())
            val edited = PlatformEntry(value = "account", displayName = "Manual", jumpLink = "")
            coEvery { repository.updateContactPlatform(any(), any(), any()) } throws IOException("disk")
            vm.savePlatform("github", edited)
            vm.uiState.first { it.failedPlatform != null && !it.isSyncing }
            coEvery { repository.updateContactPlatform(any(), any(), any()) } returns Unit
            vm.retry()
            advanceUntilIdle()
            coVerify(exactly = 1) { adapter.resolve(any()) }
            coVerify(exactly = 2) { repository.updateContactPlatform(MY_CONTACT_ID, "github",
                match { it.displayName == "Manual" }) }
        } finally {
            unmockkObject(PlatformAdapterRegistry)
        }
    }

    @Test
    fun clearingExistingNicknameResetsItInsteadOfKeepingOldValue() = runTest {
        me.value = Contact(id = MY_CONTACT_ID, name = "Existing")
        advanceUntilIdle()
        vm.next()
        vm.next()
        vm.updateName("")
        vm.next()
        advanceUntilIdle()
        coVerify { repository.updateContactIdentity(MY_CONTACT_ID, "用户", null, null) }
        assertThat(vm.uiState.value.isCompleted).isTrue()
    }

    private fun platform(id: Long, key: String, name: String?) = ContactPlatform(
        id = id, contactId = MY_CONTACT_ID, platformKey = key, value = "account", displayName = name,
    )
}
