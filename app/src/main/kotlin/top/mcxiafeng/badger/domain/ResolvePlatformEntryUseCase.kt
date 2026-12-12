package top.mcxiafeng.badger.domain

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.network.ContactNetworkResolver
import top.mcxiafeng.badger.network.PlatformIdExtractor
import top.mcxiafeng.badger.network.PlatformNetworkMethods
import top.mcxiafeng.badger.network.adapter.PlatformAdapterRegistry
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.ocr.buildPlatformLink
import javax.inject.Inject

private const val TAG = "ResolvePlatformEntryUseCaseTester"

data class ResolvedPlatformProfile(val entry: PlatformEntry, val signature: String?)

class ResolvePlatformEntryUseCase @Inject constructor() {
    fun canFetchProfile(key: String): Boolean = FIELD_DEF_MAP[PlatformIdExtractor.normalizeToKey(key)]
        ?.contactType?.let { PlatformAdapterRegistry.getAdapter(it)?.canSync } == true

    /** 原入口保留手动资料、仅解析出账号的结果以及适配器提供的备用头像。 */
    suspend operator fun invoke(key: String, entry: PlatformEntry): PlatformEntry? {
        currentCoroutineContext().ensureActive()
        val normalized = PlatformIdExtractor.normalizeToKey(key)
        val content = entry.lookupContent(normalized) ?: return null
        val fetched = lookup(normalized, entry, content)?.entry ?: return null
        return fetched.copy(
            displayName = entry.displayName?.takeIf(String::isNotBlank) ?: fetched.displayName,
            avatarUrl = entry.avatarUrl?.takeIf(String::isNotBlank) ?: fetched.avatarUrl
        )
    }

    /** 只返回本次取得的资料。QQ 仅使用明确号码，忽略原始链接和已有个人资料。 */
    suspend fun resolveProfile(key: String, entry: PlatformEntry): ResolvedPlatformProfile? {
        currentCoroutineContext().ensureActive()
        val normalized = PlatformIdExtractor.normalizeToKey(key)
        if (!canFetchProfile(normalized)) return null
        val profile = if (normalized == "qq") {
            val number = entry.value?.takeIf(PlatformNetworkMethods::isValidQqNumber) ?: run {
                Log.d(TAG, "跳过缺少有效号码的 QQ 资料查询")
                return null
            }
            val fetched = lookup(normalized, PlatformEntry(value = number), number) ?: return null
            fetched.copy(entry = fetched.entry.copy(
                displayName = fetched.entry.displayName?.takeUnless { it == number },
                avatarUrl = fetched.entry.avatarUrl?.takeUnless { it == PlatformNetworkMethods.qqFallbackAvatarUrl(number) }
            ))
        } else {
            val content = entry.lookupContent(normalized) ?: return null
            lookup(normalized, entry, content) ?: return null
        }
        if (profile.entry.displayName == null && profile.entry.avatarUrl == null && profile.signature == null) {
            Log.d(TAG, "未取得可用的平台资料")
            return null
        }
        return profile
    }

    private fun PlatformEntry.lookupContent(normalized: String): String? =
        originalLink?.takeIf(String::isNotBlank)
            ?: jumpLink.takeIf(String::isNotBlank)
            ?: value?.takeIf(String::isNotBlank)?.let { buildPlatformLink(normalized, it).ifBlank { it } }

    private suspend fun lookup(
        normalized: String,
        entry: PlatformEntry,
        content: String
    ): ResolvedPlatformProfile? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val type = FIELD_DEF_MAP[normalized]?.contactType ?: return@withContext null
        Log.d(TAG, "获取平台资料，类型=$type，已有账号=${!entry.value.isNullOrBlank()}")
        val result = ContactNetworkResolver.getResultInfo(content, mutableMapOf(), type)
        currentCoroutineContext().ensureActive()
        if (result == null || result.type != type) return@withContext null
        val account = result.contactMap.entries.firstOrNull {
            PlatformIdExtractor.normalizeToKey(it.key) == normalized
        }?.value?.takeIf(String::isNotBlank)
        val knownAccount = entry.value?.takeIf(String::isNotBlank)
        if (knownAccount != null && account != null && !knownAccount.equals(account, ignoreCase = true)) {
            Log.w(TAG, "丢弃账号不匹配的资料，类型=$type")
            return@withContext null
        }
        val value = knownAccount ?: account ?: return@withContext null
        val resolved = entry.copy(
            value = value,
            jumpLink = if (knownAccount != null) entry.jumpLink else buildPlatformLink(normalized, value),
            displayName = platformNicknameOrNull(normalized, result.nickname, entry.copy(value = value)),
            avatarUrl = result.avatarUrl.takeIf(String::isNotBlank)
        )
        val signature = result.description.trim().takeIf { it.isNotEmpty() && it != content && it != value }
        Log.d(TAG, "资料解析结束，类型=$type，取得昵称=${resolved.displayName != null}，取得签名=${signature != null}")
        ResolvedPlatformProfile(resolved, signature)
    }
}
