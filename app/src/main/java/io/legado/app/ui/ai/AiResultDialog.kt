package io.legado.app.ui.ai

import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.ai.AiConfigException
import io.legado.app.ai.AiConfigStore
import io.legado.app.ai.AiChapterTextLoader
import io.legado.app.ai.AiRepository
import io.legado.app.ai.AiRequestException
import io.legado.app.ai.AiResult
import io.legado.app.ai.AiSelectionMode
import io.legado.app.base.BaseDialogFragment
import io.legado.app.data.appDb
import io.legado.app.databinding.DialogAiResultBinding
import io.legado.app.model.ReadBook
import io.legado.app.utils.sendToClip
import io.legado.app.utils.setLayout
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

interface AiChapterNavigationHost {
    fun onAiSummaryChapterChanged(chapterIndex: Int)
}

class AiResultDialog : BaseDialogFragment(R.layout.dialog_ai_result) {

    private val binding by viewBinding(DialogAiResultBinding::bind)
    private var taskJob: Job? = null
    private var lastResult: AiResult? = null
    private var currentChapterIndex = 0
    private var currentChapterTitle = ""
    private var chapterCount = 0
    private var chapterNavigationReady = false
    private var loading = false
    private var resolvingChapter = false

    override fun onStart() {
        super.onStart()
        val isChapterSummary = arguments?.getString(ARG_TASK) == TASK_CHAPTER
        setLayout(0.97f, if (isChapterSummary) 0.9f else 0.72f)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        val task = arguments?.getString(ARG_TASK)
        val isChapterSummary = task == TASK_CHAPTER
        currentChapterIndex = arguments?.getInt(ARG_CHAPTER_INDEX) ?: 0
        currentChapterTitle = arguments?.getString(ARG_CHAPTER_TITLE).orEmpty()
        binding.tvAiTitle.setText(
            when (task) {
                TASK_CHAPTER -> R.string.ai_chapter_summary_title
                TASK_EXPLAIN -> R.string.ai_action_explain
                TASK_SUMMARIZE -> R.string.ai_action_summarize
                else -> R.string.ai_settings
            }
        )
        binding.btnAiClose.setOnClickListener { dismissAllowingStateLoss() }
        binding.btnAiCopy.setOnClickListener { copyResult() }
        binding.btnAiRegenerate.setOnClickListener { load(force = true) }
        binding.btnAiPreviousChapter.setOnClickListener { navigateChapter(-1) }
        binding.btnAiNextChapter.setOnClickListener { navigateChapter(1) }
        binding.llAiChapterNav.isVisible = isChapterSummary
        binding.tvAiChapterTitle.isVisible = isChapterSummary
        updateChapterNavigation()
        if (isChapterSummary) {
            updateChapterHeading()
            loadChapterNavigationBounds()
        }
        load(force = false)
    }

