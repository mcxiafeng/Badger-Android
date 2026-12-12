package top.mcxiafeng.badger.domain

import android.app.Application
import android.content.Context
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.ai.AiTagGenerator
import top.mcxiafeng.badger.ai.AiTagGenerator.AuthorizationTarget
import top.mcxiafeng.badger.ai.AiTagGenerator.TagCandidate
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactField
import top.mcxiafeng.badger.data.ContactFieldValue
import top.mcxiafeng.badger.data.ContactTagCrossRef
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.repository.AddPlatformsResult
import top.mcxiafeng.badger.data.repository.ContactCompletionStore
import top.mcxiafeng.badger.data.repository.ContactRepositoryImpl
import top.mcxiafeng.badger.data.repository.ProfileUpdate
import top.mcxiafeng.badger.data.repository.TagRepositoryImpl
import top.mcxiafeng.badger.data.repository.isProfileBlocked
import top.mcxiafeng.badger.data.repository.tagBlockKey
import top.mcxiafeng.badger.network.ContactType
import top.mcxiafeng.badger.network.NetworkResolveResult
import top.mcxiafeng.badger.testutil.InMemoryDatabaseRule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ContactProfileCompletionTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    @get:Rule val memory = InMemoryDatabaseRule(context)
    private val db get() = memory.db
    private val store get() = ContactCompletionStore(db)
    private val accounts = AccountStore(context)
    private val local = accounts.switchToLocal()
    private val sessions = ProfileCompletionSessions(accounts, context)
    private val resolver = mockk<ResolvePlatformEntryUseCase>()
    private val tags = mockk<AiTagGenerator>()
    private val grant = AuthorizationTarget("https://example.invalid", "mock", "first")
    private lateinit var completion: ContactProfileCompletion
    private lateinit var contacts: ContactRepositoryImpl
    private val qq = PlatformEntry(value = "7200001", originalLink = "https://example.invalid/private")
    private val git = PlatformEntry(value = "sample-account")

    @Before
    fun setup() {
        context.getSharedPreferences("contact_completion", Context.MODE_PRIVATE).edit().clear().commit()
        coEvery { tags.authorizationTarget() } returns null
        completion = ContactProfileCompletion(sessions, local, store, resolver, tags)
        contacts = ContactRepositoryImpl(db, completion)
    }

    @After
    fun closeSession() {
        accounts.activateRemote("test", "synthetic", "epoch", "user", "https://example.invalid")
        accounts.switchToLocal()
    }

    private suspend fun add(name: String = "保留姓名", bio: String? = null) =
        db.contactDao().insertContact(Contact(name = name, bio = bio))

    private suspend fun person(id: Long) = checkNotNull(db.contactDao().getContactById(id))
    private suspend fun platform(id: Long) = db.contactPlatformDao().getPlatformsByContact(id).single()
    private suspend fun waitPlatform(id: Long) = withTimeout(TIMEOUT) {
        db.contactPlatformDao().observePlatformsByContact(id).first { !it.singleOrNull()?.displayName.isNullOrBlank() }.single()
    }

    @Test fun firstChoiceDefersOnlySavedAccountsAndPreservesPersonalData() = runBlocking<Unit> {
        val id = add()
        coEvery { resolver.resolveProfile("qq", PlatformEntry(value = qq.value)) } returns ResolvedPlatformProfile(
            PlatformEntry(value = qq.value, displayName = "在线昵称", avatarUrl = "https://q2.qlogo.cn/image"), "我是签名，不作为介绍")
        assertThat(contacts.addContactPlatforms(id, mapOf("qq" to qq))).isEqualTo(AddPlatformsResult.Saved)
        assertThat(completion.session.prompt.value).isTrue()
        coVerify(exactly = 0) { resolver.resolveProfile(any(), any()) }
        completion.session.choose(true)
        assertThat(waitPlatform(id).displayName).isEqualTo("在线昵称")
        assertThat(platform(id).originalLink).isEqualTo(qq.originalLink)
        assertThat(person(id).avatarUrl).isEqualTo("https://q2.qlogo.cn/image")
        assertThat(person(id).bio).isNull()
        assertThat(person(id).name).isEqualTo("保留姓名")
        assertThat(completion.session.prompt.value).isFalse()
        coVerify(exactly = 1) { resolver.resolveProfile(any(), any()) }
        coVerify(exactly = 0) { tags.suggestAuthorized(any(), any(), any()) }
    }

    @Test fun declineSuppressesFuturePromptsAndDoesNotReplayWhenReenabled() = runBlocking<Unit> {
        val first = add()
        contacts.addContactPlatforms(first, mapOf("qq" to qq))
        completion.session.choose(false)
        contacts.addContactPlatforms(add(), mapOf("github" to git))
        assertThat(completion.session.prompt.value).isFalse()
        assertThat(completion.enabled.value).isFalse()
        completion.session.choose(true)
        val invalid = add()
        contacts.addContactPlatforms(invalid, mapOf("qq" to PlatformEntry(value = "13800000000")))
        coVerify(exactly = 0) { resolver.resolveProfile(any(), any()) }
        assertThat(platform(first).displayName).isNull()
    }

    @Test fun previewReusedByAccountOnlyAndNeverSubstitutesForManualOrClearedFields() = runBlocking<Unit> {
        completion.session.choose(true)
        val id = add("未知联系人")
        contacts.updateContactPlatform(id, "github", git)
        val matches = NetworkResolveResult("Maple", "自我介绍：我是摄影师", "https://avatars.githubusercontent.com/u/2",
            mutableMapOf("github" to "sample-account"), ContactType.GitHub)
        val wrong = matches.copy(nickname = "别人的昵称", contactMap = mutableMapOf("github" to "another-account"))
        completion.afterSave(id, mapOf("github" to git), true, listOf(wrong, matches))
        assertThat(waitPlatform(id).displayName).isEqualTo("Maple")
        assertThat(person(id).name).isEqualTo("Maple")
        assertThat(person(id).bio).isEqualTo(matches.description)
        coVerify(exactly = 0) { resolver.resolveProfile(any(), any()) }
        contacts.updateContactBio(id, null)
        val latest = person(id)
        assertThat(db.isProfileBlocked(latest, "bio")).isTrue()
        val next = checkNotNull(store.capture(id, mapOf("github" to git), false))
        val refreshed = ProfileUpdate(platform(id), git.copy(displayName = "New"), matches.description)
        assertThat(store.apply(next, listOf(refreshed)) {}).isNull()
        assertThat(person(id).bio).isNull()
        completion.allowRefill()
        assertThat(store.apply(next, listOf(refreshed)) {}).isEqualTo(matches.description)
        assertThat(platform(id).displayName).isEqualTo("Maple")
    }

    @Test fun switchAwayAndImmediatelyBackCancelsLookupAndRequiresSeparateAccountConsent() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        coEvery { resolver.resolveProfile(any(), any()) } coAnswers {
            started.complete(Unit)
            try { awaitCancellation() } finally { stopped.complete(Unit) }
        }
        completion.session.choose(true)
        val id = add()
        contacts.addContactPlatforms(id, mapOf("qq" to qq))
        withTimeout(TIMEOUT) { started.await() }
        val remote = accounts.activateRemote("test", "fixture", "a", "fixture", "https://example.invalid")
        assertThat(sessions.forAccount(remote).enabled.value).isFalse()
        accounts.switchToLocal()
        withTimeout(TIMEOUT) { stopped.await() }
        assertThat(platform(id).displayName).isNull()
        assertThat(completion.enabled.value).isFalse()
        assertThat(sessions.forAccount(local).enabled.value).isTrue()
    }

    @Test fun localFieldsAndAuthorizedTagsReuseTheFullCatalogAndProtectRemovedNames() = runBlocking<Unit> {
        val genderId = db.contactFieldDao().insertField(ContactField(fieldName = "性别", fieldKey = "gender"))
        val id = add()
        val existing = db.tagDao().insertTag(Tag(name = "摄影"))
        val kept = db.tagDao().insertTag(Tag(name = "绘画"))
        val other = db.tagDao().insertTag(Tag(name = "不相关"))
        val keep = ContactTagCrossRef(id, kept, "manual", 1f, 10L)
        db.contactTagDao().insertCrossRefs(listOf(keep, ContactTagCrossRef(id, existing)))
        val repo = TagRepositoryImpl(db.tagDao(), db.contactTagDao(), db.tagFtsDao(), db.contactDao(), db)
        repo.removeTagFromContact(id, existing)
        assertThat(db.isProfileBlocked(person(id), tagBlockKey("摄影"))).isTrue()
        val bio = "性别：女\n我喜欢摄影、绘画和编程"
        completion.session.choose(true)
        coEvery { tags.authorizationTarget() } returns grant
        coEvery { tags.suggestAuthorized(bio, any(), grant) } returns listOf(
            TagCandidate("摄影", 1L, true, existing), TagCandidate("绘画", 2L, true, kept), TagCandidate("编程", 3L, false))
        contacts.updateContactBio(id, bio)
        withTimeout(TIMEOUT) { repo.observeTagsByContact(id).first { it.size == 2 } }
        coVerify(exactly = 1) { tags.suggestAuthorized(bio, match { it.map { t -> t.id }.toSet() == setOf(existing, kept, other) }, grant) }
        assertThat(repo.getTagsByContact(id).map { it.name }).containsExactly("绘画", "编程")
        assertThat(db.contactTagDao().getCrossRefsForContacts(listOf(id))).contains(keep)
        assertThat(db.contactFieldValueDao().getFieldValue(id, genderId)).isEqualTo("女")
    }

    @Test fun replacementRowOrDifferentBioRejectsDelayedWrites() = runBlocking<Unit> {
        val id = add(bio = "原介绍")
        contacts.updateContactPlatform(id, "qq", qq)
        val original = platform(id)
        val before = checkNotNull(store.capture(id, mapOf("qq" to qq), false))
        db.contactPlatformDao().deletePlatform(original)
        db.contactPlatformDao().insertPlatform(original.copy(id = 0))
        val update = ProfileUpdate(original, qq.copy(displayName = "过期"), null)
        assertThat(store.apply(before, listOf(update)) {}).isNull()
        assertThat(platform(id).displayName).isNull()
        val latest = checkNotNull(store.capture(id, emptyMap(), false))
        db.contactDao().updateContact(person(id).copy(bio = "新介绍"))
        store.applyTags(latest, "原介绍", listOf(TagCandidate("旧", 0L, false))) {}
        assertThat(db.tagDao().getAllTagsOnce()).isEmpty()
    }

    @Test fun firstManualSaveReturnsOnlyAfterLocallyExtractedFieldsAreReadable() = runBlocking<Unit> {
        val genderId = db.contactFieldDao().insertField(ContactField(fieldName = "性别", fieldKey = "gender"))
        val id = add(bio = "性别：女")
        val save = async { completion.saved(id, emptyMap()) }
        withTimeout(TIMEOUT) { completion.session.prompt.first { it } }
        assertThat(db.contactFieldValueDao().getFieldValue(id, genderId)).isNull()
        completion.session.choose(true)
        withTimeout(TIMEOUT) { save.await() }
        assertThat(db.contactFieldValueDao().getFieldValue(id, genderId)).isEqualTo("女")
        coVerify(exactly = 0) { tags.suggestAuthorized(any(), any(), any()) }
        coVerify(exactly = 0) { resolver.resolveProfile(any(), any()) }
    }

    @Test fun clearingBioCancelsPendingCloudWorkAndOldPhotoChangesCannotRestoreIt() = runBlocking<Unit> {
        completion.session.choose(true)
        val id = add()
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        coEvery { tags.authorizationTarget() } returns grant
        coEvery { tags.suggestAuthorized(any(), any(), grant) } coAnswers {
            started.complete(Unit)
            try { awaitCancellation() } finally { cancelled.complete(Unit) }
        }
        contacts.updateContactText(id, "名字", "旧备注", "我喜欢摄影")
        withTimeout(TIMEOUT) { started.await() }
        val stale = person(id)
        contacts.updateContactText(id, null, "新备注", "")
        withTimeout(TIMEOUT) { cancelled.await() }
        contacts.updateContact(stale.copy(avatarPath = "new.webp", updateTime = System.currentTimeMillis()))
        assertThat(person(id).bio).isNull()
        assertThat(person(id).note).isEqualTo("新备注")
        assertThat(db.isProfileBlocked(person(id), "bio")).isTrue()
        coVerify(exactly = 1) { tags.suggestAuthorized(any(), any(), grant) }
    }

    @Test fun pendingLookupCannotBorrowNewAuthorization() = runBlocking<Unit> {
        completion.session.choose(true)
        val id = add(bio = "我喜欢摄影")
        val grantChecked = CompletableDeferred<Unit>()
        coEvery { tags.authorizationTarget() } returns grant
        coEvery { resolver.resolveProfile(any(), any()) } coAnswers {
            coEvery { tags.authorizationTarget() } answers {
                grantChecked.complete(Unit)
                AuthorizationTarget(grant.origin, grant.model, "different")
            }
            ResolvedPlatformProfile(qq.copy(displayName = "新昵称"), null)
        }
        contacts.addContactPlatforms(id, mapOf("qq" to qq))
        withTimeout(TIMEOUT) { grantChecked.await() }
        assertThat(platform(id).displayName).isEqualTo("新昵称")
        coVerify(exactly = 0) { tags.suggestAuthorized(any(), any(), any()) }
    }

    @Test fun removalFollowsTagRenameAndDoesNotTouchOtherUsersOrManualRefs() = runBlocking<Unit> {
        val id = add(bio = "摄影爱好者")
        val repo = TagRepositoryImpl(db.tagDao(), db.contactTagDao(), db.tagFtsDao(), db.contactDao(), db)
        val tag = db.tagDao().insertTag(Tag(name = "摄影"))
        val keep = db.tagDao().insertTag(Tag(name = "其他"))
        db.contactTagDao().insertCrossRefs(listOf(ContactTagCrossRef(id, tag, "ai"), ContactTagCrossRef(id, keep)))
        assertThat(repo.clearContactTagsBySource(id, "ai")).isEqualTo(1)
        repo.renameTag(tag, "摄影爱好者")
        val snapshot = checkNotNull(store.capture(id, emptyMap(), false))
        val candidate = TagCandidate("摄影爱好者", 1L, true, tag)
        store.applyTags(snapshot, "摄影爱好者", listOf(candidate)) {}
        assertThat(repo.getTagsByContact(id).map { it.id }).containsExactly(keep)
        val other = add(bio = "摄影爱好者")
        store.applyTags(checkNotNull(store.capture(other, emptyMap(), false)), "摄影爱好者", listOf(candidate)) {}
        assertThat(repo.getTagsByContact(other).single().id).isEqualTo(tag)
    }

    @Test fun deletingPlatformRemovesOnlyExactHiddenCopies() = runBlocking<Unit> {
        val id = db.contactDao().insertContact(Contact(name = "合成联系人", platforms = mapOf("qq" to qq, "github" to git)))
        contacts.updateContactPlatform(id, "qq", qq)
        val field = checkNotNull(db.contactFieldDao().getFieldByKey("qq"))
        for (value in listOf(checkNotNull(qq.value), "7200002")) {
            db.contactFieldValueDao().insertFieldValue(ContactFieldValue(contactId = id, fieldId = field.id, value = value))
        }
        contacts.removeContactPlatform(id, "qq")
        assertThat(person(id).platforms?.keys).containsExactly("github")
        assertThat(db.contactFieldValueDao().getFieldValuesByContactOnce(id).single().value).isEqualTo("7200002")
        assertThat(contacts.getContactPlatforms(id)).isEmpty()
    }

    private companion object { const val TIMEOUT = 15_000L }
}
