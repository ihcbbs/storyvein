package io.legado.app.ai

import android.content.Context
import android.os.Build
import splitties.init.appCtx

object AiConfigStore {

    private const val PREFS_NAME = "ai_settings"
    private const val KEY_ENDPOINT = "endpoint"
    private const val KEY_MODEL = "model"
    private const val KEY_API_KEY_CIPHER = "api_key_cipher"

    private val prefs by lazy {
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M

    fun load(): AiConfig {
        val endpoint = prefs.getString(KEY_ENDPOINT, "").orEmpty()
        val model = prefs.getString(KEY_MODEL, "").orEmpty()
        val encrypted = prefs.getString(KEY_API_KEY_CIPHER, null)
        val apiKey = if (encrypted.isNullOrBlank()) {
            ""
        } else {
            AiSecretStore.decrypt(encrypted).orEmpty()
        }
        return AiConfig(endpoint = endpoint, model = model, apiKey = apiKey)
    }

    fun save(config: AiConfig) {
        check(isSupported()) { "Android 6.0 及以上版本才支持保存加密的 API Key。" }
        val normalized = config.normalized()
        check(normalized.endpoint.isNotEmpty()) { "接口地址不能为空。" }
        check(normalized.model.isNotEmpty()) { "模型名称不能为空。" }
        val encrypted = if (normalized.apiKey.isEmpty()) {
            null
        } else {
            AiSecretStore.encrypt(normalized.apiKey)
                ?: throw IllegalStateException("API Key 加密失败，未保存配置。请检查系统密钥服务后重试。")
        }
        val editor = prefs.edit()
            .putString(KEY_ENDPOINT, normalized.endpoint)
            .putString(KEY_MODEL, normalized.model)
        if (encrypted == null) {
            editor.remove(KEY_API_KEY_CIPHER)
        } else {
            editor.putString(KEY_API_KEY_CIPHER, encrypted)
        }
        check(editor.commit()) { "配置写入失败，请重试。" }
    }
}
