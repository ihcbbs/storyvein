package io.legado.app.data.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "ai_book_memory")
data class AiBookMemory(
    @PrimaryKey val bookUrl: String,
    val bookName: String = "",
    val memoryJson: String = "{}",
    val processedChapterIndex: Int = -1,
    val processedChapterTitle: String? = null,
    val updatedAt: Long = 0,
    val model: String = ""
)
