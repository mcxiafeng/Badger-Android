package top.mcxiafeng.badger.domain

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "ProfileCompletionSessionTester"
private const val ENABLED_KEY = "enabled"
private const val MAX_LOOKUPS = 2

/** 根页面与各个导航条目共享本次账号选择。切回同一账号也不会恢复旧任务。 */
@Singleton
class ProfileCompletionSessions @Inject constructor(
    private val accounts: AccountStore,
    @param:ApplicationContext private val context: Context,
) {
    private var current: ProfileCompletionSession? = null

    @Synchronized
    internal fun forAccount(account: AccountScope): ProfileCompletionSession {
        val version = accounts.selectionVersion.value
        current?.takeIf { it.version == version && it.key == account.key }?.let { return it }
        val session = ProfileCompletionSession(AccountContext(context, account), accounts, version)
        if (account.key == accounts.current().key) current = session
        return session
    }
}

internal class ProfileCompletionSession(
    context: AccountContext,
    private val accounts: AccountStore,
    val version: Long,
) {
    val key = context.scope.key
    private val prefs = context.getSharedPreferences("contact_completion", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tasks = Job(scope.coroutineContext[Job])
    private val permits = Semaphore(MAX_LOOKUPS)
    private val active = MutableStateFlow(prefs.getBoolean(ENABLED_KEY, false))
    private val asking = MutableStateFlow(false)
    val enabled = active.asStateFlow()
    val prompt = asking.asStateFlow()
    private data class Work(val contactId: Long, val run: suspend () -> Unit)
    private val pending = mutableListOf<Work>()
    private val running = mutableMapOf<Long, MutableSet<Job>>()

    init {
        scope.launch {
            if (isCurrent()) accounts.selectionVersion.first { it != version }
            synchronized(this@ProfileCompletionSession) {
                active.value = false
                asking.value = false
                pending.clear()
                scope.cancel()
                Log.d(TAG, "切换空间，丢弃待确认的补全并停止查询")
            }
        }
    }

    fun isCurrent() = version == accounts.selectionVersion.value && key == accounts.current().key
    fun canOffer() = isCurrent() && (active.value || !prefs.contains(ENABLED_KEY))

    suspend fun checkActive() {
        currentCoroutineContext().ensureActive()
        if (!isCurrent() || !active.value) throw CancellationException("Profile completion stopped")
    }

    suspend fun allowLocal(): Boolean {
        synchronized(this) {
            if (!isCurrent()) return false
            if (prefs.contains(ENABLED_KEY)) return active.value
            asking.value = true
            Log.d(TAG, "首次保存自介，等待确认本机补全")
        }
        asking.first { !it }
        return isCurrent() && active.value
    }

    @Synchronized
    fun submit(contactId: Long, task: suspend () -> Unit) {
        if (!isCurrent()) return
        val work = Work(contactId, task)
        when {
            active.value -> start(work)
            !prefs.contains(ENABLED_KEY) -> {
                pending.add(work)
                asking.value = true
                Log.d(TAG, "首次补全等待用户选择")
            }
            else -> Log.d(TAG, "已关闭自动补全，保留本机资料")
        }
    }

    @Synchronized
    fun invalidate(contactId: Long) {
        if (pending.removeAll { it.contactId == contactId } && pending.isEmpty()) asking.value = false
        running.remove(contactId)?.toList()?.forEach { it.cancel() }
        Log.d(TAG, "联系人资料变化，已取消关联的待处理任务")
    }

    @Synchronized
    fun choose(allow: Boolean) {
        if (!isCurrent()) return
        prefs.edit().putBoolean(ENABLED_KEY, allow).apply()
        active.value = allow
        asking.value = false
        if (allow) pending.forEach(::start) else tasks.cancelChildren()
        pending.clear()
        Log.d(TAG, "自动补全已调整，启用=$allow")
    }

    private fun start(work: Work) {
        val job = scope.launch(tasks, start = CoroutineStart.LAZY) {
            try {
                permits.withPermit {
                    checkActive()
                    work.run()
                }
            } catch (cancelled: CancellationException) {
                Log.d(TAG, "单次补全已取消")
                throw cancelled
            } catch (failure: Exception) {
                Log.e(TAG, "资料已保存，补全失败，类型=${failure.javaClass.simpleName}")
            }
        }
        val jobs = running.getOrPut(work.contactId) { mutableSetOf() }
        jobs.add(job)
        job.invokeOnCompletion {
            synchronized(this) {
                jobs.remove(job)
                if (jobs.isEmpty() && running[work.contactId] === jobs) running.remove(work.contactId)
            }
        }
        job.start()
    }
}
