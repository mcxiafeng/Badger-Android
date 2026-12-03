package top.mcxiafeng.badger.domain

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.network.ContactNetworkResolver
import top.mcxiafeng.badger.network.PlatformIdExtractor
import top.mcxiafeng.badger.network.adapter.PlatformAdapterRegistry
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.ocr.buildPlatformLink
import javax.inject.Inject

private const val TAG = "ResolvePlatformEntryUseCaseTester"

class ResolvePlatformEntryUseCase @Inject constructor() {
    fun canFetchProfile(key: String): Boolean = FIELD_DEF_MAP[PlatformIdExtractor.normalizeToKey(key)]
        ?.contactType?.let { PlatformAdapterRegistry.getAdapter(it)?.canSync } == true

    suspend operator fun invoke(key: String, entry: PlatformEntry): PlatformEntry? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val normalized = PlatformIdExtractor.normalizeToKey(key)
        val type = FIELD_DEF_MAP[normalized]?.contactType ?: return@withContext null
        val content = entry.originalLink?.takeIf(String::isNotBlank)
            ?: entry.jumpLink.takeIf(String::isNotBlank)
            ?: entry.value?.takeIf(String::isNotBlank)?.let { buildPlatformLink(normalized, it).ifBlank { it } }
            ?: return@withContext null
        Log.d(TAG, "获取平台资料: platform=$normalized, knownAccount=${!entry.value.isNullOrBlank()}")
        val result = ContactNetworkResolver.getResultInfo(content, mutableMapOf(), type)
        currentCoroutineContext().ensureActive()
        if (result == null) return@withContext null
        val account = result.contactMap.entries.firstOrNull {
            PlatformIdExtractor.normalizeToKey(it.key) == normalized
        }?.value?.takeIf(String::isNotBlank)
        val knownAccount = entry.value?.takeIf(String::isNotBlank)
        if (knownAccount != null && account != null && !knownAccount.equals(account, ignoreCase = true)) {
            Log.w(TAG, "丢弃账号不匹配的资料: platform=$normalized")
            return@withContext null
        }
        val value = knownAccount ?: account ?: return@withContext null
        val resolved = entry.copy(value = value,
            jumpLink = if (knownAccount != null) entry.jumpLink else buildPlatformLink(normalized, value),
            displayName = entry.displayName?.takeIf(String::isNotBlank)
                ?: platformNicknameOrNull(normalized, result.nickname, entry.copy(value = value)),
            avatarUrl = entry.avatarUrl?.takeIf(String::isNotBlank) ?: result.avatarUrl.takeIf(String::isNotBlank))
        Log.d(TAG, "资料获取结束: platform=$normalized, nickname=${!resolved.displayName.isNullOrBlank()}, avatar=${!resolved.avatarUrl.isNullOrBlank()}")
        resolved
    }
}
