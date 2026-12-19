package io.legado.app.data.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "ai_catchup_state")
data class AiCatchupState(
    @PrimaryKey val bookUrl: String,
    val runId: Long = 0,
    val status: String = IDLE,
    val startChapterIndex: Int = 0,
    val targetChapterIndex: Int = -1,
    val nextChapterIndex: Int = 0,
    val completedChapters: Int = 0,
    val totalChapters: Int = 0,
    val skippedChapters: Int = 0,
    val lastError: String? = null,
    val updatedAt: Long = 0
) {
    companion object {
        const val IDLE = "idle"
        const val RUNNING = "running"
        const val PAUSED = "paused"
        const val COMPLETED = "completed"
        const val FAILED = "failed"
    }
}
