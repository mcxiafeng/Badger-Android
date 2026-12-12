package top.mcxiafeng.badger.data.repository

import android.util.Log
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.SyncStateEntity
import top.mcxiafeng.badger.data.Tag
import java.security.MessageDigest
import top.mcxiafeng.badger.ai.AiTagEvidence

private const val TAG = "ProfileRemovalsTester"
internal const val PROFILE_BLOCK_PREFIX = "local/profile-block/"

/** 同一数据库内的本机选择。绑定创建时间，避免导入或恢复后 ID 重用影响其他人。 */
private fun Contact.blockKey(field: String) = "$PROFILE_BLOCK_PREFIX$id/$createTime/$field"

internal suspend fun AppDatabase.isProfileBlocked(contact: Contact, field: String): Boolean =
    syncStateDao().get(contact.blockKey(field)) != null

internal suspend fun AppDatabase.blockProfile(contact: Contact, field: String) {
    if (contact.id <= 0) return
    syncStateDao().put(SyncStateEntity(contact.blockKey(field), "1"))
    Log.d(TAG, "记住主动移除的资料，禁止自动回填")
}

internal fun tagIdentity(name: String) = AiTagEvidence.key(name)

internal fun tagBlockKey(name: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(tagIdentity(name).toByteArray())
    return "tag/" + bytes.joinToString("") { "%02x".format(it) }
}

internal suspend fun AppDatabase.blockRemovedTags(contactId: Long, tags: List<Tag>) {
    if (tags.isEmpty() || contactId <= 0) return
    val person = contactDao().getContactById(contactId) ?: return
    for (tag in tags) {
        blockProfile(person, tagBlockKey(tag.name))
        blockProfile(person, "tag-id/${tag.id}/${tag.createTime}")
    }
}
