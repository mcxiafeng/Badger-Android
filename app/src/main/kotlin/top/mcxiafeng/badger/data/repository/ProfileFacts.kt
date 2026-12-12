package top.mcxiafeng.badger.data.repository

import android.util.Log
import kotlinx.coroutines.flow.first
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactField
import top.mcxiafeng.badger.data.ContactFieldValue
import top.mcxiafeng.badger.data.CustomField
import top.mcxiafeng.badger.domain.ProfileFactExtractor

private const val TAG = "ProfileFactsTester"
private val speciesNames = setOf("种族", "种族（设定）", "种族(设定)")
private val locationKeys = setOf("country", "region")

internal fun ContactField.profileKey(): String? = when (fieldKey) {
    "gender", "birthday", "country", "region" -> fieldKey
    "species" -> fieldKey.takeIf { isSystem && fieldName in speciesNames }
    else -> null
}

internal fun CustomField.profileKey(): String? = "species".takeIf { fieldType == "text" && fieldName in speciesNames }

/** 调用方在当前账号的联系人锁、Room 事务内传入刚保存或重读的自介，并负责统一刷新联系人。 */
internal suspend fun AppDatabase.fillMissingProfileFacts(contact: Contact, introduction: String): Int {
    if (contact.id <= 0 || contact.bio != introduction || introduction.isBlank()) {
        Log.d(TAG, "缺少匹配的已保存自介，跳过补空")
        return 0
    }
    val facts = ProfileFactExtractor.extract(introduction)
    if (facts.isEmpty()) return 0
    val fields = contactFieldDao().getAllFieldsOnce()
    val custom = if ("species" in facts) customFieldDao().getAllCustomFields().first() else emptyList()
    val dao = contactFieldValueDao()
    val rows = dao.getFieldValuesByContactOnce(contact.id)
    val keys = if (facts.keys.any { it in locationKeys }) facts.keys + locationKeys else facts.keys
    val targets = keys.associateWith { key -> findTarget(key, fields, custom, rows) }
    val locationMatches = locationMatches(facts, fields, targets)
    var count = 0
    for ((key, value) in facts) {
        val target = targets[key] ?: continue
        if (key in locationKeys && !locationMatches) continue
        val row = target.current
        if (!row?.value.isNullOrBlank() || isProfileBlocked(contact, key)) continue
        if (row == null) {
            dao.insertFieldValue(ContactFieldValue(
                contactId = contact.id, fieldId = target.fieldId, customFieldId = target.customId, value = value,
            ))
        } else {
            dao.updateFieldValue(row.copy(value = value, updateTime = System.currentTimeMillis()))
        }
        count++
    }
    Log.d(TAG, "已补空=$count，跳过=${facts.size - count}")
    return count
}

private data class Target(val fieldId: Long?, val customId: Long?, val current: ContactFieldValue?)

/** 字段键和名称没有唯一索引。重复定义、禁用、类型不符、多条记录或双重关联均不能选第一条。 */
private fun findTarget(
    key: String, fields: List<ContactField>, custom: List<CustomField>, rows: List<ContactFieldValue>,
): Target? {
    val regular = fields.filter { it.fieldKey == key }
    val named = if (key == "species") custom.filter { it.fieldName in speciesNames } else emptyList()
    if (regular.size + named.size != 1) return null
    val field = regular.singleOrNull()
    val customField = named.singleOrNull()
    if (field != null && (!field.isEnabled || field.profileKey() != key)) return null
    if (customField != null && (!customField.isEnabled || customField.profileKey() != key)) return null
    val matches = rows.filter {
        (field != null && it.fieldId == field.id) || (customField != null && it.customFieldId == customField.id)
    }
    if (matches.size > 1) return null
    val row = matches.singleOrNull()
    if (row != null && (row.fieldId != field?.id || row.customFieldId != customField?.id)) return null
    return Target(field?.id, customField?.id, row)
}

private fun locationMatches(
    facts: Map<String, String>, fields: List<ContactField>, targets: Map<String, Target?>,
): Boolean {
    if (locationKeys.none { it in facts }) return true
    if (locationKeys.any { key -> targets[key] == null && (key in facts || fields.any { it.fieldKey == key }) }) return false
    val country = targets["country"]?.current?.value?.trim().orEmpty()
    val region = targets["region"]?.current?.value?.trim().orEmpty()
    // 旧地区可能还有精确区划路径。禁止用孤立的国家声明重新解释已有地区。
    if (region.isNotEmpty() && region != facts["region"]) return false
    if (country.isEmpty()) return true
    if ("country" in facts && country != facts["country"]) return false
    return facts["region"]?.let { ProfileFactExtractor.matchesRegion(country, it) } ?: true
}
