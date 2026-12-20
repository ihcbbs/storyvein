package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import io.legado.app.data.entities.AiMemoryCheckpoint
import kotlinx.coroutines.flow.Flow

@Dao
interface AiMemoryCheckpointDao {

    @Query(
        "SELECT * FROM ai_memory_checkpoints WHERE bookUrl = :bookUrl " +
            "ORDER BY endChapterIndex DESC, id DESC"
    )
    suspend fun getByBook(bookUrl: String): List<AiMemoryCheckpoint>

    @Query(
        "SELECT * FROM ai_memory_checkpoints WHERE bookUrl = :bookUrl " +
            "ORDER BY endChapterIndex DESC, id DESC"
    )
    fun observeByBook(bookUrl: String): Flow<List<AiMemoryCheckpoint>>

    @Insert
    suspend fun insert(checkpoint: AiMemoryCheckpoint): Long

    @Query("DELETE FROM ai_memory_checkpoints WHERE bookUrl = :bookUrl")
    suspend fun deleteByBook(bookUrl: String)

    @Query("DELETE FROM ai_memory_checkpoints WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM ai_memory_checkpoints")
    suspend fun clear()
}
