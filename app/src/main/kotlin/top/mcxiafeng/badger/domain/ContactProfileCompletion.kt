package top.mcxiafeng.badger.domain

import android.util.Log
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.ai.AiTagException
import top.mcxiafeng.badger.ai.AiTagGenerator
import top.mcxiafeng.badger.ai.AiTagGenerator.AuthorizationTarget
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.repository.CompletionTarget
import top.mcxiafeng.badger.data.repository.ContactCompletionStore
import top.mcxiafeng.badger.data.repository.ContactProfileChanges
import top.mcxiafeng.badger.data.repository.ProfileUpdate
import top.mcxiafeng.badger.network.NetworkResolveResult
import top.mcxiafeng.badger.network.PlatformIdExtractor
import top.mcxiafeng.badger.network.adapter.PlatformAdapterRegistry
import top.mcxiafeng.badger.ocr.AiOcrConfig
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.ocr.MAINLAND_PHONE
import javax.inject.Inject

private const val TAG = "ContactProfileCompletionTester"

/** 扫码和新增平台共用。QQ 文件导入仍只遵循导入回执上的单批选择。 */
@ViewModelScoped
class ContactProfileCompletion @Inject constructor(
    sessions: ProfileCompletionSessions,
    account: AccountScope,
    private val store: ContactCompletionStore,
    private val resolver: ResolvePlatformEntryUseCase,
    private val tags: AiTagGenerator,
) : ContactProfileChanges {
    internal val session = sessions.forAccount(account)
    val enabled = session.enabled
    val hasRemovals = store.hasRemovals

    suspend fun allowRefill() = store.allowRefill { check(session.isCurrent()) }

    override fun invalidate(contactId: Long) = session.invalidate(contactId)

    override suspend fun saved(contactId: Long, entries: Map<String, PlatformEntry>) {
        if (entries.isNotEmpty()) return afterSave(contactId, entries, newContact = false)
        if (contactId <= 0 || !session.canOffer()) return
        try {
            val target = store.capture(contactId, emptyMap(), false) ?: return
            val grant = tags.authorizationTarget()
            if (!session.allowLocal()) return
            // 本机字段要赶在编辑器返回前可见。云端打标单独排队，不阻塞导航。
            val bio = store.apply(target, emptyList(), session::checkActive) ?: return
            if (grant != null) session.submit(contactId) { applyTags(target, bio, grant) }
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            Log.d(TAG, "已取消本机资料补全")
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            Log.e(TAG, "自介已保存，补全失败，类型=${failure.javaClass.simpleName}")
        }
    }

    suspend fun afterSave(
        contactId: Long, entries: Map<String, PlatformEntry>, newContact: Boolean,
        resolved: List<NetworkResolveResult> = emptyList(),
    ) {
        if (contactId <= 0 || !session.canOffer()) return
        try {
            val supported = entries.filter { (key, entry) ->
                val account = entry.value?.takeIf { it.isNotBlank() } ?: return@filter false
                !MAINLAND_PHONE.matches(account) && policy(key)?.accepts?.invoke(account) == true
            }
            if (entries.isNotEmpty() && supported.isEmpty()) return
            val target = store.capture(contactId, supported, newContact) ?: return
            val cached = target.accounts.associate { it.id to it.cachedProfile(resolved) }
            val grant = tags.authorizationTarget()
            session.submit(contactId) { complete(target, cached, grant) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            Log.e(TAG, "联系人已保存，未能预约补全，类型=${failure.javaClass.simpleName}")
        }
    }

    private fun policy(key: String) = FIELD_DEF_MAP[PlatformIdExtractor.normalizeToKey(key)]?.contactType
        ?.let { PlatformAdapterRegistry.getAdapter(it)?.automaticProfile }

    private fun ContactPlatform.cachedProfile(results: List<NetworkResolveResult>): ResolvedPlatformProfile? {
        val key = PlatformIdExtractor.normalizeToKey(platformKey)
        val type = FIELD_DEF_MAP[key]?.contactType ?: return null
        val result = results.firstOrNull { result ->
            result.type == type && result.contactMap.any { (field, account) ->
                PlatformIdExtractor.normalizeToKey(field) == key && account.equals(value, ignoreCase = true)
            }
        } ?: return null
        return ResolvedPlatformProfile(PlatformEntry(value = value, displayName = result.nickname,
            avatarUrl = result.avatarUrl), result.description)
    }

    private suspend fun complete(
        target: CompletionTarget, cached: Map<Long, ResolvedPlatformProfile?>, grant: AuthorizationTarget?,
    ) {
        val profiles = target.accounts.mapNotNull { account ->
            session.checkActive()
            if (!store.current(target, account)) return@mapNotNull null
            val profile = cached[account.id] ?: lookup(account)
            account.toUpdate(profile)
        }
        val bio = store.apply(target, profiles, session::checkActive) ?: return
        if (grant != null) applyTags(target, bio, grant)
    }

    private suspend fun lookup(account: ContactPlatform): ResolvedPlatformProfile? {
        if (!account.displayName.isNullOrBlank() && !account.avatarUrl.isNullOrBlank() &&
            policy(account.platformKey)?.hasIntroduction != true) return null
        session.checkActive()
        return try {
            // 仅传已核对的账号，不转发原链接的追踪参数或本地备注。
            resolver.resolveProfile(account.platformKey, PlatformEntry(value = account.value))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            session.checkActive()
            Log.e(TAG, "单个平台不可用，继续其他资料，类型=${error.javaClass.simpleName}")
            null
        }
    }

    private fun ContactPlatform.toUpdate(result: ResolvedPlatformProfile?): ProfileUpdate {
        val descriptor = checkNotNull(policy(platformKey))
        val id = checkNotNull(value)
        val verified = result?.takeIf { id.equals(it.entry.value, ignoreCase = true) }
        val incoming = verified?.entry ?: PlatformEntry(value = id)
        val name = platformNicknameOrNull(platformKey, incoming.displayName, incoming)
            ?.takeIf { !it.equals(id, ignoreCase = true) && it.length <= MAX_NICKNAME && it.none(Char::isISOControl) }
        val avatar = descriptor.avatar(id, incoming.avatarUrl) ?: descriptor.avatar(id, avatarUrl)
        val bio = if (descriptor.hasIntroduction) verified?.signature?.let(::selfIntroduction) else null
        return ProfileUpdate(this, PlatformEntry(value = id, displayName = name, avatarUrl = avatar), bio)
    }

    private suspend fun applyTags(target: CompletionTarget, bio: String, authorization: AuthorizationTarget) {
        session.checkActive()
        val job = currentCoroutineContext().job
        val listener = AiOcrConfig.observeAiTagRevocations { key -> if (key == session.key) job.cancel() }
        try {
            if (authorization != tags.authorizationTarget()) return
            val existing = store.tagCatalog(target, bio) ?: return
            session.checkActive()
            val candidates = try {
                tags.suggestAuthorized(bio, existing, authorization)
            } catch (error: AiTagException) {
                session.checkActive()
                Log.w(TAG, "标签服务不可用，仅匹配已有标签")
                withContext(Dispatchers.Default) { tags.fallbackLocal(bio, existing) }
            }
            if (candidates.isEmpty() || authorization != tags.authorizationTarget()) return
            store.applyTags(target, bio, candidates, session::checkActive)
        } finally {
            listener.close()
        }
    }

    private companion object {
        const val MAX_NICKNAME = 128
        const val MAX_INTRO_LENGTH = 2048
        val introductionMarker = Regex("(?im)^(?:自我介绍|自介|个人简介|关于我|about me)\\s*[:：]|^(?:我叫|我是|I am |I'm )")
        val unsupported = Regex("[\\p{Cc}&&[^\\n\\t]]|[\\x{1F000}-\\x{1FAFF}\\uFE0F\\u200D]")

        fun selfIntroduction(text: String): String? {
            if (text.length > MAX_INTRO_LENGTH) return null
            return unsupported.replace(text, "").trim().takeIf { introductionMarker.containsMatchIn(it) }
        }
    }
}
