package top.mcxiafeng.badger.data.repository

import android.util.Log
import androidx.room.withTransaction
import com.google.gson.Gson
import kotlinx.coroutines.sync.withLock
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.ContactField
import top.mcxiafeng.badger.data.ContactFieldValue
import top.mcxiafeng.badger.data.SyncStateEntity
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.account.AccountWriteLocks
import top.mcxiafeng.badger.data.account.LocalContactMetadata
import top.mcxiafeng.badger.utils.CountryCatalog
import java.util.UUID
import javax.inject.Inject

internal class ContactLocalFieldsRepository @Inject constructor(
    private val db: AppDatabase,
    private val scope: AccountScope,
    private val accounts: AccountStore,
) {
    private val contacts = db.contactDao()
    private val fields = db.contactFieldDao()
    private val values = db.contactFieldValueDao()
    private val metadata = db.syncStateDao()
    private val mutex = AccountWriteLocks.forDao(contacts)
    private val activation = accounts.captureActivation()
    private val gson = Gson()

    fun isActive() = scope.key == activation.scopeKey && accounts.isCurrent(activation)

    suspend fun read(id: Long): ContactLocalFields? = db.withTransaction {
        if (isActive()) readCurrent(id) else null
    }

    suspend fun save(base: ContactLocalFields, edit: ContactLocalEdit): LocalFieldsSaveResult = mutex.withLock {
        accounts.withSelectionLock { commit(base, edit) }
    }

    /** Runs a confirmed contact edit on the same transaction and account boundary as manual editing. */
    suspend fun <T> withCurrentContact(
        base: ContactLocalFields,
        unavailable: T,
        apply: suspend (ContactLocalFields) -> T,
    ): T = mutex.withLock {
        accounts.withSelectionLock {
            db.withTransaction {
                if (!isActive()) return@withTransaction unavailable
                val current = readCurrent(base.contactId) ?: return@withTransaction unavailable
                if (current.identity != base.identity) return@withTransaction unavailable
                apply(current).also { if (!isActive()) throw ContactEditAccountChanged() }
            }
        }
    }

    /** Called inside [withCurrentContact] after the caller has verified its full preview baseline. */
    suspend fun applyConfirmedLocalEdit(current: ContactLocalFields, edit: ContactLocalEdit) {
        when (edit) {
            is ContactLocalEdit.Region -> saveRegion(current, edit)
            is ContactLocalEdit.Species -> saveSpecies(current.contactId, edit.value)
        }
    }

    private suspend fun commit(base: ContactLocalFields, edit: ContactLocalEdit): LocalFieldsSaveResult =
        db.withTransaction<LocalFieldsSaveResult> {
            if (!isActive()) return@withTransaction LocalFieldsSaveResult.Unavailable
            val current = readCurrent(base.contactId) ?: return@withTransaction LocalFieldsSaveResult.Unavailable
            if (current.identity != base.identity || !edit.matches(base, current)) {
                Log.d(TAG, "本机字段编辑基线已变化")
                return@withTransaction LocalFieldsSaveResult.Conflict(current)
            }
            when (edit) {
                is ContactLocalEdit.Region -> saveRegion(current, edit)
                is ContactLocalEdit.Species -> saveSpecies(current.contactId, edit.value)
            }
            if (!isActive()) throw ContactEditAccountChanged()
            val saved = checkNotNull(readCurrent(base.contactId))
            if (!isActive()) throw ContactEditAccountChanged()
            LocalFieldsSaveResult.Saved(saved)
        }.also { result ->
            if (result is LocalFieldsSaveResult.Saved) Log.d(TAG, "联系人本机字段事务已提交")
        }

    private suspend fun readCurrent(id: Long): ContactLocalFields? {
        val contact = contacts.getContactById(id) ?: return null
        val definitions = fields.getAllFieldsOnce().filter { it.fieldKey == COUNTRY || it.fieldKey == REGION }
        val rows = values.getFieldValuesByContactOnce(id).sortedBy(ContactFieldValue::id)
        val country = part(COUNTRY, definitions, rows)
        val region = part(REGION, definitions, rows)
        val path = metadata.get(regionPathKey(id))
        return ContactLocalFields(
            contactId = id,
            identity = ContactLocalIdentity(contact.createTime, metadata.get(LocalContactMetadata.EDITOR_GENERATION)),
            country = country,
            region = region,
            pathRecord = path,
            verifiedPath = verifiedPath(id, country, region, path),
            speciesRecord = metadata.get(LocalContactMetadata.speciesKey(id)),
        )
    }

    private fun part(key: String, definitions: List<ContactField>, rows: List<ContactFieldValue>): LocalRegionPart {
        val matching = definitions.filter { it.fieldKey == key }.sortedBy(ContactField::id)
        val byId = matching.associateBy(ContactField::id)
        return LocalRegionPart(matching, rows.mapNotNull { row ->
            row.fieldId?.let(byId::get)?.let { LocalRegionRow(row, it) }
        })
    }

    private suspend fun saveRegion(current: ContactLocalFields, edit: ContactLocalEdit.Region) {
        val now = System.currentTimeMillis()
        val countryChange = apply(current, current.country, edit.country, now)
        val regionChange = apply(current, current.region, edit.region, now)
        if (!countryChange && !regionChange && edit.path.isEmpty()) return
        val key = regionPathKey(current.contactId)
        if (edit.path.isEmpty()) metadata.delete(key)
        else {
            val updated = checkNotNull(readCurrent(current.contactId))
            val regionName = updated.region.rows.singleOrNull()?.value?.value
            val countryName = updated.country.rows.singleOrNull()?.value?.value
            check(pathMatches(countryName, regionName, edit.path))
            val stamp = pathStamp(updated.contactId, updated.country, updated.region)
            metadata.put(SyncStateEntity(key, stamp + edit.path.joinToString("\n")))
        }
        if (countryChange || regionChange) contacts.touchContactFields(current.contactId, now)
    }

    private suspend fun apply(
        current: ContactLocalFields,
        part: LocalRegionPart,
        edit: LocalRegionEdit,
        now: Long,
    ): Boolean {
        if (edit.clearAll) {
            require(edit.rows.isEmpty() && part.rows.all(LocalRegionRow::editable))
            part.rows.forEach { values.deleteFieldValue(it.value) }
            return part.rows.isNotEmpty()
        }
        val byId = part.rows.associateBy { it.value.id }
        var changed = false
        for ((id, newValue) in edit.rows) {
            if (id == null) {
                require(part.rows.isEmpty() && !newValue.isNullOrBlank())
                val definition = requireNotNull(part.insertDefinition)
                values.insertFieldValue(ContactFieldValue(contactId = current.contactId, fieldId = definition.id, value = newValue))
            } else {
                val row = byId.getValue(id)
                require(row.editable)
                when {
                    newValue == null -> values.deleteFieldValue(row.value)
                    newValue == row.value.value -> continue
                    else -> {
                        require(newValue.isNotBlank())
                        values.updateFieldValue(row.value.copy(value = newValue, updateTime = maxOf(now, row.value.updateTime + 1)))
                    }
                }
            }
            changed = true
        }
        return changed
    }

    private suspend fun saveSpecies(id: Long, value: String?) {
        val key = LocalContactMetadata.speciesKey(id)
        if (value == null) metadata.delete(key)
        else {
            require(value.isNotBlank())
            metadata.put(SyncStateEntity(key, "${UUID.randomUUID()}\n$value"))
        }
    }

    private fun pathStamp(id: Long, country: LocalRegionPart, region: LocalRegionPart): String {
        val records = listOf(country, region).map { part ->
            part.rows.map { row -> listOf(row.value.id, row.definition.id, row.value.createTime, row.value.updateTime, row.value.value) }
        }
        return "v2:${gson.toJson(listOf(id, records))}\n"
    }

    private fun verifiedPath(
        id: Long,
        country: LocalRegionPart,
        region: LocalRegionPart,
        saved: String?,
    ): List<String> {
        if (saved == null) return emptyList()
        val parent = country.rows.singleOrNull()?.value ?: return emptyList()
        val child = region.rows.singleOrNull()?.value ?: return emptyList()
        val stamp = pathStamp(id, country, region)
        val legacyStamp = "${child.id}:${child.updateTime}\n"
        val keys = when {
            saved.startsWith(stamp) -> saved.removePrefix(stamp).lines()
            // Old records have no country stamp. Accept a canonical domestic country with the matching root code.
            parent.value.trim() in CountryCatalog.ALL && saved.startsWith(legacyStamp) -> saved.removePrefix(legacyStamp).lines()
            else -> return emptyList()
        }
        return keys.takeIf { pathMatches(parent.value, child.value, it) }.orEmpty()
    }

    private fun pathMatches(country: String?, region: String?, keys: List<String>): Boolean {
        val code = country?.let(CountryCatalog::domesticAdcode) ?: return false
        return keys.size > 1 && keys.first().substringBefore(':') == code &&
            keys.last().substringAfter(':', "") == region
    }

    private fun regionPathKey(id: Long) = "local/region-path/$id"

    private companion object {
        const val TAG = "ContactLocalFieldsRepositoryTester"
        const val COUNTRY = "country"
        const val REGION = "region"
    }
}

