package top.mcxiafeng.badger.pages.setupguide

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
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
import top.mcxiafeng.badger.data.repository.AddPlatformsResult
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.domain.ParsePlatformInputUseCase
import top.mcxiafeng.badger.domain.ResolvePlatformEntryUseCase
import top.mcxiafeng.badger.network.ContactNetworkResolver
import top.mcxiafeng.badger.network.ContactType
import top.mcxiafeng.badger.network.NetworkResolveResult
import top.mcxiafeng.badger.pages.person.contact.AddPlatformViewModel
import top.mcxiafeng.badger.testutil.MainDispatcherRule
import top.mcxiafeng.badger.utils.PinyinUtils

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SetupGuideEnrichmentTest {
    @get:Rule val dispatcher = MainDispatcherRule()
    private val repository = mockk<ContactRepository>()
    private val assets = mockk<SetupGuideAssets>()
    private val me = MutableStateFlow<Contact?>(Contact(id = MY_CONTACT_ID, name = "用户"))
    private val platforms = MutableStateFlow<List<ContactPlatform>>(emptyList())
    private val resolver = ResolvePlatformEntryUseCase()
    private lateinit var vm: SetupGuideViewModel

    @Before
    fun setup() {
        mockkObject(ContactNetworkResolver, PinyinUtils)
        every { PinyinUtils.getContactPinyinInitial(any()) } returns "G"
        every { repository.observeContactById(MY_CONTACT_ID) } returns me
        every { repository.observeContactPlatforms(MY_CONTACT_ID) } returns platforms
        coEvery { repository.getContactById(MY_CONTACT_ID) } returns me.value
        coEvery { repository.getContactPlatformKeys(MY_CONTACT_ID) } returns emptySet()
        coEvery { repository.updateContactIdentity(any(), any(), any(), any()) } returns Unit
        coEvery { assets.loadAvatar(any(), any()) } returns null
        every { assets.complete() } returns Unit
        coEvery { ContactNetworkResolver.getResultInfo(any(), any(), any()) } returns result("Octocat", "")
        coEvery { repository.enrichContactPlatform(any(), any(), any(), any()) } coAnswers {
            val key = secondArg<String>()
            val entry = arg<PlatformEntry>(3)
            platforms.value = platforms.value.map {
                if (it.platformKey == key) it.copy(displayName = entry.displayName, avatarUrl = entry.avatarUrl) else it
            }
            platforms.value.firstOrNull { it.platformKey == key }
        }
        vm = SetupGuideViewModel(repository, assets, SavedStateHandle(), resolver)
    }

    @After
    fun teardown() { unmockkObject(ContactNetworkResolver, PinyinUtils) }

    @Test
    fun actualPlainAccountInputIsSavedThenEnrichedBeforeFinalConfirmation() = runTest {
        coEvery { repository.addContactPlatforms(MY_CONTACT_ID, any()) } coAnswers {
            platforms.value = secondArg<Map<String, PlatformEntry>>().entries.mapIndexed { index, (key, entry) ->
                ContactPlatform(id = index + 1L, contactId = MY_CONTACT_ID, platformKey = key,
                    value = entry.value, jumpLink = entry.jumpLink, originalLink = entry.originalLink,
                    displayName = entry.displayName, avatarUrl = entry.avatarUrl)
            }
            AddPlatformsResult.Saved
        }
        val add = AddPlatformViewModel(repository, ParsePlatformInputUseCase(), SavedStateHandle(), resolver)
        add.load(MY_CONTACT_ID)
        advanceUntilIdle()
        add.updateInput("GitHub:octocat")
        add.save()
        advanceUntilIdle()
        assertThat(add.uiState.value.isSaved).isTrue()
        assertThat(platforms.value.single().displayName).isNull()
        vm.next()
        vm.next()
        val loaded = vm.uiState.first { it.profileStatus == SetupProfileStatus.Available && it.suggestedName == "Octocat" }
        assertThat(loaded.platforms.single().entry.value).isEqualTo("octocat")
        coVerify(exactly = 1) { ContactNetworkResolver.getResultInfo("https://github.com/octocat", any(), ContactType.GitHub) }
        vm.next()
        advanceUntilIdle()
        coVerify { repository.updateContactIdentity(MY_CONTACT_ID, "Octocat", null, null) }
    }

    @Test
    fun unavailableMetadataDoesNotRefetchOnReentryAndAllowsManualConfirmation() = runTest {
        coEvery { ContactNetworkResolver.getResultInfo(any(), any(), any()) } returns result("", "")
        platforms.value = listOf(platform())
        advanceUntilIdle()
        vm.next()
        vm.next()
        vm.uiState.first { it.profileStatus == SetupProfileStatus.Unavailable }
        vm.back()
        vm.next()
        advanceUntilIdle()
        assertThat(vm.uiState.value.canContinue).isTrue()
        coVerify(exactly = 1) { ContactNetworkResolver.getResultInfo(any(), any(), any()) }
        vm.updateName("Manual")
        vm.next()
        advanceUntilIdle()
        assertThat(vm.uiState.value.isCompleted).isTrue()
        coVerify { repository.updateContactIdentity(MY_CONTACT_ID, "Manual", null, null) }
    }

    @Test
    fun manualNameWinsOverDelayedEnrichment() = runTest {
        val gate = CompletableDeferred<NetworkResolveResult?>()
        coEvery { ContactNetworkResolver.getResultInfo(any(), any(), any()) } coAnswers { gate.await() }
        platforms.value = listOf(platform())
        advanceUntilIdle()
        vm.next()
        vm.next()
        vm.uiState.first { it.profileStatus == SetupProfileStatus.Fetching }
        vm.updateName("Manual")
        gate.complete(result("Octocat", ""))
        vm.uiState.first { it.profileStatus == SetupProfileStatus.Available }
        vm.next()
        advanceUntilIdle()
        coVerify { repository.updateContactIdentity(MY_CONTACT_ID, "Manual", null, null) }
    }

    @Test
    fun removedAccountNeverReceivesLateMetadata() = runTest {
        val gate = CompletableDeferred<NetworkResolveResult?>()
        val started = CompletableDeferred<Unit>()
        coEvery { ContactNetworkResolver.getResultInfo(any(), any(), any()) } coAnswers {
            started.complete(Unit)
            withContext(NonCancellable) { gate.await() }
        }
        platforms.value = listOf(platform())
        advanceUntilIdle()
        vm.next()
        vm.next()
        started.await()
        platforms.value = emptyList()
        advanceUntilIdle()
        gate.complete(result("Octocat", ""))
        advanceUntilIdle()
        assertThat(vm.uiState.value.platforms).isEmpty()
        assertThat(vm.uiState.value.suggestedName).isNull()
        coVerify(exactly = 0) { repository.enrichContactPlatform(any(), any(), any(), any()) }
    }

    @Test
    fun finishWhileFetchingFreezesIdentityAndCancelsLateResult() = runTest {
        val gate = CompletableDeferred<NetworkResolveResult?>()
        coEvery { ContactNetworkResolver.getResultInfo(any(), any(), any()) } coAnswers { gate.await() }
        platforms.value = listOf(platform())
        advanceUntilIdle()
        vm.next()
        vm.next()
        vm.uiState.first { it.profileStatus == SetupProfileStatus.Fetching }
        vm.next()
        advanceUntilIdle()
        assertThat(vm.uiState.value.isCompleted).isTrue()
        gate.complete(result("Late", ""))
        advanceUntilIdle()
        coVerify(exactly = 0) { repository.enrichContactPlatform(any(), any(), any(), any()) }
        coVerify(exactly = 1) { repository.updateContactIdentity(MY_CONTACT_ID, null, null, null) }
    }

    @Test
    fun resolverPreservesExplicitPlatformNicknameAndRejectsConflictingAccount() = runTest {
        val entry = PlatformEntry(value = "octocat", jumpLink = "https://github.com/octocat", displayName = "Manual")
        coEvery { ContactNetworkResolver.getResultInfo(any(), any(), any()) } returns result("Remote", "https://example.com/avatar.png")
        val resolved = resolver("github", entry)
        assertThat(resolved?.displayName).isEqualTo("Manual")
        assertThat(resolved?.avatarUrl).isEqualTo("https://example.com/avatar.png")
        coEvery { ContactNetworkResolver.getResultInfo(any(), any(), any()) } returns result("Other", "").copy(
            contactMap = mutableMapOf("github" to "other"))
        assertThat(resolver("github", entry)).isNull()
    }

    @Test
    fun avatarOnlyResultIsKeptAndUnsupportedFirstPlatformDoesNotBorrowFromSecond() = runTest {
        coEvery { ContactNetworkResolver.getResultInfo(any(), any(), any()) } returns result("", "https://example.com/avatar.png")
        val resolved = resolver("github", PlatformEntry(value = "octocat", jumpLink = "https://github.com/octocat"))
        assertThat(resolved?.displayName).isNull()
        assertThat(resolved?.avatarUrl).isNotNull()
        platforms.value = listOf(platform().copy(platformKey = "wechat", jumpLink = "", value = "wechat_account"),
            platform().copy(id = 2, displayName = "Second"))
        advanceUntilIdle()
        vm.next()
        vm.next()
        advanceUntilIdle()
        assertThat(vm.uiState.value.profileStatus).isEqualTo(SetupProfileStatus.Unsupported)
        assertThat(vm.uiState.value.suggestedName).isNull()
        coVerify(exactly = 0) { repository.enrichContactPlatform(any(), any(), any(), any()) }
    }

    @Test
    fun mergedRowUpdatesSuggestionBeforeObserverEmits() = runTest {
        platforms.value = listOf(platform())
        coEvery { repository.enrichContactPlatform(any(), any(), any(), any()) } returns
            platform().copy(displayName = "Octocat")
        advanceUntilIdle()
        vm.next()
        vm.next()
        val state = vm.uiState.first { it.profileStatus == SetupProfileStatus.Available }
        assertThat(platforms.value.single().displayName).isNull()
        assertThat(state.suggestedName).isEqualTo("Octocat")
        vm.next()
        advanceUntilIdle()
        coVerify { repository.updateContactIdentity(MY_CONTACT_ID, "Octocat", null, null) }
    }

    @Test
    fun skippingWhileAvatarLoadsDoesNotStartAnotherDownloadOrWaitForIt() = runTest {
        val gate = CompletableDeferred<Bitmap?>()
        coEvery { assets.loadAvatar(null, "https://example.com/avatar.png") } coAnswers { gate.await() }
        platforms.value = listOf(platform().copy(displayName = "Octocat", avatarUrl = "https://example.com/avatar.png"))
        advanceUntilIdle()
        vm.next()
        vm.next()
        assertThat(vm.uiState.value.isLoadingAvatar).isTrue()
        vm.next()
        advanceUntilIdle()
        assertThat(vm.uiState.value.isCompleted).isTrue()
        coVerify(exactly = 1) { assets.loadAvatar(null, "https://example.com/avatar.png") }
        coVerify { repository.updateContactIdentity(MY_CONTACT_ID, "Octocat", null, "https://example.com/avatar.png") }
        gate.complete(null)
        advanceUntilIdle()
    }

    private fun platform() = ContactPlatform(id = 1, contactId = MY_CONTACT_ID, platformKey = "github",
        value = "octocat", jumpLink = "https://github.com/octocat")

    private fun result(name: String, avatar: String) = NetworkResolveResult(name, "", avatar,
        mutableMapOf("github" to "octocat"), ContactType.GitHub)
}
