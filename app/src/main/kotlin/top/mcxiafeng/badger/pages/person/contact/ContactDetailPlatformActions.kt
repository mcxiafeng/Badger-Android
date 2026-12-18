package top.mcxiafeng.badger.pages.person.contact

import android.content.Context
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.ContactFieldDisplay
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.domain.platformNicknameOrNull
import top.mcxiafeng.badger.network.ContactNetworkResolver
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.utils.BILIBILI_HEADERS
import top.mcxiafeng.badger.utils.Methods

/**
 * 联系人详情页里会改变联系人的三段操作：同步某个平台的资料、删除平台、同步某个联系方式。
 * 它们由详情页触发，在页面给定的协程作用域里执行，结果通过 [ContactDetailViewModel] 写回。
 */

/** 平台头像的请求头：B 站图床需要 Referer，其他来源不需要。 */
internal fun avatarHeaders(url: String): Map<String, String>? =
    if (url.contains("hdslb.com") || url.contains("bilibili.com")) BILIBILI_HEADERS else null

/**
 * 平台信息的「同步信息」：点击直接同步昵称与头像，不做二次确认。
 * 网络解析到的值优先，其次用平台已有的值；两者都没有时提示没有可同步的内容。
 */
internal fun syncPlatformInfo(
    scope: CoroutineScope,
    context: Context,
    viewModel: ContactDetailViewModel,
    contactId: Long,
    platformInfo: Pair<String, PlatformEntry>?,
    onAvatarSyncChanged: (Boolean) -> Unit,
    onAvatarReplaced: () -> Unit,
) {
    if (platformInfo == null) {
        Log.w(PAGE_TAG, "platformSyncAction: selectedPlatform is null, aborting")
        return
    }
    val (platformName, entry) = platformInfo
    scope.launch {
        try {
            applyPlatformSync(context, viewModel, contactId, platformName, entry, onAvatarSyncChanged, onAvatarReplaced)
        } catch (e: Exception) {
            Log.e(PAGE_TAG, "同步失败", e)
            onAvatarSyncChanged(false)
            Toast.makeText(context, "同步失败", Toast.LENGTH_SHORT).show()
        }
    }
}

private suspend fun applyPlatformSync(
    context: Context,
    viewModel: ContactDetailViewModel,
    contactId: Long,
    platformName: String,
    entry: PlatformEntry,
    onAvatarSyncChanged: (Boolean) -> Unit,
    onAvatarReplaced: () -> Unit,
) {
    val resolveResult = withContext(Dispatchers.IO) {
        try {
            val content = entry.jumpLink.ifBlank { entry.value ?: "" }
            val contactType = FIELD_DEF_MAP[platformName]?.contactType
            ContactNetworkResolver.getResultInfo(content, mutableMapOf(), type = contactType)
        } catch (e: Exception) {
            Log.w(PAGE_TAG, "平台信息解析失败", e)
            null
        }
    }
    val resolvedName = platformNicknameOrNull(platformName, resolveResult?.nickname, entry)
    val savedName = platformNicknameOrNull(platformName, entry.displayName, entry)
    val resolvedAvatar = resolveResult?.avatarUrl?.takeIf { it.isNotBlank() }
    if (resolvedName != null || resolvedAvatar != null) {
        viewModel.addOrUpdatePlatform(contactId, platformName, entry.copy(
            displayName = resolvedName ?: savedName,
            avatarUrl = resolvedAvatar ?: entry.avatarUrl
        ))
    }
    val freshContact = viewModel.getContactById(contactId) ?: return
    val newName = resolvedName ?: savedName
    val avatarToUse = resolvedAvatar ?: entry.avatarUrl
    var avatarPath: String? = null
    if (!avatarToUse.isNullOrBlank()) {
        onAvatarSyncChanged(true)
        avatarPath = withContext(Dispatchers.IO) {
            downloadAndSaveAvatar(avatarToUse, context, contactId, avatarHeaders(avatarToUse))
        }
        onAvatarSyncChanged(false)
    }
    var updated = freshContact
    if (newName != null) updated = updated.copy(name = newName)
    if (avatarPath != null) updated = updated.copy(avatarPath = avatarPath)
    if (newName != null || avatarPath != null) {
        updated = updated.copy(updateTime = System.currentTimeMillis())
        viewModel.updateContact(updated)
        onAvatarReplaced()
        Toast.makeText(context, "同步成功", Toast.LENGTH_SHORT).show()
        Log.d(PAGE_TAG, "Sync success for $platformName: name=${updated.name}")
    } else {
        Toast.makeText(context, "未获取到可同步的信息", Toast.LENGTH_SHORT).show()
    }
}