internal class ContactEditAccountChanged : IllegalStateException()

internal data class ContactLocalIdentity(val createdAt: Long, val restoreGeneration: String?)

internal data class ContactLocalFields(
    val contactId: Long,
    val identity: ContactLocalIdentity,
    val country: LocalRegionPart,
    val region: LocalRegionPart,
    val pathRecord: String?,
    val verifiedPath: List<String>,
    val speciesRecord: String?,
) {
    val species: String? get() = speciesRecord?.substringAfter('\n')

    val regionSummary: String?
        get() = (country.rows + region.rows).map { it.value.value }
            .filter(String::isNotBlank).joinToString("\n").ifEmpty { null }
}

internal data class LocalRegionPart(val definitions: List<ContactField>, val rows: List<LocalRegionRow>) {
    val insertDefinition: ContactField? get() = definitions.firstOrNull { it.isSystem && it.isEnabled }
}

internal data class LocalRegionRow(val value: ContactFieldValue, val definition: ContactField) {
    val editable: Boolean get() = definition.isSystem && definition.isEnabled
}

/** Omitted entries keep their original bytes. A null value clears one real row; a null ID inserts. */
internal data class LocalRegionEdit(val rows: Map<Long?, String?> = emptyMap(), val clearAll: Boolean = false)

internal sealed interface ContactLocalEdit {
    data class Region(val country: LocalRegionEdit, val region: LocalRegionEdit, val path: List<String>) : ContactLocalEdit
    data class Species(val value: String?) : ContactLocalEdit

    fun matches(before: ContactLocalFields, current: ContactLocalFields): Boolean = when (this) {
        is Region -> before.country == current.country && before.region == current.region && before.pathRecord == current.pathRecord
        is Species -> before.speciesRecord == current.speciesRecord
    }
}

internal sealed interface LocalFieldsSaveResult {
    data class Saved(val fields: ContactLocalFields) : LocalFieldsSaveResult
    data class Conflict(val latest: ContactLocalFields) : LocalFieldsSaveResult
    data object Unavailable : LocalFieldsSaveResult
}