    private fun load(force: Boolean) {
        taskJob?.cancel()
        loading = true
        updateChapterNavigation()
        lastResult = null
        binding.pbAiLoading.isVisible = true
        binding.btnAiCopy.isEnabled = false
        binding.btnAiRegenerate.isEnabled = false
        binding.tvAiResult.text = ""
        binding.svAiResult.scrollTo(0, 0)
        binding.tvAiStatus.setText(loadingMessageRes())
        taskJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val config = AiConfigStore.load()
                if (!config.isConfigured) {
                    throw AiConfigException(getString(R.string.ai_not_configured_message))
                }
                val result = when (arguments?.getString(ARG_TASK)) {
                    TASK_CHAPTER -> {
                        val chapterIndex = currentChapterIndex
                        val chapterTitle = currentChapterTitle
                        val text = currentChapterText()
                            ?: throw AiRequestException(getString(R.string.ai_chapter_unavailable))
                        AiRepository.summarizeChapter(
                            config = config,
                            bookUrl = arguments?.getString(ARG_BOOK_URL).orEmpty(),
                            bookName = arguments?.getString(ARG_BOOK_NAME).orEmpty(),
                            chapterIndex = chapterIndex,
                            chapterTitle = chapterTitle,
                            rawText = text,
                            force = force
                        )
                    }

                    TASK_EXPLAIN, TASK_SUMMARIZE -> AiRepository.processSelection(
                        config = config,
                        mode = if (arguments?.getString(ARG_TASK) == TASK_EXPLAIN) {
                            AiSelectionMode.EXPLAIN
                        } else {
                            AiSelectionMode.SUMMARIZE
                        },
                        selectedText = arguments?.getString(ARG_SELECTED_TEXT).orEmpty(),
                        bookUrl = arguments?.getString(ARG_BOOK_URL).orEmpty(),
                        bookName = arguments?.getString(ARG_BOOK_NAME).orEmpty(),
                        chapterIndex = arguments?.getInt(ARG_CHAPTER_INDEX) ?: 0,
                        chapterTitle = arguments?.getString(ARG_CHAPTER_TITLE).orEmpty(),
                        force = force
                    )

                    else -> throw AiRequestException(getString(R.string.ai_generic_failed))
                }
                lastResult = result
                binding.tvAiResult.text = result.text
                binding.tvAiStatus.text = if (result.fromCache) {
                    getString(R.string.ai_result_from_cache, result.model)
                } else {
                    getString(R.string.ai_result_generated, result.model)
                }
                binding.btnAiCopy.isEnabled = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.tvAiStatus.setText(R.string.ai_result_failed)
                binding.tvAiResult.text = e.message ?: getString(R.string.ai_generic_failed)
            } finally {
                loading = false
                binding.pbAiLoading.isVisible = false
                binding.btnAiRegenerate.isEnabled = true
                updateChapterNavigation()
            }
        }
    }

    private fun loadChapterNavigationBounds() {
        val bookUrl = arguments?.getString(ARG_BOOK_URL).orEmpty()
        viewLifecycleOwner.lifecycleScope.launch {
            chapterCount = runCatching {
                appDb.bookChapterDao.getChapterList(bookUrl).size
            }.getOrDefault(0)
            chapterNavigationReady = true
            updateChapterNavigation()
        }
    }

    private fun navigateChapter(delta: Int) {
        if (!isChapterSummaryTask() || !chapterNavigationReady || loading || resolvingChapter) return
        val searchStart = currentChapterIndex + delta
        if (searchStart !in 0 until chapterCount) return
        resolvingChapter = true
        updateChapterNavigation()
        viewLifecycleOwner.lifecycleScope.launch {
            val bookUrl = arguments?.getString(ARG_BOOK_URL).orEmpty()
            val target = try {
                if (delta < 0) {
                    AiChapterTextLoader.findPreviousReadableChapter(bookUrl, searchStart)
                } else {
                    AiChapterTextLoader.findReadableChapter(bookUrl, searchStart)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (target == null) {
                resolvingChapter = false
                updateChapterNavigation()
                toastOnUi(
                    if (delta < 0) R.string.ai_chapter_no_previous_readable
                    else R.string.ai_chapter_no_next_readable
                )
                return@launch
            }
            currentChapterIndex = target.index
            currentChapterTitle = target.title
            arguments?.putInt(ARG_CHAPTER_INDEX, target.index)
            arguments?.putString(ARG_CHAPTER_TITLE, target.title)
            updateChapterHeading()
            resolvingChapter = false
            syncReadingChapter(target.index)
            load(force = false)
        }
    }

    private fun syncReadingChapter(chapterIndex: Int) {
        if (ReadBook.book?.bookUrl != arguments?.getString(ARG_BOOK_URL)) return
        (activity as? AiChapterNavigationHost)?.onAiSummaryChapterChanged(chapterIndex)
    }

    private fun updateChapterHeading() {
        val title = currentChapterTitle.trim()
        binding.tvAiChapterTitle.text = if (title.isEmpty()) {
            getString(R.string.ai_chapter_summary_unnamed, currentChapterIndex + 1)
        } else {
            title
        }
    }

    private fun updateChapterNavigation() {
        val chapterTask = isChapterSummaryTask()
        binding.llAiChapterNav.isVisible = chapterTask
        binding.tvAiChapterTitle.isVisible = chapterTask
        if (!chapterTask) return
        val canNavigate = chapterNavigationReady && !loading && !resolvingChapter
        binding.btnAiPreviousChapter.isEnabled = canNavigate && currentChapterIndex > 0
        binding.btnAiNextChapter.isEnabled = canNavigate && currentChapterIndex < chapterCount - 1
    }

    private fun isChapterSummaryTask(): Boolean =
        arguments?.getString(ARG_TASK) == TASK_CHAPTER

    private fun loadingMessageRes(): Int = when (arguments?.getString(ARG_TASK)) {
        TASK_CHAPTER -> R.string.ai_chapter_summary_loading
        TASK_EXPLAIN -> R.string.ai_explain_loading
        TASK_SUMMARIZE -> R.string.ai_summarize_loading
        else -> R.string.ai_loading
    }

    private suspend fun currentChapterText(): String? {
        val bookUrl = arguments?.getString(ARG_BOOK_URL).orEmpty()
        val chapterIndex = currentChapterIndex
        val currentChapter = ReadBook.curTextChapter
        if (ReadBook.book?.bookUrl == bookUrl && currentChapter?.chapter?.index == chapterIndex) {
            val currentText = currentChapter.getContent().trim()
            if (currentText.isNotEmpty()) return currentText
        }
        return AiChapterTextLoader.loadForSummary(bookUrl, chapterIndex)
    }

    private fun copyResult() {
        val result = lastResult ?: return
        requireContext().sendToClip(result.text)
        toastOnUi(R.string.ai_copied)
    }

    companion object {
        private const val ARG_TASK = "task"
        private const val ARG_BOOK_URL = "bookUrl"
        private const val ARG_BOOK_NAME = "bookName"
        private const val ARG_CHAPTER_INDEX = "chapterIndex"
        private const val ARG_CHAPTER_TITLE = "chapterTitle"
        private const val ARG_SELECTED_TEXT = "selectedText"

        private const val TASK_CHAPTER = "chapter_summary"
        private const val TASK_EXPLAIN = "selection_explain"
        private const val TASK_SUMMARIZE = "selection_summarize"

        fun newChapterSummary(
            bookUrl: String,
            bookName: String,
            chapterIndex: Int,
            chapterTitle: String
        ): AiResultDialog = AiResultDialog().apply {
            arguments = Bundle().apply {
                putString(ARG_TASK, TASK_CHAPTER)
                putString(ARG_BOOK_URL, bookUrl)
                putString(ARG_BOOK_NAME, bookName)
                putInt(ARG_CHAPTER_INDEX, chapterIndex)
                putString(ARG_CHAPTER_TITLE, chapterTitle)
            }
        }

        fun newSelection(
            mode: AiSelectionMode,
            selectedText: String,
            bookUrl: String,
            bookName: String,
            chapterIndex: Int,
            chapterTitle: String
        ): AiResultDialog = AiResultDialog().apply {
            arguments = Bundle().apply {
                putString(ARG_TASK, if (mode == AiSelectionMode.EXPLAIN) TASK_EXPLAIN else TASK_SUMMARIZE)
                putString(ARG_SELECTED_TEXT, selectedText)
                putString(ARG_BOOK_URL, bookUrl)
                putString(ARG_BOOK_NAME, bookName)
                putInt(ARG_CHAPTER_INDEX, chapterIndex)
                putString(ARG_CHAPTER_TITLE, chapterTitle)
            }
        }
    }
}
