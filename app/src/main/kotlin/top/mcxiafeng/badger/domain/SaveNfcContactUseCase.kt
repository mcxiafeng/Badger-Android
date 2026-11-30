package top.mcxiafeng.badger.domain

import android.util.Log
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.SyncStateEntity
import top.mcxiafeng.badger.data.ensureCollectionId
import top.mcxiafeng.badger.data.repository.CollectionRepository
import top.mcxiafeng.badger.data.sync.workspaceTransaction
import top.mcxiafeng.badger.nfc.hce.HcePrefs
import top.mcxiafeng.badger.ocr.ExtractedContactInfo
import javax.inject.Inject

class SaveNfcContactUseCase @Inject constructor(
    private val db: AppDatabase,
    private val collections: CollectionRepository,
    private val saveContact: SaveScannedContactUseCase,
) {
    internal suspend operator fun invoke(record: HcePrefs.Pending): Boolean = workspaceTransaction(db) {
        val profile = record.profile
        val fingerprint = HcePrefs.fingerprint(profile)
        val ledger = db.syncStateDao()
        val receipt = "nfc/saved/${record.id}"
        if (ledger.get(receipt) != null) return@workspaceTransaction false
        val copyKey = when {
            record.peerId != null -> "nfc/peer/${record.peerId}/$fingerprint"
            profile.url != null -> "nfc/profile/$fingerprint"
            else -> null
        }
        val previousContact = copyKey?.let { ledger.get(it)?.toLongOrNull() }
        if (previousContact != null && db.contactDao().getContactById(previousContact) != null) {
            ledger.put(SyncStateEntity(receipt, previousContact.toString()))
            Log.d(TAG, "相同 NFC 名片已存在，复用联系人")
            return@workspaceTransaction false
        }
        val name = profile.name.ifBlank { profile.url.orEmpty() }
        val info = ExtractedContactInfo(name = name, rawText = profile.url ?: name,
            platforms = profile.url?.let { mapOf("website" to it) }.orEmpty())
        val contactId = saveContact.save(
            Contact(name = name, bio = profile.bio, note = "NFC 碰一碰"),
            info, ensureCollectionId(collections, null), record.source, profile.url,
            writePlatform = ::writePlatform,
        )
        ledger.put(SyncStateEntity(receipt, contactId.toString()))
        if (copyKey != null) ledger.put(SyncStateEntity(copyKey, contactId.toString()))
        Log.d(TAG, "联系人及 NFC 保存凭据已写入同一事务")
        true
    }

    private suspend fun writePlatform(contactId: Long, key: String, entry: PlatformEntry) {
        db.contactPlatformDao().insertPlatform(ContactPlatform(
            contactId = contactId, platformKey = key, value = entry.value, displayName = entry.displayName,
            jumpLink = entry.jumpLink, originalLink = entry.originalLink, avatarUrl = entry.avatarUrl,
        ))
    }

    private companion object { const val TAG = "SaveNfcContactUseCaseTester" }
}
