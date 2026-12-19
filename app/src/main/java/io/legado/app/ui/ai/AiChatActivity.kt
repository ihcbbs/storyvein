package io.legado.app.ui.ai

import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.ai.AiChatRepository
import io.legado.app.ai.AiConfigStore
import io.legado.app.ai.AiRequestException
import io.legado.app.base.BaseActivity
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiChatEntity
import io.legado.app.databinding.ActivityAiChatBinding
import io.legado.app.utils.dpToPx
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class AiChatActivity : BaseActivity<ActivityAiChatBinding>() {

    override val binding by viewBinding(ActivityAiChatBinding::inflate)
    private var bookUrl: String = ""
    private var bookName: String = ""
    private var sendJob: Job? = null

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        bookUrl = intent.getStringExtra(EXTRA_BOOK_URL).orEmpty()
        bookName = intent.getStringExtra(EXTRA_BOOK_NAME).orEmpty()
        if (bookUrl.isBlank()) {
            toastOnUi(R.string.ai_memory_book_missing)
            finish()
            return
        }
        binding.btnSend.setOnClickListener { onSendClicked() }
        binding.btnClearChat.setOnClickListener { confirmClearChat() }
        binding.btnSend.setTextColor(ContextCompat.getColor(this, R.color.primaryText))
        binding.btnClearChat.setTextColor(ContextCompat.getColor(this, R.color.primaryText))
        binding.etMessage.setTextColor(ContextCompat.getColor(this, R.color.primaryText))
        binding.etMessage.setHintTextColor(ContextCompat.getColor(this, R.color.secondaryText))
        lifecycleScope.launch {
            loadBookHeader()
            refreshMessages()
        }
    }

    private suspend fun loadBookHeader() {
        val book = appDb.bookDao.getBook(bookUrl)
        if (book == null) {
            binding.tvChatBook.setText(R.string.ai_memory_book_missing)
            binding.btnSend.isEnabled = false
            return
        }
        bookName = book.name
        binding.tvChatBook.text = getString(
            R.string.ai_chat_header,
            book.name,
            book.durChapterIndex + 1
        )
    }

    private suspend fun refreshMessages() {
        val messages = appDb.aiChatMessageDao.getMessages(bookUrl)
        binding.llMessages.removeAllViews()
        if (messages.isEmpty()) {
            val empty = TextView(this).apply {
                text = getString(R.string.ai_chat_empty)
                textSize = 14f
                setTextColor(ContextCompat.getColor(this@AiChatActivity, R.color.secondaryText))
                setLineSpacing(0f, 1.2f)
                setPadding(4.dpToPx(), 16.dpToPx(), 4.dpToPx(), 16.dpToPx())
            }
            binding.llMessages.addView(empty)
        } else {
            messages.forEach { addMessageRow(it) }
        }
        binding.scrollMessages.post {
            binding.scrollMessages.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun addMessageRow(message: AiChatEntity) {
        val isUser = message.role == "user"
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 6.dpToPx(), 0, 6.dpToPx())
        }
        val label = TextView(this).apply {
            text = getString(if (isUser) R.string.ai_chat_you else R.string.ai_chat_assistant)
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@AiChatActivity, R.color.primaryText))
        }
        val body = TextView(this).apply {
            text = message.content
            textSize = 15f
            setTextColor(ContextCompat.getColor(this@AiChatActivity, R.color.primaryText))
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.2f)
            setPadding(12.dpToPx(), 8.dpToPx(), 12.dpToPx(), 8.dpToPx())
            setBackgroundResource(R.drawable.shape_card_view)
        }
        container.addView(label)
        container.addView(body)
        binding.llMessages.addView(container)
    }

    private fun onSendClicked() {
        val text = binding.etMessage.text?.toString()?.trim().orEmpty()
        if (text.isEmpty() || sendJob?.isActive == true) return
        ensureAiConfigured { sendText(text) }
    }

    private fun sendText(text: String) {
        binding.etMessage.setText("")
        sendJob = lifecycleScope.launch {
            setSending(true)
            binding.tvChatStatus.setText(R.string.ai_chat_thinking)
            try {
                val history = appDb.aiChatMessageDao.getMessages(bookUrl)
                appDb.aiChatMessageDao.insert(
                    AiChatEntity(
                        bookUrl = bookUrl,
                        role = "user",
                        content = text,
                        createdAt = System.currentTimeMillis()
                    )
                )
                refreshMessages()
                val config = AiConfigStore.load()
                val systemPrompt = AiChatRepository.buildSystemPrompt(bookUrl)
                val reply = AiChatRepository.sendMessage(config, systemPrompt, history, text)
                appDb.aiChatMessageDao.insert(
                    AiChatEntity(
                        bookUrl = bookUrl,
                        role = "assistant",
                        content = reply,
                        createdAt = System.currentTimeMillis() + 1
                    )
                )
                binding.tvChatStatus.text = ""
                refreshMessages()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.tvChatStatus.text = getString(
                    R.string.ai_chat_error,
                    e.message ?: getString(R.string.ai_generic_failed)
                )
            } finally {
                if (!isDestroyed) setSending(false)
            }
        }
    }

    private fun setSending(sending: Boolean) {
        binding.btnSend.isEnabled = !sending
        binding.btnClearChat.isEnabled = !sending
        binding.etMessage.isEnabled = !sending
    }

    private fun confirmClearChat() {
        AlertDialog.Builder(this)
            .setTitle(R.string.ai_chat_clear_title)
            .setMessage(R.string.ai_chat_clear_message)
            .setPositiveButton(R.string.ai_chat_clear_confirm) { _, _ -> clearChat() }
            .setNegativeButton(R.string.ai_cancel, null)
            .show()
    }

    private fun clearChat() {
        lifecycleScope.launch {
            try {
                appDb.aiChatMessageDao.clear(bookUrl)
                binding.tvChatStatus.text = ""
                toastOnUi(R.string.ai_chat_cleared)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = getString(
                    R.string.ai_chat_clear_failed,
                    e.message ?: getString(R.string.ai_generic_failed)
                )
                binding.tvChatStatus.text = message
                toastOnUi(message)
            }
            refreshMessages()
        }
    }

    companion object {
        const val EXTRA_BOOK_URL = "bookUrl"
        const val EXTRA_BOOK_NAME = "bookName"
    }
}
