package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import io.legado.app.data.entities.AiCatchupState

@Dao
interface AiCatchupStateDao {

    @Query("SELECT * FROM ai_catchup_state WHERE bookUrl = :bookUrl LIMIT 1")
    suspend fun get(bookUrl: String): AiCatchupState?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: AiCatchupState)

    @Query(
        """UPDATE ai_catchup_state
        SET nextChapterIndex = :nextChapterIndex,
            completedChapters = :completedChapters,
            skippedChapters = :skippedChapters,
            lastError = :lastError,
            updatedAt = :updatedAt
        WHERE bookUrl = :bookUrl AND runId = :runId AND status = 'running'"""
    )
    suspend fun updateProgress(
        bookUrl: String,
        runId: Long,
        nextChapterIndex: Int,
        completedChapters: Int,
        skippedChapters: Int,
        lastError: String?,
        updatedAt: Long
    ): Int

    @Query(
        """UPDATE ai_catchup_state
        SET status = 'paused', updatedAt = :updatedAt
        WHERE bookUrl = :bookUrl AND status = 'running'"""
    )
    suspend fun pauseRunning(bookUrl: String, updatedAt: Long): Int

    @Query(
        """UPDATE ai_catchup_state
        SET status = 'paused', updatedAt = :updatedAt
        WHERE bookUrl = :bookUrl AND runId = :runId AND status = 'running'"""
    )
    suspend fun markStopped(bookUrl: String, runId: Long, updatedAt: Long): Int

    @Query(
        """UPDATE ai_catchup_state
        SET status = 'failed', lastError = :message, updatedAt = :updatedAt
        WHERE bookUrl = :bookUrl AND runId = :runId AND status = 'running'"""
    )
    suspend fun markFailed(
        bookUrl: String,
        runId: Long,
        message: String,
        updatedAt: Long
    ): Int

    @Query(
        """UPDATE ai_catchup_state
        SET status = 'completed',
            nextChapterIndex = :nextChapterIndex,
            completedChapters = :totalChapters,
            lastError = :note,
            updatedAt = :updatedAt
        WHERE bookUrl = :bookUrl AND runId = :runId AND status = 'running'"""
    )
    suspend fun markCompleted(
        bookUrl: String,
        runId: Long,
        nextChapterIndex: Int,
        totalChapters: Int,
        note: String?,
        updatedAt: Long
    ): Int

    @Query("DELETE FROM ai_catchup_state WHERE bookUrl = :bookUrl")
    suspend fun delete(bookUrl: String)

    @Query("DELETE FROM ai_catchup_state")
    suspend fun clear()
}
