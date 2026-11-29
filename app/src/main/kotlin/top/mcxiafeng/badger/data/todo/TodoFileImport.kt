package top.mcxiafeng.badger.data.todo

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import top.mcxiafeng.badger.data.MY_CONTACT_ID
import top.mcxiafeng.badger.data.TodoDao
import top.mcxiafeng.badger.data.TodoSortEntity
import top.mcxiafeng.badger.data.TodoTypeEntity

/**
 * 旧版 JSON 待办文件的一次性导入。导入后文件保留（不删），防止迁移缺陷丢数据；
 * 再次加载时以 Room 数据为准，不重复导入。
 */
internal object TodoFileImport {
    private const val TAG = "TodoFileImportTester"
    private const val IMPORT_FLAG = "badger_local_todo_imported"

    suspend fun importOnce(filesDir: File, dao: TodoDao) {
        val flag = File(filesDir, IMPORT_FLAG)
        if (flag.exists()) return
        val store = TodoFileStore(filesDir)
        val imported = runCatching {
            val todos = store.readAll()
            val types = runCatching { store.readTypes() }.getOrElse { error ->
                Log.e(TAG, "旧版类型文件损坏，跳过类型导入", error); emptyList()
            }
            val sort = runCatching { store.readSort() }.getOrElse { error ->
                Log.e(TAG, "旧版排序文件损坏，按默认排序导入", error); TodoSortPreference()
            }
            Triple(todos, types, sort)
        }.getOrElse { error ->
            Log.e(TAG, "旧版待办文件损坏，保留文件等待人工处理；本次不导入", error)
            writeFlag(flag)
            return
        }
        val (todos, types, sort) = imported
        if (todos.isNotEmpty() || types.isNotEmpty()) {
            // 已有 Room 数据（例如同步写入）时不覆盖，仅补齐 Room 缺少的行。
            val existing = dao.getAll().map { it.id }.toSet()
            val existingTypes = dao.getTypes().map { it.id }.toSet()
            dao.upsertAll(todos.filter { it.id !in existing }.map { it.toEntity() })
            dao.upsertTypes(types.filter { it.id !in existingTypes }.map { it.toEntity() })
            Log.d(TAG, "Imported legacy tasks; total=${todos.size}, new=${todos.count { it.id !in existing }}")
        }
        if (dao.getSort() == null) {
            dao.putSort(TodoSortEntity(mode = sort.mode.name, manualOrder = Gson().toJson(sort.manualOrder)))
        }
        writeFlag(flag)
    }

    private fun writeFlag(flag: File) {
        runCatching { flag.writeText("1") }
            .onFailure { Log.e(TAG, "无法写入导入标记，下次启动会重试导入", it) }
    }
}

/** 旧版待办文件读取，仅供一次性导入；仓库业务读写已迁移到 Room。 */
internal class TodoFileStore(directory: File) {
    private val file = AtomicFile(File(directory, FILE_NAME))
    private val generationFile = AtomicFile(File(directory, GENERATION_FILE))
    private val typesFile = AtomicFile(File(directory, TYPES_FILE))
    private val sortFile = AtomicFile(File(directory, SORT_FILE))
    private val gson = Gson()
    val key: String = file.baseFile.canonicalPath

    fun readSort(): TodoSortPreference {
        if (!exists(sortFile)) return TodoSortPreference()
        val contents = sortFile.readFully().decodeToString().trim()
        if (!contents.startsWith("{")) return TodoSortPreference(mode = sortMode(contents))
        val root = JsonParser.parseString(contents).asJsonObject
        val order = root.getAsJsonArray("manualOrder").map { it.asString }
        return TodoSortPreference(sortMode(root.string("mode")), order)
    }

    private fun sortMode(name: String) = TodoSortMode.entries.find { it.name == name } ?: TodoSortMode.SCHEDULED

    fun readTypes(): List<TodoType> {
        if (!exists(typesFile)) return emptyList()
        val root = JsonParser.parseString(typesFile.readFully().decodeToString()).asJsonArray
        val types = root.map {
            val value = it.asJsonObject
            TodoType(value.string("id"), value.string("name"), value.get("color").asLong).also { type ->
                require(!type.isPreset && type.id.isNotBlank() && type.name.isNotBlank())
            }
        }
        require(types.distinctBy { it.id }.size == types.size)
        return types
    }

    fun generation(): String = if (exists(generationFile)) {
        generationFile.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
    } else ""

    /** 全量读取旧版文件；解析失败抛异常由调用方决定保留策略。 */
    fun readAll(): List<LocalTodo> {
        if (!exists(file)) return emptyList()
        val generation = generation()
        val root = file.openRead().bufferedReader(Charsets.UTF_8).use { JsonParser.parseReader(it) }
        require(root.isJsonArray) { "待办文件内容无效" }
        val records = root.asJsonArray.map { element ->
            require(element.isJsonObject) { "待办数据不完整" }
            parse(element.asJsonObject, generation)
        }
        require(records.map { it.id }.distinct().size == records.size) { "待办编号重复" }
        Log.d(TAG, "Read legacy tasks; count=${records.size}")
        return records
    }

    private fun parse(value: JsonObject, generation: String): LocalTodo {
        val id = value.string("id")
        val title = value.string("title")
        val date = value.string("date")
        val time = value.string("time")
        val reminder = value.get("reminder")?.takeUnless { it.isJsonNull }
            ?.asJsonObject?.let { TodoReminder(it.get("daysBefore").asLong, it.string("time")) }
        require(id.isNotBlank() && title.isNotBlank()) { "待办数据不完整" }
        require(todoScheduleError(date, time, reminder) == null)
        val ids = value.get("contactIds")?.takeUnless { it.isJsonNull }?.asJsonArray
            ?.map { it.asString.toLong() }?.filter { it > 0 || it == MY_CONTACT_ID }?.distinct().orEmpty()
        return LocalTodo(
            id = id, title = title, note = value.string("note"), date = date,
            place = value.string("place"), time = time, reminder = reminder,
            contactIds = if (value.string("associationGeneration") == generation) ids else emptyList(),
            completed = value.get("completed")?.takeUnless { it.isJsonNull }?.asBoolean ?: false,
            createdAt = value.get("createdAt")?.takeUnless { it.isJsonNull }?.asLong ?: 0L,
            updatedAt = value.get("updatedAt")?.takeUnless { it.isJsonNull }?.asLong,
            associationGeneration = generation,
            typeId = value.string("typeId"),
        )
    }

    private fun JsonObject.string(key: String): String {
        val value = get(key)?.takeUnless { it.isJsonNull } ?: return ""
        require(value.isJsonPrimitive && value.asJsonPrimitive.isString) { "待办字段格式无效" }
        return value.asString
    }

    private fun exists(target: AtomicFile): Boolean =
        target.baseFile.exists() || File(target.baseFile.path + ".bak").exists()

    companion object {
        private const val TAG = "TodoFileStoreTester"
        const val FILE_NAME = "badger_local_todos.json"
        const val GENERATION_FILE = "badger_local_todo_contact_generation"
        private const val TYPES_FILE = "badger_local_todo_types.json"
        const val SORT_FILE = "badger_local_todo_sort"
    }
}
