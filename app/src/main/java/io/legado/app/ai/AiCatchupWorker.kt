package io.legado.app.ai

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import io.legado.app.data.appDb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

class AiCatchupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val bookUrl = inputData.getString(KEY_BOOK_URL).orEmpty()
        val runId = inputData.getLong(KEY_RUN_ID, 0L)
        if (bookUrl.isBlank() || runId == 0L) return Result.failure()
        val book = appDb.bookDao.getBook(bookUrl) ?: return Result.failure()
        runCatching {
            setForeground(
                AiCatchupNotifications.foregroundInfo(
                    applicationContext,
                    bookUrl,
                    book.name
                )
            )
        }
        return try {
            AiCatchupRunner.run(bookUrl, runId)
            Result.success()
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                appDb.aiCatchupStateDao.markStopped(bookUrl, runId, System.currentTimeMillis())
            }
            throw e
        } catch (e: Exception) {
            withContext(NonCancellable) {
                appDb.aiCatchupStateDao.markFailed(
                    bookUrl = bookUrl,
                    runId = runId,
                    message = e.message ?: "AI 追赶失败，请稍后重试。",
                    updatedAt = System.currentTimeMillis()
                )
            }
            Result.failure()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val bookUrl = inputData.getString(KEY_BOOK_URL).orEmpty()
        val name = appDb.bookDao.getBook(bookUrl)?.name.orEmpty()
        return AiCatchupNotifications.foregroundInfo(applicationContext, bookUrl, name)
    }

    companion object {
        const val KEY_BOOK_URL = "book_url"
        const val KEY_RUN_ID = "run_id"
    }
}
