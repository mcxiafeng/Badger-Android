package top.mcxiafeng.badger.data.todo

import android.content.Context
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.gson.Gson
import com.google.gson.JsonParser
import dagger.hilt.android.scopes.ViewModelScoped
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.ContactDao
import top.mcxiafeng.badger.data.TodoDao
import top.mcxiafeng.badger.data.TodoEntity
import top.mcxiafeng.badger.data.TodoSortEntity
import top.mcxiafeng.badger.data.TodoTypeEntity
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.data.account.AccountScopedContext

/**
 * 待办仓库。数据存放在账号空间的 Room 数据库（todos/todo_types/todo_sort 表），
 * 云端 todo/todoType 根在同步事务中直接读写同一批表；旧版 JSON 文件在首次加载时
 * 一次性导入后保留原样作为排查副本。跨仓库实例的互斥与旧实现一致。
 */
@ViewModelScoped
class LocalTodoRepository @Inject constructor(
    @AccountScopedContext private val context: Context,
    private val dao: TodoDao,
    private val contacts: ContactDao,
) {
    private val shared = sharedStore(spaceKey())
    val items = shared.items.asStateFlow()
    internal val types = shared.types.asStateFlow()
    internal val sort = shared.sort.asStateFlow()

    suspend fun load(): Unit = access {
        withContext(Dispatchers.IO) { TodoFileImport.importOnce(context.filesDir, dao) }
        val current = dao.getAll().map { it.toModel() }
        val customTypes = dao.getTypes().map { it.toModel() }
        val sort = dao.getSort()?.toPreference() ?: legacySort(context)
        val ids = validContactIds()
        val safe = current.map { cleanLinks(it, ids) }
        if (safe != current) dao.upsertAll(safe.map { it.toEntity() })
        shared.types.value = TodoType.presets + customTypes
        shared.sort.value = sort
        shared.items.value = safe
        TodoReminderScheduler.sync(context, emptyList(), safe)
        Log.d(TAG, "Loaded and checked task associations; count=${safe.size}")
    }

    /**
     * 让内存列表与提醒跟随 Room：云同步（WorkspaceApplier）直接写 todos/todo_types 表后，
     * 界面无需等下次页面重载即可反映远端待办，并按新数据重排提醒；本机写入亦触发但值相等时跳过。
     * 绑定到调用方生命周期作用域（通常是 ViewModel），作用域结束即停止观察。
     */
    internal fun bindReactive(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            dao.observeAll().collect { rows ->
                val ids = validContactIds()
                val models = rows.map { cleanLinks(it.toModel(), ids) }
                shared.mutex.withLock {
                    val previous = shared.items.value
                    if (models != previous) {
                        shared.items.value = models
                        TodoReminderScheduler.sync(context, previous, models)
                        Log.d(TAG, "待办列表跟随 Room 更新；count=${models.size}")
                    }
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            dao.observeTypes().collect { rows ->
                val next = TodoType.presets + rows.map { it.toModel() }
                shared.mutex.withLock { if (shared.types.value != next) shared.types.value = next }
            }
        }
    }

    /** A new task has no original. Updates compare the original editor snapshot under the lock. */
    suspend fun save(todo: LocalTodo, original: LocalTodo? = null): Unit = access {
        require(todo.id.isNotBlank() && todo.title.isNotBlank()) { "请填写待办标题" }
        val scheduleError = todoScheduleError(todo.date, todo.time, todo.reminder)
        require(scheduleError == null) { checkNotNull(scheduleError) }
        val ids = validContactIds()
        val current = dao.getAll().map { cleanLinks(it.toModel(), ids) }
        val latest = current.find { it.id == todo.id }
        val expected = original?.let { cleanLinks(it, ids) }
        if (latest != expected || (original != null && latest == null)) {
            Log.d(TAG, "Rejected stale task editor")
            throw TodoConflictException()
        }
        val knownTypes = TodoType.presets + dao.getTypes().map { it.toModel() }
        val typeId = todo.typeId.takeIf { id -> id.isNotEmpty() && knownTypes.any { it.id == id } }.orEmpty()
        val candidate = todo.copy(title = todo.title.trim(), typeId = typeId)
        val safe = cleanLinks(candidate, ids)
        val changed = if (latest != null && safe != latest) safe.modified() else safe
        dao.upsert(changed.toEntity())
        val next = if (latest == null) current + changed else current.map { if (it.id == changed.id) changed else it }
        shared.items.value = next
        TodoReminderScheduler.sync(context, current, next)
        Log.d(TAG, "Saved task; create=${original == null}")
    }

    suspend fun toggle(id: String) = mutate { current, _, _ ->
        if (current.none { it.id == id }) throw TodoConflictException()
        Log.d(TAG, "Toggling task completion")
        current.map { if (it.id == id) it.copy(completed = !it.completed).modified() else it }
    }

    internal suspend fun setSortMode(mode: TodoSortMode): Unit = access {
        publishSort(dao.getSort()?.toPreference()?.copy(mode = mode) ?: TodoSortPreference(mode))
        Log.d(TAG, "Saved task sort mode: $mode")
    }

    internal suspend fun saveManualOrder(order: List<String>): Unit = access {
        val current = dao.getAll().map { it.toModel() }
        // Retain tasks added since editing began and omit tasks that have since been removed.
        val ids = current.inManualOrder(order).map { it.id }
        publishSort((dao.getSort()?.toPreference() ?: TodoSortPreference()).copy(mode = TodoSortMode.MANUAL, manualOrder = ids))
        Log.d(TAG, "Committed manual task order; count=${ids.size}")
    }

    private suspend fun publishSort(preference: TodoSortPreference) {
        dao.putSort(TodoSortEntity(mode = preference.mode.name,
            manualOrder = Gson().toJson(preference.manualOrder)))
        shared.sort.value = preference
    }

    private fun LocalTodo.modified() = copy(updatedAt = maxOf(System.currentTimeMillis(), (updatedAt ?: createdAt) + 1L))

    suspend fun delete(id: String) = mutate { current, _, _ ->
        Log.d(TAG, "Deleting task; exists=${current.any { it.id == id }}")
        current.filterNot { it.id == id }
    }

    internal suspend fun deleteAll(ids: Set<String>) = mutate { current, _, _ ->
        Log.d(TAG, "Deleting selected tasks atomically; requested=${ids.size}; existing=${current.count { it.id in ids }}")
        current.filterNot { it.id in ids }
    }

    internal suspend fun saveType(type: TodoType, original: TodoType? = null) = mutateTypes { current ->
        val name = type.name.trim()
        require(name.isNotEmpty() && !type.isPreset && type.color in 0xFF000000..0xFFFFFFFF)
        if (current.find { it.id == type.id } != original) throw TodoTypeConflictException()
        if ((TodoType.presets + current).any { it.id != type.id && it.name.equals(name, true) }) {
            throw TodoTypeConflictException("已有同名待办类型")
        }
        if (original == null) current + type.copy(name = name)
        else current.map { if (it.id == type.id) type.copy(name = name) else it }
    }

    internal suspend fun deleteTypes(types: List<TodoType>) = mutateTypes { current ->
        types.forEach { type -> if (current.find { it.id == type.id } != type) throw TodoTypeConflictException() }
        val ids = types.map { it.id }.toSet()
        Log.d(TAG, "Deleting task types; count=${ids.size}")
        current.filterNot { it.id in ids }
    }

    private suspend fun mutateTypes(change: (List<TodoType>) -> List<TodoType>): Unit = access {
        val current = dao.getTypes().map { it.toModel() }
        val next = change(current)
        dao.upsertTypes(next.map { it.toEntity() })
        dao.deleteTypesByIds(current.map { it.id }.toSet() - next.map { it.id }.toSet())
        shared.types.value = TodoType.presets + next
    }

    private suspend fun mutate(
        change: (List<LocalTodo>, Set<Long>, Unit) -> List<LocalTodo>,
    ) = access {
        val ids = validContactIds()
        val current = dao.getAll().map { cleanLinks(it.toModel(), ids) }
        val next = change(current, ids, Unit)
        commit(current, next)
    }

    private suspend fun commit(previous: List<LocalTodo>, next: List<LocalTodo>) {
        val previousIds = previous.map { it.id }.toSet()
        val nextById = next.associateBy { it.id }
        dao.upsertAll(next.map { it.toEntity() })
        dao.deleteByIds(previousIds - nextById.keys)
        shared.items.value = next
        TodoReminderScheduler.sync(context, previous, next)
    }

    private suspend fun validContactIds(): Set<Long> =
        contacts.getAllContacts().first().asSequence().map { it.id }.filter { it > 0 }.toSet()

    private fun cleanLinks(todo: LocalTodo, ids: Set<Long>): LocalTodo =
        todo.copy(contactIds = todo.contactIds.filter { it in ids }.distinct())

    private fun spaceKey(): String = AccountContext.find(context)?.scope?.key
        ?: error("待办仓库必须绑定固定的账号空间")

    private suspend fun <T> access(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        shared.mutex.withLock {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e(TAG, "Local task operation failed; keeping stored data", error)
                throw error
            }
        }
    }

    private class SharedStore {
        val mutex = Mutex()
        val items = MutableStateFlow<List<LocalTodo>>(emptyList())
        val types = MutableStateFlow(TodoType.presets)
        val sort = MutableStateFlow(TodoSortPreference())
    }

    companion object {
        private const val TAG = "LocalTodoRepositoryTester"
        private val stores = ConcurrentHashMap<String, SharedStore>()

        private fun sharedStore(key: String) = stores.getOrPut(key) { SharedStore() }
        internal fun reminderMutex(key: String): Mutex = sharedStore(key).mutex
    }
}

