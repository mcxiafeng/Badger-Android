package top.mcxiafeng.badger.data.repository

import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import top.mcxiafeng.badger.ai.AiTagGenerator.TagCandidate
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.ContactTagCrossRef
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.data.account.AccountWriteLocks
import top.mcxiafeng.badger.utils.PinyinUtils
import javax.inject.Inject

private const val TAG = "ContactCompletionStoreTester"

internal data class CompletionTarget(
    val id: Long, val created: Long, val name: String, val newContact: Boolean,
    val introduction: String?, val accounts: List<ContactPlatform>,
)

internal data class ProfileUpdate(
    val expected: ContactPlatform, val entry: PlatformEntry, val introduction: String?,
)

/** 读写都固定到发起者的数据库。网络请求在事务外执行，写入时复核账号和用户刚刚改过的字段。 */
class ContactCompletionStore @Inject constructor(private val db: AppDatabase) {
    private val contacts = db.contactDao()
    private val platforms = db.contactPlatformDao()
    private val lock = AccountWriteLocks.forDao(contacts)
    val hasRemovals = db.syncStateDao().observeMatchingKeys("$PROFILE_BLOCK_PREFIX*")

    internal suspend fun allowRefill(check: () -> Unit) = lock.withLock {
        db.withTransaction {
            check()
            val count = db.syncStateDao().deleteMatchingKeys("$PROFILE_BLOCK_PREFIX*")
            check()
            Log.d(TAG, "已允许下次重新补全，解除限制=$count")
        }
        Unit
    }

    internal suspend fun capture(id: Long, entries: Map<String, PlatformEntry>, newContact: Boolean): CompletionTarget? =
        db.withTransaction {
            val person = contacts.getContactById(id) ?: return@withTransaction null
            val accounts = if (entries.isEmpty()) emptyList() else platforms.getPlatformsByContact(id).filter { row ->
                val saved = entries[row.platformKey] ?: return@filter false
                row.value == saved.value && row.jumpLink == saved.jumpLink && row.originalLink == saved.originalLink
            }
            if (accounts.isEmpty() && (entries.isNotEmpty() || person.bio.isNullOrBlank())) return@withTransaction null
            CompletionTarget(id, person.createTime, person.name, newContact, person.bio, accounts)
        }

    internal suspend fun current(target: CompletionTarget, expected: ContactPlatform): Boolean {
        if (contacts.getContactById(target.id)?.createTime != target.created) return false
        return platforms.getPlatformsByContact(target.id).any { it.sameIdentity(expected) }
    }

    private fun ContactPlatform.sameIdentity(other: ContactPlatform) = id == other.id && contactId == other.contactId &&
        platformKey == other.platformKey && value == other.value && jumpLink == other.jumpLink && originalLink == other.originalLink

    internal suspend fun apply(
        target: CompletionTarget, updates: List<ProfileUpdate>, check: suspend () -> Unit,
    ): String? = lock.withLock {
        db.withTransaction {
            check()
            val person = contacts.getContactById(target.id)?.takeIf { it.createTime == target.created }
                ?: return@withTransaction null
            val latest = platforms.getPlatformsByContact(target.id)
            val valid = updates.filter { update -> latest.any { it.sameIdentity(update.expected) } }
            if (target.accounts.isNotEmpty() && valid.isEmpty()) {
                Log.d(TAG, "平台已变更，忽略过期结果")
                return@withTransaction null
            }
            val platformChanged = mergeMetadata(valid, latest)
            val filled = fillContact(person, target, valid)
            if (filled != person) contacts.updateContact(filled.copy(updateTime = System.currentTimeMillis()))
            val intro = filled.bio?.takeIf { it.isNotBlank() && person.bio == target.introduction }
            val facts = if (intro != null) db.fillMissingProfileFacts(filled, intro) else 0
            if (facts > 0 || platformChanged) contacts.bumpContact(target.id)
            check()
            Log.d(TAG, "联系人补空完成，平台变化=$platformChanged，基本字段=$facts")
            intro
        }
    }

