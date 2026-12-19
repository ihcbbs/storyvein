package io.legado.app.ui.ai

import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.ai.AiConfig
import io.legado.app.ai.AiConfigStore
import io.legado.app.ai.AiRepository
import io.legado.app.base.BaseActivity
import io.legado.app.databinding.ActivityAiSettingsBinding
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.net.URI

class AiSettingsActivity : BaseActivity<ActivityAiSettingsBinding>() {

    override val binding by viewBinding(ActivityAiSettingsBinding::inflate)
    private var testJob: Job? = null

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        if (!AiConfigStore.isSupported()) {
            listOf(
                binding.etEndpoint,
                binding.etModel,
                binding.etApiKey,
                binding.btnSave,
                binding.btnTest,
                binding.btnClearCache
            ).forEach { it.isEnabled = false }
            binding.tvAiStatus.setText(R.string.ai_unsupported)
            return
        }
        loadConfig()
        binding.btnSave.setOnClickListener { saveConfig() }
        binding.btnTest.setOnClickListener { testConnection() }
        binding.btnClearCache.setOnClickListener { confirmClearCache() }
        refreshStatus()
    }

    private fun loadConfig() {
        val config = AiConfigStore.load()
        binding.etEndpoint.setText(config.endpoint)
        binding.etModel.setText(config.model)
        binding.etApiKey.setText(config.apiKey)
    }

    private fun readInput(): AiConfig = AiConfig(
        endpoint = binding.etEndpoint.text?.toString().orEmpty(),
        model = binding.etModel.text?.toString().orEmpty(),
        apiKey = binding.etApiKey.text?.toString().orEmpty()
    ).normalized()

    private fun validateInput(config: AiConfig): String? {
        if (!config.endpoint.startsWith("https://") && !config.endpoint.startsWith("http://")) {
            return getString(R.string.ai_endpoint_invalid)
        }
        val uri = runCatching { URI(config.endpoint) }.getOrNull()
        if (uri == null || uri.host.isNullOrBlank()) {
            return getString(R.string.ai_endpoint_invalid)
        }
        if (config.model.isBlank()) {
            return getString(R.string.ai_model_required)
        }
        return null
    }

    private fun saveConfig() {
        val config = readInput()
        val error = validateInput(config)
        if (error != null) {
            binding.tvAiStatus.text = error
            toastOnUi(error)
            return
        }
        runCatching {
            AiConfigStore.save(config)
        }.onSuccess {
            binding.etEndpoint.setText(config.endpoint)
            binding.etModel.setText(config.model)
            binding.etApiKey.setText(config.apiKey)
            toastOnUi(R.string.ai_saved)
            refreshStatus()
        }.onFailure { throwable ->
            val message = throwable.message ?: getString(R.string.ai_generic_failed)
            binding.tvAiStatus.text = message
            toastOnUi(message)
        }
    }

    private fun testConnection() {
        val config = readInput()
        val error = validateInput(config)
        if (error != null) {
            binding.tvAiStatus.text = error
            toastOnUi(error)
            return
        }
        testJob?.cancel()
        setTesting(true)
        binding.tvAiStatus.setText(R.string.ai_testing)
        testJob = lifecycleScope.launch {
            try {
                AiRepository.testConnection(config)
                binding.tvAiStatus.setText(R.string.ai_test_success)
                toastOnUi(R.string.ai_test_success)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = e.message ?: getString(R.string.ai_generic_failed)
                val message = getString(R.string.ai_test_failed, reason)
                binding.tvAiStatus.text = message
                toastOnUi(message)
            } finally {
                setTesting(false)
            }
        }
    }

    private fun setTesting(testing: Boolean) {
        binding.btnSave.isEnabled = !testing
        binding.btnTest.isEnabled = !testing
        binding.btnClearCache.isEnabled = !testing
        binding.btnTest.setText(if (testing) R.string.ai_testing_button else R.string.ai_test)
    }

    private fun refreshStatus() {
        lifecycleScope.launch {
            val config = AiConfigStore.load()
            val cacheCount = runCatching { AiRepository.cacheCount() }.getOrDefault(0)
            binding.tvAiStatus.text = buildString {
                if (config.isConfigured) {
                    append(getString(R.string.ai_status_ready, config.model))
                } else {
                    append(getString(R.string.ai_status_not_configured))
                }
                append('\n')
                append(getString(R.string.ai_cache_count, cacheCount))
            }
        }
    }

    private fun confirmClearCache() {
        AlertDialog.Builder(this)
            .setTitle(R.string.ai_clear_cache_title)
            .setMessage(R.string.ai_clear_cache_message)
            .setPositiveButton(R.string.ai_clear_cache_confirm) { _, _ -> clearCache() }
            .setNegativeButton(R.string.ai_cancel, null)
            .show()
    }

    private fun clearCache() {
        lifecycleScope.launch {
            runCatching {
                val count = AiRepository.cacheCount()
                AiRepository.clearCache()
                count
            }.onSuccess { count ->
                val message = getString(R.string.ai_cache_cleared, count)
                binding.tvAiStatus.text = message
                toastOnUi(message)
            }.onFailure { throwable ->
                val message = throwable.message ?: getString(R.string.ai_generic_failed)
                binding.tvAiStatus.text = message
                toastOnUi(message)
            }
        }
    }
}