internal class TodoTypeConflictException(message: String = "待办类型已被修改或删除") : IllegalStateException(message)

internal fun TodoEntity.toModel() = LocalTodo(
    id = id, title = title, note = note, date = date, place = place,
    contactIds = Gson().fromJson(contactIds, Array<Long>::class.java)?.toList().orEmpty(),
    completed = completed, createdAt = createdAt,
    associationGeneration = "",
    time = time,
    reminder = reminderDaysBefore?.let { days -> reminderTime?.let { time -> TodoReminder(days, time) } },
    typeId = typeId,
    updatedAt = updatedAt,
)

internal fun LocalTodo.toEntity() = TodoEntity(
    id = id, title = title, note = note, date = date, place = place, time = time,
    completed = completed, createdAt = createdAt,
    reminderDaysBefore = reminder?.daysBefore, reminderTime = reminder?.time,
    typeId = typeId, updatedAt = updatedAt,
    contactIds = Gson().toJson(contactIds),
)

internal fun TodoTypeEntity.toModel() = TodoType(id, name, color)
internal fun TodoType.toEntity() = TodoTypeEntity(id, name, color, 0L)

internal fun TodoSortEntity.toPreference() = TodoSortPreference(
    mode = TodoSortMode.entries.find { it.name == mode } ?: TodoSortMode.SCHEDULED,
    manualOrder = runCatching { Gson().fromJson(manualOrder, Array<String>::class.java)?.toList().orEmpty() }
        .getOrDefault(emptyList()),
)

/** Legacy JSON sort file, read only when the Room row has never been written. */
internal fun legacySort(context: Context): TodoSortPreference = try {
    val file = java.io.File(context.filesDir, TodoFileStore.SORT_FILE)
    if (!file.exists()) TodoSortPreference() else run {
        val contents = file.readText().trim()
        if (!contents.startsWith("{")) TodoSortPreference(
            mode = TodoSortMode.entries.find { it.name == contents } ?: TodoSortMode.SCHEDULED)
        else run {
            val root = JsonParser.parseString(contents).asJsonObject
            val order = root.getAsJsonArray("manualOrder").map { it.asString }
            TodoSortPreference(
                TodoSortMode.entries.find { it.name == root.get("mode").asString } ?: TodoSortMode.SCHEDULED, order)
        }
    }
} catch (error: Exception) {
    Log.e("LocalTodoRepositoryTester", "旧版排序文件读取失败，按默认排序处理", error)
    TodoSortPreference()
}
