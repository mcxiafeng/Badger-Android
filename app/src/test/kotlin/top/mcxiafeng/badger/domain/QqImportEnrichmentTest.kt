package top.mcxiafeng.badger.domain

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.common.truth.Truth.assertThat
import dagger.hilt.EntryPoints
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.mcxiafeng.badger.BadgerApplication
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.ContactSearchIndex
import top.mcxiafeng.badger.data.PersonContactQueries
import top.mcxiafeng.badger.data.QAuxvFriendEntry
import top.mcxiafeng.badger.data.QqImportCommitResult
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqImportReceipt
import top.mcxiafeng.badger.data.QqSourceBatch
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.data.account.AccountDatabaseProvider
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.repository.QqImportRepositoryImpl
import top.mcxiafeng.badger.di.DatabaseEntryPoint
import top.mcxiafeng.badger.testutil.InMemoryDatabaseRule
import top.mcxiafeng.badger.utils.HttpUtil
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QqImportEnrichmentTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    @get:Rule val rule = InMemoryDatabaseRule(context)
    private val db get() = rule.db
    private val accounts = AccountStore(context)
    private val scope = accounts.switchToLocal()
    private val databases = mockk<AccountDatabaseProvider>()
    private val runner = QqImportEnrichment(accounts, databases, ResolvePlatformEntryUseCase(), context)

    @Before
    fun setup() {
        ContactSearchIndex.onOpen(db.openHelper.writableDatabase)
        every { databases.open(scope) } answers { db }
        mockkObject(HttpUtil)
        coEvery { HttpUtil.get(any(), any(), any()) } returns null
        coEvery { HttpUtil.downloadBitmap(any(), any(), any()) } returns null
    }

    @After
    fun teardown() = unmockkObject(HttpUtil)

    private fun entry(number: Long, remark: String? = null, nickname: String? = null) =
        QAuxvFriendEntry(number, remark ?: nickname ?: number.toString(), remark, nickname, 4)

    private suspend fun save(
        vararg entries: QAuxvFriendEntry, links: Map<Long, Long> = emptyMap(), skip: Set<Long> = emptySet(),
    ): QqImportReceipt {
        val repo = QqImportRepositoryImpl(db, scope, accounts, AccountContext(context, scope))
        val source = QqSourceBatch(scope.key, UUID.randomUUID().toString(), "synthetic.csv", entries.toList())
        val draft = QqImportDraft(source, selectedUins = entries.map { it.uin }.toSet(), links = links, skippedUins = skip)
        return (repo.commit(repo.preview(draft)) as QqImportCommitResult.Saved).receipt
    }

    private suspend fun StateFlow<QqEnrichmentProgress>.done() = withTimeout(TIMEOUT_MS) { first { it.finished } }
    private suspend fun person(id: Long) = checkNotNull(db.contactDao().getContactById(id))
    private suspend fun qq(id: Long) = db.contactPlatformDao().getPlatformsByContact(id).single { it.platformKey == "qq" }
    private fun bitmap() = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)

    @Test
    fun realImportAndScannerResolverFillMissingFieldsAndNeverResubmitSkippedOrUnchangedRows() = runBlocking<Unit> {
        val old = db.contactDao().insertContact(Contact(name = "手填姓名", bio = "手填自介", avatarPath = "manual.webp"))
        val saved = save(entry(70101), entry(70102, "保留备注", "文件昵称"), entry(70103), entry(70104),
            links = mapOf(70103L to old), skip = setOf(70104L))
        coVerify(exactly = 0) { HttpUtil.get(any(), any(), any()) }
        coEvery { HttpUtil.get(any()) } returns PROFILE
        coEvery { HttpUtil.downloadBitmap(AVATAR) } answers { bitmap() }
        val progress = runner.start(saved)
        assertThat(runner.start(saved)).isSameInstanceAs(progress)
        assertThat(progress.done()).isEqualTo(QqEnrichmentProgress(3, processed = 3, updated = 3))
        val first = checkNotNull(saved.rows.first().contactId)
        val second = checkNotNull(saved.rows[1].contactId)
        assertThat(person(first).name).isEqualTo("Maple")
        assertThat(person(first).pinyinInitial).isEqualTo("M")
        assertThat(person(first).bio).isNull()
        assertThat(qq(first).displayName).isEqualTo("Maple")
        assertThat(qq(first).avatarUrl).isEqualTo(AVATAR)
        assertThat(person(first).avatarUrl).isEqualTo(AVATAR)
        val path = File(checkNotNull(person(first).avatarPath))
        assertThat(path.parentFile).isEqualTo(context.filesDir)
        assertThat(path.length()).isGreaterThan(0L)
        assertThat(person(second).name).isEqualTo("保留备注")
        assertThat(qq(second).displayName).isEqualTo("文件昵称")
        assertThat(person(old).name).isEqualTo("手填姓名")
        assertThat(person(old).bio).isEqualTo("手填自介")
        assertThat(person(old).avatarPath).isEqualTo("manual.webp")
        assertThat(qq(old).displayName).isEqualTo("Maple")
        assertThat(db.contactDao().getPersonContactIds(PersonContactQueries.ids("Maple"))).containsExactly(first, old)
        assertThat(runner.start(saved)).isSameInstanceAs(progress)
        val repeated = save(entry(70101), entry(70103))
        assertThat(runner.start(repeated).done()).isEqualTo(QqEnrichmentProgress(0))
        coVerify(exactly = 3) { HttpUtil.get(any(), any(), any()) }
        coVerify(exactly = 0) { HttpUtil.get("${LOOKUP}70104") }
    }

    @Test
    fun emptyResponseAndSignatureOnlyAreNotSuccessButVerifiedFallbackAndPartialNicknameAre() = runBlocking<Unit> {
        val saved = save(entry(70201), entry(70202), entry(70203), entry(70204), entry(9))
        coEvery { HttpUtil.get("${LOOKUP}70202") } returns SIGNATURE
        coEvery { HttpUtil.get("${LOOKUP}70203") } returns PROFILE
        coEvery { HttpUtil.downloadBitmap("https://q1.qlogo.cn/g?b=qq&nk=70204&s=100") } answers { bitmap() }
        assertThat(runner.start(saved).done()).isEqualTo(QqEnrichmentProgress(5, 5, 2, 3))
        val ids = saved.rows.map { checkNotNull(it.contactId) }
        assertThat(db.contactDao().getAllContacts().first()).hasSize(5)
        assertThat(qq(ids[0]).avatarUrl).isNull()
        assertThat(person(ids[1]).bio).isNull()
        assertThat(person(ids[2]).name).isEqualTo("Maple")
        assertThat(qq(ids[2]).avatarUrl).isNull()
        assertThat(person(ids[3]).avatarPath).isNotNull()
        assertThat(person(ids[4]).name).isEqualTo("9")
        coVerify(exactly = 4) { HttpUtil.get(any(), any(), any()) }
    }

    @Test
    fun editsWhileAvatarIsDownloadingWinAndUnclaimedFileIsRemoved() = runBlocking<Unit> {
        val saved = save(entry(70301))
        val id = checkNotNull(saved.rows.single().contactId)
        val before = context.filesDir.listFiles().orEmpty().toSet()
        val image = bitmap()
        coEvery { HttpUtil.get(any()) } returns PROFILE
        coEvery { HttpUtil.downloadBitmap(AVATAR) } coAnswers {
            db.contactDao().updateContact(person(id).copy(name = "编辑", avatarUrl = "manual", bio = "保留"))
            db.contactPlatformDao().updateImportedPlatform(qq(id).copy(displayName = "备注", avatarUrl = "manual"))
            image
        }
        assertThat(runner.start(saved).done()).isEqualTo(QqEnrichmentProgress(1, processed = 1))
        assertThat(person(id).name).isEqualTo("编辑")
        assertThat(person(id).avatarUrl).isEqualTo("manual")
        assertThat(person(id).bio).isEqualTo("保留")
        assertThat(qq(id).displayName).isEqualTo("备注")
        assertThat(qq(id).avatarUrl).isEqualTo("manual")
        assertThat(image.isRecycled).isTrue()
        assertThat(context.filesDir.listFiles().orEmpty().toSet() - before).isEmpty()
    }

    @Test
    fun deletedRecreatedOrContestedAccountsAndChangedLinksRejectLateResponses() = runBlocking<Unit> {
        val saved = save(entry(70401), entry(70402), entry(70403), entry(70404))
        val ids = saved.rows.map { checkNotNull(it.contactId) }
        db.contactDao().deleteContact(person(ids[0]))
        val account = qq(ids[1])
        db.contactPlatformDao().deletePlatform(account)
        db.contactPlatformDao().insertPlatform(account.copy(id = 0L))
        coEvery { HttpUtil.get("${LOOKUP}70403") } coAnswers {
            db.contactPlatformDao().updateImportedPlatform(qq(ids[2]).copy(originalLink = "edited"))
            PROFILE
        }
        coEvery { HttpUtil.get("${LOOKUP}70404") } coAnswers {
            val other = db.contactDao().insertContact(Contact(name = "另一个联系人"))
            db.contactPlatformDao().insertPlatform(ContactPlatform(contactId = other, platformKey = "qq", value = "70404"))
            PROFILE
        }
        assertThat(runner.start(saved).done()).isEqualTo(QqEnrichmentProgress(4, processed = 4))
        coVerify(exactly = 2) { HttpUtil.get(any(), any(), any()) }
        coVerify(exactly = 0) { HttpUtil.downloadBitmap(any(), any(), any()) }
        assertThat(db.contactDao().getContactById(ids.first())).isNull()
        assertThat(qq(ids[1]).id).isNotEqualTo(account.id)
        for (id in ids.drop(1)) assertThat(qq(id).displayName).isNull()
    }

    @Test
    fun switchingAwayAndImmediatelyBackCancelsAllWorkersAndInvalidatesReceipt() = runBlocking<Unit> {
        val saved = save(entry(70501), entry(70502), entry(70503), entry(70504))
        val entered = CompletableDeferred<Unit>()
        coEvery { HttpUtil.get(any()) } coAnswers {
            entered.complete(Unit)
            awaitCancellation()
        }
        val progress = runner.start(saved)
        withTimeout(TIMEOUT_MS) { entered.await() }
        accounts.activateRemote("test", "fixture", "epoch", "test", "https://example.invalid")
        accounts.switchToLocal()
        assertThat(progress.done().cancelled).isTrue()
        assertThat(runner.start(saved).value.cancelled).isTrue()
        coVerify(exactly = 0) { HttpUtil.downloadBitmap(any(), any(), any()) }
        assertThat(db.contactDao().getAllContacts().first().map { it.name }).containsExactly("70501", "70502", "70503", "70504")
    }

    @Test
    fun simultaneousBatchesAreBoundedAndOneFailureDoesNotAbortTheQueue() = runBlocking<Unit> {
        val first = save(*(70601L..70606L).map { entry(it) }.toTypedArray())
        val second = save(entry(70607), entry(70608))
        val active = AtomicInteger()
        val high = AtomicInteger()
        val release = CompletableDeferred<Unit>()
        coEvery { HttpUtil.get(any()) } coAnswers {
            val count = active.incrementAndGet()
            high.accumulateAndGet(count, ::maxOf)
            if (count == 3) release.complete(Unit)
            try {
                release.await()
                if (firstArg<String>().endsWith("70601")) error("synthetic failure")
                PROFILE
            } finally {
                active.decrementAndGet()
            }
        }
        val one = runner.start(first)
        val two = runner.start(second)
        assertThat(one.done()).isEqualTo(QqEnrichmentProgress(6, 6, 5, 1))
        assertThat(two.done()).isEqualTo(QqEnrichmentProgress(2, 2, 2))
        assertThat(high.get()).isEqualTo(3)
        coVerify(exactly = 8) { HttpUtil.get(any(), any(), any()) }
    }

    @Test
    @Config(sdk = [35], application = BadgerApplication::class)
    fun localHttpResponsesExerciseAvatarDecodingAndRejectOversizedImages() = runBlocking<Unit> {
        val saved = save(entry(70701, "不发送备注"), entry(70702))
        val requests = ConcurrentLinkedQueue<String>()
        val small = png(32)
        val large = png(1025)
        // 在传输前直接返回合成内容，不解析域名，不连接外部服务。
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url.toString()
            requests.add(url)
            val body = when (url) {
                "${LOOKUP}70701" -> PROFILE.toResponseBody()
                "${LOOKUP}70702" -> SIGNATURE.toResponseBody()
                AVATAR -> small.toResponseBody()
                else -> large.toResponseBody()
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok").body(body).build()
        }.build()
        val entry = mockk<DatabaseEntryPoint>()
        every { entry.okHttpClient() } returns client
        unmockkObject(HttpUtil)
        mockkStatic(EntryPoints::class)
        try {
            every { EntryPoints.get(context, DatabaseEntryPoint::class.java) } returns entry
            assertThat(runner.start(saved).done()).isEqualTo(QqEnrichmentProgress(2, 2, 1, 1))
            assertThat(requests).containsExactly("${LOOKUP}70701", "${LOOKUP}70702", AVATAR,
                "https://q1.qlogo.cn/g?b=qq&nk=70702&s=100")
            val good = person(checkNotNull(saved.rows.first().contactId))
            val bitmap = checkNotNull(BitmapFactory.decodeFile(good.avatarPath))
            try {
                assertThat(bitmap.width).isEqualTo(32)
            } finally {
                bitmap.recycle()
            }
            assertThat(person(checkNotNull(saved.rows.last().contactId)).avatarPath).isNull()
        } finally {
            unmockkStatic(EntryPoints::class)
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    private fun png(width: Int): ByteArray {
        val image = Bitmap.createBitmap(width, 32, Bitmap.Config.ARGB_8888)
        return try {
            val bytes = ByteArrayOutputStream()
            check(image.compress(Bitmap.CompressFormat.PNG, 100, bytes))
            bytes.toByteArray()
        } finally {
            image.recycle()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val LOOKUP = "https://xiaoapi.cn/v1/qzone_info.php?qq="
        const val AVATAR = "https://q2.qlogo.cn/headimg_dl?spec=640"
        const val PROFILE = """{"code":200,"data":{"user_info":{"name":"Maple","head_url":"$AVATAR","qzone_desc":"随手写的签名"}}}"""
        const val SIGNATURE = """{"code":200,"data":{"user_info":{"qzone_desc":"随手写的签名"}}}"""
    }
}
