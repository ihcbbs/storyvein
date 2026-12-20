package io.legado.app.data.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 检查点之前的已读内容，保存为一个独立的历史分段。
 */
@Entity(
    tableName = "ai_memory_checkpoints",
    indices = [Index(value = ["bookUrl"])]
)
data class AiMemoryCheckpoint(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookUrl: String,
    val startChapterIndex: Int,
    val endChapterIndex: Int,
    val endChapterTitle: String = "",
    val memoryJson: String = "{}",
    val createdAt: Long = 0,
    val model: String = ""
)
