package io.legado.app.ui.ai

import android.app.Activity
import android.content.Intent
import androidx.appcompat.app.AlertDialog
import io.legado.app.R
import io.legado.app.ai.AiConfigStore
import io.legado.app.utils.toastOnUi

fun Activity.ensureAiConfigured(onReady: () -> Unit): Boolean {
    if (!AiConfigStore.isSupported()) {
        toastOnUi(R.string.ai_unsupported)
        return false
    }
    if (AiConfigStore.load().isConfigured) {
        onReady()
        return true
    }
    showAiConfigPrompt()
    return false
}

fun Activity.showAiConfigPrompt() {
    AlertDialog.Builder(this)
        .setTitle(R.string.ai_not_configured_title)
        .setMessage(R.string.ai_not_configured_message)
        .setPositiveButton(R.string.ai_go_settings) { _, _ ->
            startActivity(Intent(this, AiSettingsActivity::class.java))
        }
        .setNegativeButton(R.string.ai_cancel, null)
        .show()
}
