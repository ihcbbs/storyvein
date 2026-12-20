package io.legado.app.ui.ai

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.ai.AiCatchupManager
import io.legado.app.ai.AiConfigException
import io.legado.app.ai.AiConfigStore
import io.legado.app.ai.AiMemoryCodec
import io.legado.app.ai.AiMemoryDocument
import io.legado.app.ai.AiMemoryFormatter
import io.legado.app.ai.AiMemoryRepository
import io.legado.app.base.BaseActivity
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiBookMemory
import io.legado.app.data.entities.AiCatchupState
import io.legado.app.databinding.ActivityAiMemoryBinding
import io.legado.app.utils.dpToPx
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
    private var selectedCheckpointId: Long? = null
    private var synthesisRunning = false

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
        binding.btnSegments.setOnClickListener { showSegmentChooser() }
        binding.btnAddCheckpoint.setOnClickListener { onAddCheckpointClicked() }
        binding.btnReturnCurrent.setOnClickListener {
            selectedCheckpointId = null
            lastSignature = null
            lifecycleScope.launch { refreshUi() }
        }
        binding.btnSynthesize.setOnClickListener { onSynthesizeClicked() }
        binding.btnDeleteCheckpoint.setOnClickListener { onDeleteCheckpointClicked() }
        binding.btnRegenerateMemory.setOnClickListener { onRegenerateMemoryClicked() }
        binding.navProgress.setOnClickListener {
            if (selectedCheckpointId == null) {
                scrollToAnchor(binding.llCatchupCard)
            } else {
                binding.scrollMemory.smoothScrollTo(0, 0)
            }
        }
        binding.navSummary.setOnClickListener { scrollToAnchor(binding.tvSummaryHeading) }
        binding.navTimeline.setOnClickListener { scrollToAnchor(binding.tvTimelineHeading) }
        binding.navCharacters.setOnClickListener { scrollToAnchor(binding.tvCharactersHeading) }
        binding.navRelations.setOnClickListener { scrollToAnchor(binding.tvRelationsHeading) }
        binding.navLocations.setOnClickListener { scrollToAnchor(binding.tvLocationsHeading) }
        binding.navQuestions.setOnClickListener { scrollToAnchor(binding.tvQuestionsHeading) }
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
        val checkpoints = appDb.aiMemoryCheckpointDao.getByBook(bookUrl)
        if (selectedCheckpointId != null &&
            checkpoints.none { it.id == selectedCheckpointId }
        ) {
            selectedCheckpointId = null
        }
        val selected = checkpoints.firstOrNull { it.id == selectedCheckpointId }
        val state = appDb.aiCatchupStateDao.get(bookUrl)
        val signature = listOf(
            book?.durChapterIndex,
            memory?.updatedAt,
            memory?.memoryJson?.hashCode(),
            memory?.startChapterIndex,
            checkpoints,
            selectedCheckpointId,
            state
        ).hashCode()
        if (signature == lastSignature) return
        lastSignature = signature

        bookName = book?.name ?: bookName
        binding.tvMemoryBook.text = getString(R.string.ai_memory_book, bookName)
        val activeStart = memory?.startChapterIndex ?: 0
        val activeProcessed = memory?.processedChapterIndex ?: -1
        val activeHasProcessed = memory != null && activeProcessed >= activeStart
        val effectiveStart = if (memory != null) {
            AiCatchupManager.effectiveSegmentStart(bookUrl, memory)
        } else {
            0
        }
        val activeDocument = AiMemoryCodec.parseDocument(memory?.memoryJson)
        if (selected != null) {
            val document = AiMemoryCodec.parseDocument(selected.memoryJson)
            renderMemory(
                document,
                selected.endChapterIndex,
                selected.endChapterTitle,
                includeLegacyArcs = true
            )
            binding.tvSegmentScope.text = getString(
                R.string.ai_memory_segment_history,
                selected.startChapterIndex + 1,
                selected.endChapterIndex + 1
            )
            binding.llCatchupCard.isVisible = false
            binding.btnAddCheckpoint.isVisible = false
            binding.btnReturnCurrent.isVisible = true
            binding.btnSynthesize.isVisible = false
            binding.btnDeleteCheckpoint.isVisible = true
            binding.btnRegenerateMemory.isVisible = false
        } else {
            val document = activeDocument
            renderMemory(
                document,
                if (activeHasProcessed) activeProcessed else -1,
                if (activeHasProcessed) memory.processedChapterTitle else null
            )
            binding.tvSegmentScope.text = if (activeHasProcessed) {
                if (effectiveStart != activeStart) {
                    getString(
                        R.string.ai_memory_segment_broken,
                        activeStart + 1,
                        activeProcessed + 1,
                        effectiveStart + 1
                    )
                } else {
                    getString(
                        R.string.ai_memory_segment_current,
                        activeStart + 1,
                        activeProcessed + 1
                    )
                }
            } else {
                getString(R.string.ai_memory_segment_current_empty, activeStart + 1)
            }
            binding.llCatchupCard.isVisible = true
            binding.btnAddCheckpoint.isVisible = true
            binding.btnReturnCurrent.isVisible = false
            binding.btnDeleteCheckpoint.isVisible = false
            val hasPendingSynthesis = hasPendingSynthesis(document, activeProcessed)
            binding.btnSynthesize.isVisible = hasPendingSynthesis
            binding.btnSynthesize.isEnabled =
                hasPendingSynthesis &&
                    state?.status != AiCatchupState.RUNNING &&
                    !synthesisRunning
            binding.btnRegenerateMemory.isVisible = activeHasProcessed
            binding.btnRegenerateMemory.isEnabled =
                activeHasProcessed &&
                    state?.status != AiCatchupState.RUNNING &&
                    !synthesisRunning
            renderCatchup(book?.durChapterIndex ?: -1, activeProcessed, state)
        }
        binding.btnSegments.text = getString(
            R.string.ai_memory_segments_button,
            checkpoints.size + 1
        )
        if (book == null) {
            binding.tvCatchupDetail.setText(R.string.ai_memory_book_missing)
            binding.btnCatchup.isEnabled = false
            binding.btnPause.isEnabled = false
            binding.btnChat.isEnabled = false
            binding.btnSegments.isEnabled = false
            binding.btnAddCheckpoint.isEnabled = false
            binding.btnSynthesize.isEnabled = false
            binding.btnSynthesize.isVisible = false
            binding.btnDeleteCheckpoint.isVisible = false
            binding.btnRegenerateMemory.isVisible = false
            binding.btnRegenerateMemory.isEnabled = false
        } else {
            binding.btnChat.isEnabled = true
            binding.btnSegments.isEnabled = true
            binding.btnAddCheckpoint.isEnabled = true
        }
    }

    /**
     * 是否还有章节没有完整进入剧情部分。不能用 arcs.max(endChapter) 判断，
     * 因为模型旧输出可能有章号缺口，最大章号会掩盖中间未覆盖的章节。
     */
    private fun hasPendingSynthesis(document: AiMemoryDocument, processedChapterIndex: Int): Boolean {
        if (document.events.isEmpty()) return false
        val covered = document.synthesisCoveredThrough
        return covered < processedChapterIndex || document.events.any { it.chapterIndex > covered }
    }

    private fun renderMemory(
        document: AiMemoryDocument,
        processedChapterIndex: Int,
        processedChapterTitle: String?,
        includeLegacyArcs: Boolean = false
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
        val arcsReady = document.synthesisCoveredThrough >= 0 ||
            (includeLegacyArcs && document.arcs.isNotEmpty())
        binding.tvTimeline.text = when {
            arcsReady && document.arcs.isNotEmpty() ->
                AiMemoryFormatter.formatArcs(document.arcs)
            document.events.isNotEmpty() -> getString(
                R.string.ai_memory_pending_synthesis,
                document.events.size
            )
            else -> getString(R.string.ai_memory_empty_timeline)
        }
        binding.tvQuestions.text = if (document.questions.isEmpty()) {
            getString(R.string.ai_memory_empty_questions)
        } else {
            AiMemoryFormatter.formatQuestions(document.questions)
        }
        binding.tvFactsHeading.isVisible = document.keyFacts.isNotEmpty()
        binding.tvFacts.isVisible = document.keyFacts.isNotEmpty()
        binding.tvFacts.text = if (document.keyFacts.isEmpty()) {
            ""
        } else {
            AiMemoryFormatter.formatFacts(document.keyFacts)
        }
        binding.tvCharacters.text = if (document.characters.isEmpty()) {
            getString(R.string.ai_memory_empty_characters)
        } else {
            AiMemoryFormatter.formatCharacters(document.characters)
        }
        binding.tvLocations.text = if (document.locations.isEmpty()) {
            getString(R.string.ai_memory_empty_locations)
        } else {
            AiMemoryFormatter.formatLocations(document.locations)
        }
        binding.tvRelations.text = if (document.relationships.isEmpty()) {
            getString(R.string.ai_memory_empty_relations)
        } else {
            AiMemoryFormatter.formatRelationships(document.relationships)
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

    private fun scrollToAnchor(target: View) {
        binding.scrollMemory.post {
            val offset = (target.top - 8.dpToPx()).coerceAtLeast(0)
            binding.scrollMemory.smoothScrollTo(0, offset)
        }
    }

    private fun showSegmentChooser() {
        lifecycleScope.launch {
            val memory = appDb.aiBookMemoryDao.get(bookUrl)
            val checkpoints = appDb.aiMemoryCheckpointDao.getByBook(bookUrl)
            val activeStart = memory?.startChapterIndex ?: 0
            val labels = ArrayList<String>()
            val ids = ArrayList<Long?>()
            labels.add(getString(R.string.ai_memory_segment_current_choice, activeStart + 1))
            ids.add(null)
            checkpoints.forEach { checkpoint ->
                labels.add(
                    getString(
                        R.string.ai_memory_segment_history_choice,
                        checkpoint.startChapterIndex + 1,
                        checkpoint.endChapterIndex + 1
                    )
                )
                ids.add(checkpoint.id)
            }
            val checked = ids.indexOf(selectedCheckpointId).coerceAtLeast(0)
            AlertDialog.Builder(this@AiMemoryActivity)
                .setTitle(R.string.ai_memory_segments_title)
                .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                    selectedCheckpointId = ids[which]
                    lastSignature = null
                    dialog.dismiss()
                    lifecycleScope.launch { refreshUi() }
                }
                .setNegativeButton(R.string.ai_cancel, null)
                .show()
        }
    }

    private fun onAddCheckpointClicked() {
        lifecycleScope.launch {
            val book = appDb.bookDao.getBook(bookUrl)
            if (book == null) {
                toastOnUi(R.string.ai_memory_book_missing)
                return@launch
            }
            val memory = appDb.aiBookMemoryDao.get(bookUrl)
            val state = appDb.aiCatchupStateDao.get(bookUrl)
            if (state?.status == AiCatchupState.RUNNING) {
                toastOnUi(R.string.ai_memory_checkpoint_running)
                return@launch
            }
            val currentChapter = book.durChapterIndex
            val processed = memory?.processedChapterIndex ?: -1
            if (memory == null || processed < currentChapter) {
                AlertDialog.Builder(this@AiMemoryActivity)
                    .setTitle(R.string.ai_memory_checkpoint_confirm_title)
                    .setMessage(
                        getString(
                            R.string.ai_memory_checkpoint_need_catchup,
                            currentChapter + 1
                        )
                    )
                    .setPositiveButton(R.string.ai_memory_checkpoint_go) { _, _ ->
                        onCatchupClicked()
                    }
                    .setNegativeButton(R.string.ai_cancel, null)
                    .show()
                return@launch
            }
            if (processed < memory.startChapterIndex) {
                toastOnUi(R.string.ai_memory_checkpoint_empty_segment)
                return@launch
            }
            if (processed > currentChapter) {
                AlertDialog.Builder(this@AiMemoryActivity)
                    .setTitle(R.string.ai_memory_checkpoint_confirm_title)
                    .setMessage(R.string.ai_memory_checkpoint_behind)
                    .setPositiveButton(R.string.confirm, null)
                    .show()
                return@launch
            }
            AlertDialog.Builder(this@AiMemoryActivity)
                .setTitle(R.string.ai_memory_checkpoint_confirm_title)
                .setMessage(
                    getString(
                        R.string.ai_memory_checkpoint_confirm_message,
                        currentChapter + 1,
                        memory.startChapterIndex + 1,
                        currentChapter + 2
                    )
                )
                .setPositiveButton(R.string.ai_memory_checkpoint_confirm) { _, _ ->
                    createCheckpoint()
                }
                .setNegativeButton(R.string.ai_cancel, null)
                .show()
        }
    }

    private fun createCheckpoint() {
        lifecycleScope.launch {
            val book = appDb.bookDao.getBook(bookUrl)
            if (book == null) {
                toastOnUi(R.string.ai_memory_book_missing)
                return@launch
            }
            val memory = appDb.aiBookMemoryDao.get(bookUrl)
            if (memory == null) {
                toastOnUi(R.string.ai_memory_checkpoint_empty_segment)
                return@launch
            }
            val chapter = appDb.bookChapterDao.getChapter(bookUrl, book.durChapterIndex)
            if (chapter == null) {
                toastOnUi(R.string.ai_chapter_unavailable)
                return@launch
            }
            try {
                val checkpoint = AiMemoryRepository.createCheckpoint(book, memory, chapter)
                selectedCheckpointId = null
                toastOnUi(
                    getString(
                        R.string.ai_memory_checkpoint_added,
                        checkpoint.endChapterIndex + 2
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toastOnUi(
                    getString(
                        R.string.ai_memory_checkpoint_failed,
                        e.message ?: getString(R.string.ai_generic_failed)
                    )
                )
            }
            lastSignature = null
            refreshUi()
        }
    }

    private fun onDeleteCheckpointClicked() {
        val checkpointId = selectedCheckpointId ?: return
        lifecycleScope.launch {
            val checkpoint = appDb.aiMemoryCheckpointDao.getByBook(bookUrl)
                .firstOrNull { it.id == checkpointId }
            if (checkpoint == null) {
                selectedCheckpointId = null
                lastSignature = null
                refreshUi()
                return@launch
            }
            AlertDialog.Builder(this@AiMemoryActivity)
                .setTitle(R.string.ai_memory_delete_checkpoint_confirm_title)
                .setMessage(
                    getString(
                        R.string.ai_memory_delete_checkpoint_confirm_message,
                        checkpoint.startChapterIndex + 1,
                        checkpoint.endChapterIndex + 1
                    )
                )
                .setPositiveButton(R.string.ai_memory_delete_checkpoint_confirm) { _, _ ->
                    deleteCheckpoint(checkpointId)
                }
                .setNegativeButton(R.string.ai_cancel, null)
                .show()
        }
    }

    private fun deleteCheckpoint(checkpointId: Long) {
        lifecycleScope.launch {
            try {
                appDb.aiMemoryCheckpointDao.deleteById(checkpointId)
                if (selectedCheckpointId == checkpointId) {
                    selectedCheckpointId = null
                }
                toastOnUi(R.string.ai_memory_delete_checkpoint_done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toastOnUi(
                    getString(
                        R.string.ai_memory_delete_checkpoint_failed,
                        e.message ?: getString(R.string.ai_generic_failed)
                    )
                )
            }
            lastSignature = null
            refreshUi()
        }
    }

    private fun onRegenerateMemoryClicked() {
        if (synthesisRunning) return
        lifecycleScope.launch {
            val book = appDb.bookDao.getBook(bookUrl)
                ?: run {
                    toastOnUi(R.string.ai_memory_book_missing)
                    return@launch
                }
            val state = appDb.aiCatchupStateDao.get(bookUrl)
            if (state?.status == AiCatchupState.RUNNING) {
                toastOnUi(R.string.ai_memory_regenerate_running)
                return@launch
            }
            val memory = appDb.aiBookMemoryDao.get(bookUrl)
                ?: run {
                    toastOnUi(R.string.ai_memory_regenerate_empty)
                    return@launch
                }
            val chapters = appDb.bookChapterDao.getChapterList(bookUrl)
            val startIndex = AiCatchupManager.effectiveSegmentStart(bookUrl, memory)
            val endIndex = memory.processedChapterIndex.coerceAtMost(chapters.lastIndex)
            if (chapters.isEmpty() || endIndex < startIndex) {
                toastOnUi(R.string.ai_memory_regenerate_empty)
                return@launch
            }
            AlertDialog.Builder(this@AiMemoryActivity)
                .setTitle(R.string.ai_memory_regenerate_confirm_title)
                .setMessage(
                    getString(
                        R.string.ai_memory_regenerate_confirm_message,
                        startIndex + 1,
                        endIndex + 1
                    )
                )
                .setPositiveButton(R.string.ai_memory_regenerate_button) { _, _ ->
                    startRegenerate()
                }
                .setNegativeButton(R.string.ai_cancel, null)
                .show()
        }
    }

    private fun startRegenerate() {
        lifecycleScope.launch {
            try {
                AiCatchupManager.regenerate(applicationContext, bookUrl)
                toastOnUi(R.string.ai_memory_regenerate_started)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toastOnUi(
                    getString(
                        R.string.ai_memory_regenerate_failed,
                        e.message ?: getString(R.string.ai_generic_failed)
                    )
                )
            }
            lastSignature = null
            refreshUi()
        }
    }

    private fun onSynthesizeClicked() {
        lifecycleScope.launch {
            val book = appDb.bookDao.getBook(bookUrl)
            if (book == null) {
                toastOnUi(R.string.ai_memory_book_missing)
                return@launch
            }
            val state = appDb.aiCatchupStateDao.get(bookUrl)
            if (state?.status == AiCatchupState.RUNNING) {
                toastOnUi(R.string.ai_memory_synthesize_running)
                return@launch
            }
            val memory = appDb.aiBookMemoryDao.get(bookUrl)
            if (memory == null) {
                toastOnUi(R.string.ai_memory_synthesize_empty)
                return@launch
            }
            val document = AiMemoryCodec.parseDocument(memory.memoryJson)
            if (!hasPendingSynthesis(document, memory.processedChapterIndex)) {
                toastOnUi(R.string.ai_memory_synthesize_empty)
                return@launch
            }
            AlertDialog.Builder(this@AiMemoryActivity)
                .setTitle(R.string.ai_memory_synthesize_confirm_title)
                .setMessage(R.string.ai_memory_synthesize_confirm_message)
                .setPositiveButton(R.string.ai_memory_synthesize_confirm) { _, _ ->
                    startSynthesis(book.name, memory)
                }
                .setNegativeButton(R.string.ai_cancel, null)
                .show()
        }
    }

    private fun startSynthesis(bookName: String, memory: AiBookMemory) {
        if (synthesisRunning) return
        synthesisRunning = true
        binding.btnSynthesize.isEnabled = false
        lifecycleScope.launch {
            try {
                val config = AiConfigStore.load()
                if (!config.isConfigured) {
                    throw AiConfigException(getString(R.string.ai_not_configured_message))
                }
                AiMemoryRepository.synthesizeMemory(config, bookName, memory)
                toastOnUi(R.string.ai_memory_synthesize_done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toastOnUi(
                    getString(
                        R.string.ai_memory_synthesize_failed,
                        e.message ?: getString(R.string.ai_generic_failed)
                    )
                )
            }
            synthesisRunning = false
            lastSignature = null
            refreshUi()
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
