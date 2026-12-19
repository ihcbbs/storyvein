package io.legado.app.ui.ai

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.ai.AiCatchupManager
import io.legado.app.ai.AiMemoryCharacter
import io.legado.app.ai.AiMemoryCodec
import io.legado.app.ai.AiMemoryDocument
import io.legado.app.ai.AiMemoryLocation
import io.legado.app.ai.AiMemoryRelationship
import io.legado.app.base.BaseActivity
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiCatchupState
import io.legado.app.databinding.ActivityAiMemoryBinding
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AiMemoryActivity : BaseActivity<ActivityAiMemoryBinding>() {

    override val binding by viewBinding(ActivityAiMemoryBinding::inflate)
    private var bookUrl: String = ""
    private var bookName: String = ""
    private var pollJob: Job? = null
    private var lastSignature: Int? = null

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        bookUrl = intent.getStringExtra(EXTRA_BOOK_URL).orEmpty()
        bookName = intent.getStringExtra(EXTRA_BOOK_NAME).orEmpty()
        if (bookUrl.isBlank()) {
            toastOnUi(R.string.ai_memory_book_missing)
            finish()
            return
        }
        binding.btnCatchup.setOnClickListener { onCatchupClicked() }
        binding.btnPause.setOnClickListener { pauseCatchup() }
        binding.btnChat.setOnClickListener { openChat() }
        binding.btnReset.setOnClickListener { confirmReset() }
    }

    override fun onResume() {
        super.onResume()
        pollJob?.cancel()
        pollJob = lifecycleScope.launch {
            while (isActive) {
                refreshUi()
                delay(1000)
            }
        }
    }

    override fun onPause() {
        pollJob?.cancel()
        super.onPause()
    }

    private suspend fun refreshUi() {
        val book = appDb.bookDao.getBook(bookUrl)
        val memory = appDb.aiBookMemoryDao.get(bookUrl)
        val state = appDb.aiCatchupStateDao.get(bookUrl)
        val signature = listOf(
            book?.durChapterIndex,
            memory?.updatedAt,
            memory?.memoryJson?.hashCode(),
            state
        ).hashCode()
        if (signature == lastSignature) return
        lastSignature = signature

        bookName = book?.name ?: bookName
        binding.tvMemoryBook.text = getString(R.string.ai_memory_book, bookName)
        val document = AiMemoryCodec.parseDocument(memory?.memoryJson)
        renderMemory(document, memory?.processedChapterIndex ?: -1, memory?.processedChapterTitle)
        renderCatchup(book?.durChapterIndex ?: -1, memory?.processedChapterIndex ?: -1, state)
        if (book == null) {
            binding.tvCatchupDetail.setText(R.string.ai_memory_book_missing)
            binding.btnCatchup.isEnabled = false
            binding.btnPause.isEnabled = false
            binding.btnChat.isEnabled = false
        } else {
            binding.btnChat.isEnabled = true
        }
    }

    private fun renderMemory(
        document: AiMemoryDocument,
        processedChapterIndex: Int,
        processedChapterTitle: String?
    ) {
        binding.tvMemoryStatus.text = if (processedChapterIndex >= 0) {
            getString(
                R.string.ai_memory_status_processed,
                processedChapterIndex + 1,
                processedChapterTitle.orEmpty()
            )
        } else {
            getString(R.string.ai_memory_status_none)
        }
        binding.tvSummary.text = document.summary.ifBlank {
            getString(R.string.ai_memory_empty_summary)
        }
        binding.tvFacts.text = if (document.keyFacts.isEmpty()) {
            getString(R.string.ai_memory_empty_facts)
        } else {
            document.keyFacts.joinToString("\n") { "• $it" }
        }
        binding.tvCharacters.text = formatCharacters(document.characters)
        binding.tvLocations.text = formatLocations(document.locations)
        binding.tvRelations.text = if (document.relationships.isEmpty()) {
            getString(R.string.ai_memory_empty_relations)
        } else {
            formatRelationships(document.relationships)
        }
        if (document.relationships.isEmpty()) {
            binding.graphRelationships.isVisible = false
        } else {
            binding.graphRelationships.isVisible = true
            binding.graphRelationships.setData(document.characters, document.relationships)
        }
    }

    private fun renderCatchup(
        readChapterIndex: Int,
        processedChapterIndex: Int,
        state: AiCatchupState?
    ) {
        val hasRemaining = readChapterIndex > processedChapterIndex
        binding.pbCatchup.progress = 0
        binding.tvCatchupNote.text = ""
        binding.btnPause.isEnabled = true
        when (state?.status) {
            AiCatchupState.RUNNING -> {
                binding.tvCatchupDetail.text = getString(
                    R.string.ai_memory_catchup_running,
                    state.completedChapters,
                    state.totalChapters
                )
                binding.pbCatchup.progress = progressPercent(state)
                binding.tvCatchupNote.text = state.lastError.orEmpty()
                binding.btnCatchup.isVisible = false
                binding.btnPause.isVisible = true
                binding.btnPause.isEnabled = true
            }

            AiCatchupState.PAUSED -> {
                binding.tvCatchupDetail.text = getString(
                    R.string.ai_memory_catchup_paused,
                    state.completedChapters,
                    state.totalChapters
                )
                binding.pbCatchup.progress = progressPercent(state)
                binding.tvCatchupNote.text = state.lastError.orEmpty()
                showCatchupButton(hasRemaining, R.string.ai_memory_catchup_resume)
            }

            AiCatchupState.FAILED -> {
                binding.tvCatchupDetail.text = getString(
                    R.string.ai_memory_catchup_failed,
                    state.lastError ?: getString(R.string.ai_generic_failed)
                )
                binding.pbCatchup.progress = progressPercent(state)
                showCatchupButton(hasRemaining, R.string.ai_memory_catchup_retry)
            }

            AiCatchupState.COMPLETED -> {
                binding.tvCatchupDetail.text = getString(
                    R.string.ai_memory_catchup_completed,
                    state.completedChapters
                )
                binding.pbCatchup.progress = if (state.totalChapters > 0) 100 else 0
                binding.tvCatchupNote.text = state.lastError.orEmpty()
                showCatchupButton(hasRemaining, R.string.ai_memory_catchup_resume)
            }

            else -> {
                binding.tvCatchupDetail.setText(
                    if (hasRemaining) R.string.ai_memory_catchup_idle
                    else R.string.ai_memory_catchup_no_remaining
                )
                showCatchupButton(hasRemaining, R.string.ai_memory_catchup_button)
            }
        }
    }

    private fun showCatchupButton(enabled: Boolean, textRes: Int) {
        binding.btnCatchup.isVisible = true
        binding.btnCatchup.isEnabled = enabled
        binding.btnCatchup.setText(if (enabled) textRes else R.string.ai_memory_catchup_done)
        binding.btnPause.isVisible = false
    }

    private fun progressPercent(state: AiCatchupState): Int {
        if (state.totalChapters <= 0) return 0
        return ((state.completedChapters.toFloat() / state.totalChapters) * 100f)
            .toInt()
            .coerceIn(0, 100)
    }

    private fun formatCharacters(items: List<AiMemoryCharacter>): String {
        if (items.isEmpty()) return getString(R.string.ai_memory_empty_characters)
        return items.joinToString("\n\n") { character ->
            val meta = listOfNotNull(
                character.role.takeIf { it.isNotBlank() }?.let { "身份：$it" },
                character.aliases.take(4).joinToString("、").takeIf { it.isNotBlank() }
                    ?.let { "别名：$it" },
                character.status.takeIf { it.isNotBlank() }?.let { "状态：$it" },
                character.faction.takeIf { it.isNotBlank() }?.let { "势力：$it" },
                character.location.takeIf { it.isNotBlank() }?.let { "位置：$it" }
            ).joinToString("；")
            buildString {
                append("• ").append(character.name)
                if (meta.isNotBlank()) append("（").append(meta).append("）")
                if (character.description.isNotBlank()) {
                    append("\n  ").append(character.description)
                }
            }
        }
    }

    private fun formatRelationships(items: List<AiMemoryRelationship>): String =
        items.joinToString("\n") { relation ->
            val details = listOfNotNull(
                relation.description.takeIf { it.isNotBlank() },
                relation.status.takeIf { it.isNotBlank() }?.let { "状态：$it" }
            ).joinToString("；")
            buildString {
                append("• ").append(relation.from).append(" · ")
                    .append(relation.type).append(" · ").append(relation.to)
                if (details.isNotBlank()) append("：").append(details)
            }
        }

    private fun formatLocations(items: List<AiMemoryLocation>): String {
        if (items.isEmpty()) return getString(R.string.ai_memory_empty_locations)
        return items.joinToString("\n\n") { location ->
            val meta = listOfNotNull(
                location.kind.takeIf { it.isNotBlank() }?.let { "类型：$it" },
                location.parent.takeIf { it.isNotBlank() }?.let { "上级地点：$it" }
            ).joinToString("；")
            buildString {
                append("• ").append(location.name)
                if (meta.isNotBlank()) append("（").append(meta).append("）")
                if (location.description.isNotBlank()) {
                    append("\n  ").append(location.description)
                }
            }
        }
    }

    private fun onCatchupClicked() {
        ensureAiConfigured { confirmCatchup() }
    }

    private fun confirmCatchup() {
        lifecycleScope.launch {
            val book = appDb.bookDao.getBook(bookUrl)
            if (book == null) {
                val message = getString(R.string.ai_memory_book_missing)
                binding.tvCatchupDetail.text = message
                toastOnUi(message)
                return@launch
            }
            val memory = appDb.aiBookMemoryDao.get(bookUrl)
            val processed = memory?.processedChapterIndex ?: -1
            val target = book.durChapterIndex
            val total = target - processed
            if (total <= 0) {
                toastOnUi(R.string.ai_memory_catchup_no_remaining)
                return@launch
            }
            AlertDialog.Builder(this@AiMemoryActivity)
                .setTitle(R.string.ai_memory_catchup_confirm_title)
                .setMessage(
                    getString(
                        R.string.ai_memory_catchup_confirm_message,
                        processed + 2,
                        target + 1,
                        total
                    )
                )
                .setPositiveButton(R.string.ai_memory_catchup_confirm) { _, _ ->
                    startCatchup()
                }
                .setNegativeButton(R.string.ai_cancel, null)
                .show()
        }
    }

    private fun startCatchup() {
        lifecycleScope.launch {
            binding.btnCatchup.isEnabled = false
            runCatching {
                AiCatchupManager.start(this@AiMemoryActivity, bookUrl)
            }.onFailure { throwable ->
                val message = getString(
                    R.string.ai_memory_catchup_start_failed,
                    throwable.message ?: getString(R.string.ai_generic_failed)
                )
                binding.tvCatchupNote.text = message
                toastOnUi(message)
            }
            lastSignature = null
            refreshUi()
        }
    }

    private fun pauseCatchup() {
        lifecycleScope.launch {
            runCatching {
                AiCatchupManager.pause(this@AiMemoryActivity, bookUrl)
            }.onFailure { throwable ->
                toastOnUi(throwable.message ?: getString(R.string.ai_generic_failed))
            }.onSuccess {
                toastOnUi(R.string.ai_memory_catchup_paused_toast)
            }
            lastSignature = null
            refreshUi()
        }
    }

    private fun confirmReset() {
        AlertDialog.Builder(this)
            .setTitle(R.string.ai_memory_reset_title)
            .setMessage(R.string.ai_memory_reset_message)
            .setPositiveButton(R.string.ai_memory_reset_confirm) { _, _ -> resetMemory() }
            .setNegativeButton(R.string.ai_cancel, null)
            .show()
    }

    private fun resetMemory() {
        lifecycleScope.launch {
            try {
                AiCatchupManager.reset(this@AiMemoryActivity, bookUrl)
                toastOnUi(R.string.ai_memory_reset_done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = getString(
                    R.string.ai_memory_reset_failed,
                    e.message ?: getString(R.string.ai_generic_failed)
                )
                toastOnUi(message)
            }
            lastSignature = null
            refreshUi()
        }
    }

    private fun openChat() {
        startActivity(
            Intent(this, AiChatActivity::class.java)
                .putExtra(AiChatActivity.EXTRA_BOOK_URL, bookUrl)
                .putExtra(AiChatActivity.EXTRA_BOOK_NAME, bookName)
        )
    }

    companion object {
        const val EXTRA_BOOK_URL = "bookUrl"
        const val EXTRA_BOOK_NAME = "bookName"
    }
}