/**
 * 删除一个平台。如果联系人头像取自被删的平台，就换成其余平台中第一个带头像的，
 * 换不到时清除头像。
 */
internal fun deletePlatformAndRefreshAvatar(
    scope: CoroutineScope,
    context: Context,
    viewModel: ContactDetailViewModel,
    contactId: Long,
    deletedEntry: Pair<String, PlatformEntry>,
    onRefresh: () -> Unit,
) {
    val platformKey = deletedEntry.first
    scope.launch(Dispatchers.IO) {
        viewModel.removePlatform(contactId, platformKey)
        val freshContact = viewModel.getContactById(contactId) ?: return@launch
        val avatarWasDeleted = deletedEntry.second.avatarUrl != null && freshContact.avatarUrl == deletedEntry.second.avatarUrl
        if (!freshContact.avatarPath.isNullOrBlank() && avatarWasDeleted) {
            val (avatarPath, avatarUrl) = replacementAvatar(context, viewModel, contactId, freshContact)
            viewModel.updateContact(freshContact.copy(
                avatarPath = avatarPath,
                avatarUrl = avatarUrl,
                updateTime = System.currentTimeMillis()
            ))
        }
        viewModel.reloadContact(contactId)
    }
    onRefresh()
}

/** 返回删除平台后联系人应该使用的头像；本地旧头像文件不再需要时一并删除。 */
private suspend fun replacementAvatar(
    context: Context,
    viewModel: ContactDetailViewModel,
    contactId: Long,
    contact: Contact,
): Pair<String?, String?> {
    val fallbackUrl = viewModel.getContactPlatforms(contactId).firstOrNull { !it.avatarUrl.isNullOrBlank() }?.avatarUrl
    val newPath = fallbackUrl?.let { downloadAndSaveAvatar(it, context, contactId, avatarHeaders(it)) }
    if (newPath != null) return newPath to fallbackUrl
    Methods.deleteAvatarFile(contact.avatarPath)
    return null to null
}

/**
 * 同步某个联系方式的资料：解析出昵称与头像后写回联系人。解析不到时提示无法获取。
 * 返回是否发起了同步。
 */
internal fun syncFieldInfo(
    scope: CoroutineScope,
    context: Context,
    viewModel: ContactDetailViewModel,
    contactId: Long,
    field: ContactFieldDisplay?,
    onAvatarSyncChanged: (Boolean) -> Unit,
    onAvatarReplaced: () -> Unit,
): Boolean {
    onAvatarSyncChanged(true)
    val fieldKey = field?.fieldKey
    if (field == null || fieldKey == null) {
        Log.w(PAGE_TAG, "syncFieldInfo: 字段或字段键为空，取消同步")
        onAvatarSyncChanged(false)
        return false
    }
    scope.launch {
        try {
            val resolved = viewModel.resolvePlatformForField(fieldKey, field.value)
            if (resolved == null) {
                onAvatarSyncChanged(false)
                Toast.makeText(context, "无法获取该平台信息", Toast.LENGTH_SHORT).show()
                return@launch
            }
            var avatarPath: String? = null
            val avatarUrl = resolved.avatarUrl
            if (avatarUrl != null) {
                avatarPath = withContext(Dispatchers.IO) {
                    downloadAndSaveAvatar(avatarUrl, context, contactId, avatarHeaders(avatarUrl))
                }
            }
            viewModel.applySyncResult(contactId, resolved.name, avatarPath)
            onAvatarReplaced()
            onAvatarSyncChanged(false)
        } catch (e: Exception) {
            Log.e(PAGE_TAG, "同步失败", e)
            onAvatarSyncChanged(false)
            Toast.makeText(context, "同步失败", Toast.LENGTH_SHORT).show()
        }
    }
    return true
}

/** 沿用详情页原有的日志标记，方便按页面筛选日志。 */
private const val PAGE_TAG = "ContactDetailPage"
