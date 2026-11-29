package top.mcxiafeng.badger.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TodoDao {
    @Query("SELECT * FROM todos ORDER BY createdAt ASC, id ASC")
    fun observeAll(): Flow<List<TodoEntity>>

    @Query("SELECT * FROM todos ORDER BY createdAt ASC, id ASC")
    suspend fun getAll(): List<TodoEntity>

    @Query("SELECT * FROM todos WHERE id = :id")
    suspend fun getById(id: String): TodoEntity?

    @Query("SELECT COUNT(*) FROM todos")
    suspend fun count(): Int

    @Upsert
    suspend fun upsertAll(items: List<TodoEntity>)

    @Upsert
    suspend fun upsert(item: TodoEntity)

    @Query("DELETE FROM todos WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: Collection<String>)

    @Query("DELETE FROM todos")
    suspend fun deleteAll()

    @Query("SELECT * FROM todo_types ORDER BY createTime ASC")
    fun observeTypes(): Flow<List<TodoTypeEntity>>

    @Query("SELECT * FROM todo_types ORDER BY createTime ASC")
    suspend fun getTypes(): List<TodoTypeEntity>

    @Upsert
    suspend fun upsertTypes(types: List<TodoTypeEntity>)

    @Upsert
    suspend fun upsertType(type: TodoTypeEntity)

    @Query("DELETE FROM todo_types WHERE id IN (:ids)")
    suspend fun deleteTypesByIds(ids: Collection<String>)

    @Query("SELECT * FROM todo_sort WHERE id = 1")
    suspend fun getSort(): TodoSortEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSort(preference: TodoSortEntity)
}
