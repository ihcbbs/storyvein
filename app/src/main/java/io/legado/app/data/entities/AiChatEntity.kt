package io.legado.app.data.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "ai_chat_messages",
    indices = [Index(value = ["bookUrl"])]
)
data class AiChatEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookUrl: String,
    val role: String,
    val content: String,
    val createdAt: Long
)
