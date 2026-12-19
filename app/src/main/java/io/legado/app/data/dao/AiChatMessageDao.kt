package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import io.legado.app.data.entities.AiChatEntity

@Dao
interface AiChatMessageDao {

    @Query("SELECT * FROM ai_chat_messages WHERE bookUrl = :bookUrl ORDER BY id ASC")
    suspend fun getMessages(bookUrl: String): List<AiChatEntity>

    @Insert
    suspend fun insert(message: AiChatEntity): Long

    @Query("DELETE FROM ai_chat_messages WHERE bookUrl = :bookUrl")
    suspend fun clear(bookUrl: String)

    @Query("DELETE FROM ai_chat_messages")
    suspend fun clearAll()
}
