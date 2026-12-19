package io.legado.app.data.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "ai_cache",
    indices = [
        Index(value = ["bookUrl", "chapterIndex"]),
        Index(value = ["kind"])
    ]
)
data class AiCache(
    @PrimaryKey val cacheKey: String,
    val bookUrl: String,
    val chapterIndex: Int,
    val kind: String,
    val content: String,
    val model: String,
    val createdAt: Long
)
