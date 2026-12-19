package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import io.legado.app.data.entities.AiBookMemory

@Dao
interface AiBookMemoryDao {

    @Query("SELECT * FROM ai_book_memory WHERE bookUrl = :bookUrl LIMIT 1")
    suspend fun get(bookUrl: String): AiBookMemory?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(memory: AiBookMemory)

    @Query("DELETE FROM ai_book_memory WHERE bookUrl = :bookUrl")
    suspend fun delete(bookUrl: String)

    @Query("DELETE FROM ai_book_memory")
    suspend fun clear()
}