    private suspend fun mergeMetadata(updates: List<ProfileUpdate>, latest: List<ContactPlatform>): Boolean {
        var changed = false
        for ((expected, profile) in updates) {
            val now = latest.first { it.id == expected.id }
            val entry = profile.copy(
                displayName = profile.displayName.takeIf { expected.displayName.isNullOrBlank() } ?: now.displayName,
                avatarUrl = profile.avatarUrl.takeIf { expected.avatarUrl.isNullOrBlank() } ?: now.avatarUrl,
            )
            val filled = now.fillMissingProfile(entry)
            if (filled == now) continue
            check(platforms.updateImportedPlatform(filled) == 1)
            changed = true
        }
        return changed
    }

    private suspend fun fillContact(person: Contact, target: CompletionTarget, valid: List<ProfileUpdate>): Contact {
        val placeholder = person.name.isBlank() || target.newContact && (person.name == "未知联系人" ||
            valid.any { it.expected.value == person.name })
        val name = valid.firstNotNullOfOrNull { it.entry.displayName }?.takeIf { placeholder && person.name == target.name }
        val avatar = valid.firstNotNullOfOrNull { it.entry.avatarUrl }?.takeIf {
            person.avatarPath.isNullOrBlank() && person.avatarUrl.isNullOrBlank() && !db.isProfileBlocked(person, "avatar")
        }
        val bio = valid.firstNotNullOfOrNull { it.introduction }?.takeIf {
            person.bio.isNullOrBlank() && target.introduction.isNullOrBlank() && !db.isProfileBlocked(person, "bio")
        }
        return person.copy(name = name ?: person.name, avatarUrl = avatar ?: person.avatarUrl, bio = bio ?: person.bio,
            pinyinInitial = name?.let(PinyinUtils::getContactPinyinInitial) ?: person.pinyinInitial)
    }

    internal suspend fun tagCatalog(target: CompletionTarget, bio: String): List<Tag>? = db.withTransaction {
        if (!stillMatches(target, bio)) return@withTransaction null
        db.tagDao().getAllTagsOnce()
    }

    private suspend fun stillMatches(target: CompletionTarget, bio: String): Boolean {
        val latest = contacts.getContactById(target.id) ?: return false
        if (latest.createTime != target.created || latest.bio != bio) return false
        if (target.accounts.isEmpty()) return true
        val current = platforms.getPlatformsByContact(target.id)
        return target.accounts.all { expected -> current.any { it.sameIdentity(expected) } }
    }

    internal suspend fun applyTags(
        target: CompletionTarget, bio: String, candidates: List<TagCandidate>, check: suspend () -> Unit,
    ) = lock.withLock {
        db.withTransaction {
            check()
            if (!stillMatches(target, bio)) return@withTransaction
            val person = contacts.getContactById(target.id) ?: return@withTransaction
            db.attachTagCandidates(person, candidates, "ai", automatic = true)
            check()
        }
    }
}

/** 调用方持有 Room 事务。新建前重查标签名，保留已有人工作出的关联及来源。 */
internal suspend fun AppDatabase.attachTagCandidates(
    person: Contact, candidates: List<TagCandidate>, source: String, automatic: Boolean,
) {
    val byName = tagDao().getAllTagsOnce().groupBy { tagIdentity(it.name) }
    val refs = mutableListOf<ContactTagCrossRef>()
    val attached = contactTagDao().getTagIdsByContact(person.id).toSet()
    for (candidate in candidates.distinctBy { tagIdentity(it.name) }) {
        currentCoroutineContext().ensureActive()
        val name = candidate.name.trim()
        if (name.isEmpty() || automatic && isProfileBlocked(person, tagBlockKey(name))) continue
        val known = byName[tagIdentity(name)].orEmpty()
        val match = known.singleOrNull()
        if (known.size > 1 || candidate.matchedExisting && (match == null || match.id != candidate.existingTagId)) continue
        if (automatic && match != null && isProfileBlocked(person, "tag-id/${match.id}/${match.createTime}")) continue
        val id = match?.id ?: tagDao().insertTag(Tag(name = name, color = candidate.color,
            source = "ai", pinyinInitial = PinyinUtils.getContactPinyinInitial(name)))
        if (id !in attached) refs.add(ContactTagCrossRef(person.id, id, source,
            candidate.confidence.takeIf { it in 0f..1f } ?: 1f))
    }
    if (refs.isNotEmpty()) {
        contactTagDao().insertMissingCrossRefs(refs)
        contactDao().bumpContact(person.id)
    }
    Log.d(TAG, "标签写入结束，自动=$automatic，新增=${refs.size}")
}
