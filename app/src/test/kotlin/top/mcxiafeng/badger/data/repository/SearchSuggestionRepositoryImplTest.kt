package top.mcxiafeng.badger.data.repository

import android.app.Application
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactSearchIndex
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.ContactView
import top.mcxiafeng.badger.data.SearchHistory
import top.mcxiafeng.badger.data.SearchHistoryScope
import top.mcxiafeng.badger.testutil.InMemoryDatabaseRule

/** 使用真实 Room 验证搜索建议数据行为：历史去重刷新、查看去抖、最近排序与实时匹配命中。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SearchSuggestionRepositoryImplTest {
    @get:Rule
    val databaseRule = InMemoryDatabaseRule(RuntimeEnvironment.getApplication())
    private val db get() = databaseRule.db
    private lateinit var repository: SearchSuggestionRepositoryImpl

    @Before
    fun setup() {
        ContactSearchIndex.onOpen(db.openHelper.writableDatabase)
        repository = SearchSuggestionRepositoryImpl(
            db.searchHistoryDao(), db.contactViewDao(), db.contactDao(),
        )
    }

    // ========== 搜索历史 ==========

    @Test
    fun recordQuery_repeatedKeyword_dedupesAndRefreshesTime() = runBlocking<Unit> {
        db.searchHistoryDao().upsert(SearchHistory(scope = SearchHistoryScope.CONTACT, keyword = "张三", updateTime = 1000L))

        repository.recordQuery(SearchHistoryScope.CONTACT, "张三")

        val rows = db.searchHistoryDao().observeByScope(SearchHistoryScope.CONTACT, 20).first()
        assertThat(rows).hasSize(1)
        assertThat(rows.single().keyword).isEqualTo("张三")
        assertThat(rows.single().updateTime).isGreaterThan(1000L)
    }

    @Test
    fun recordQuery_blankKeyword_ignored() = runBlocking<Unit> {
        repository.recordQuery(SearchHistoryScope.CONTACT, "   ")
        assertThat(db.searchHistoryDao().observeByScope(SearchHistoryScope.CONTACT, 20).first()).isEmpty()
    }

    @Test
    fun history_isolatedByScope() = runBlocking<Unit> {
        repository.recordQuery(SearchHistoryScope.CONTACT, "张三")
        repository.recordQuery(SearchHistoryScope.TODO, "买水")

        val contactHistory = repository.observeHistory(SearchHistoryScope.CONTACT).first()
        assertThat(contactHistory.map { it.keyword }).containsExactly("张三")
    }

    @Test
    fun history_ordersByNewestAndSupportsDeleteAndClear() = runBlocking<Unit> {
        db.searchHistoryDao().upsert(SearchHistory(scope = SearchHistoryScope.CONTACT, keyword = "旧", updateTime = 1000L))
        db.searchHistoryDao().upsert(SearchHistory(scope = SearchHistoryScope.CONTACT, keyword = "新", updateTime = 2000L))

        val ordered = repository.observeHistory(SearchHistoryScope.CONTACT).first()
        assertThat(ordered.map { it.keyword }).containsExactly("新", "旧").inOrder()

        repository.deleteHistory(ordered.last().id)
        assertThat(repository.observeHistory(SearchHistoryScope.CONTACT).first().map { it.keyword })
            .containsExactly("新")

        repository.clearHistory(SearchHistoryScope.CONTACT)
        assertThat(repository.observeHistory(SearchHistoryScope.CONTACT).first()).isEmpty()
    }

    @Test
    fun evictedHistoryCannotReappearAfterDeletingANewerItem() = runBlocking<Unit> {
        val scope = SearchHistoryScope.CONTACT
        repeat(20) { db.searchHistoryDao().upsert(SearchHistory(scope = scope, keyword = "旧$it", updateTime = it.toLong())) }
        repository.recordQuery(SearchHistoryScope.TAG, "标签")
        repository.recordQuery(scope, "新")
        repository.deleteHistory(repository.observeHistory(scope).first().first().id)
        val remaining = repository.observeHistory(scope).first()
        assertThat(remaining).hasSize(19)
        assertThat(remaining.map { it.keyword }).doesNotContain("旧0")
        assertThat(repository.observeHistory(SearchHistoryScope.TAG).first().single().keyword).isEqualTo("标签")
    }

    // ========== 最近查看 ==========

    @Test
    fun markContactViewed_withinDedupeWindow_skipsWrite() = runBlocking<Unit> {
        val recent = System.currentTimeMillis() - 1_000L
        db.contactViewDao().upsert(ContactView(contactId = 5L, lastViewedAt = recent))

        repository.markContactViewed(5L)

        assertThat(db.contactViewDao().getView(5L)?.lastViewedAt).isEqualTo(recent)
    }

    @Test
    fun markContactViewed_outsideDedupeWindow_refreshesTime() = runBlocking<Unit> {
        val stale = System.currentTimeMillis() - 120_000L
        db.contactViewDao().upsert(ContactView(contactId = 5L, lastViewedAt = stale))

        repository.markContactViewed(5L)

        assertThat(db.contactViewDao().getView(5L)?.lastViewedAt).isGreaterThan(stale)
    }

    @Test
    fun recentViewed_ordersByTimeDescAndExcludesMyCard() = runBlocking<Unit> {
        db.contactDao().insertContact(Contact(id = 1L, name = "张三"))
        db.contactDao().insertContact(Contact(id = 2L, name = "李四"))
        db.contactDao().insertContact(Contact(id = -1L, name = "我的名片"))
        db.contactViewDao().upsert(ContactView(contactId = 1L, lastViewedAt = 1000L))
        db.contactViewDao().upsert(ContactView(contactId = 2L, lastViewedAt = 2000L))
        db.contactViewDao().upsert(ContactView(contactId = -1L, lastViewedAt = 3000L))

        val viewed = repository.observeRecentViewed(10).first()

        assertThat(viewed.map { it.name }).containsExactly("李四", "张三").inOrder()
    }

    // ========== 最近添加 ==========

    @Test
    fun recentAdded_ordersByCreateTimeDescAndExcludesMyCard() = runBlocking<Unit> {
        db.contactDao().insertContact(Contact(id = 1L, name = "早", createTime = 1000L))
        db.contactDao().insertContact(Contact(id = 2L, name = "晚", createTime = 2000L))
        db.contactDao().insertContact(Contact(id = -1L, name = "我的名片", createTime = 3000L))

        val added = repository.observeRecentAdded(10).first()

        assertThat(added.map { it.name }).containsExactly("晚", "早").inOrder()
    }

    // ========== 实时匹配 ==========

    @Test
    fun instantMatches_matchesNameByFtsPrefix() = runBlocking<Unit> {
        db.contactDao().insertContact(Contact(id = 1L, name = "张伟"))
        db.contactDao().insertContact(Contact(id = 2L, name = "李四"))

        val matches = repository.instantMatches("张", 5)

        assertThat(matches.map { it.name }).containsExactly("张伟")
    }

    @Test
    fun instantMatches_matchesPlatformValueByIndexedSubstring() = runBlocking<Unit> {
        db.contactDao().insertContact(Contact(id = 1L, name = "李四"))
        db.contactPlatformDao().insertPlatform(
            ContactPlatform(contactId = 1L, platformKey = "wechat", value = "lisi_2024"),
        )

        val matches = repository.instantMatches("si_20", 5)

        assertThat(matches.map { it.name }).containsExactly("李四")
    }

    @Test
    fun instantMatches_respectsLimit() = runBlocking<Unit> {
        repeat(4) { index ->
            db.contactDao().insertContact(Contact(name = "张$index"))
        }

        val matches = repository.instantMatches("张", 2)

        assertThat(matches).hasSize(2)
    }

    @Test
    fun instantMatches_blankQuery_returnsEmpty() = runBlocking<Unit> {
        db.contactDao().insertContact(Contact(name = "张伟"))

        assertThat(repository.instantMatches("   ", 5)).isEmpty()
    }
}
