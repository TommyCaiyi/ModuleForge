package com.moduleforge.app.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

data class LlmSettings(
    val baseUrl: String = DEFAULT_BASE_URL,
    val model: String = DEFAULT_MODEL,
    val apiKey: String = "",
) {
    val isConfigured: Boolean get() = apiKey.isNotBlank()
    val endpoint: String
        get() = baseUrl.trim().trimEnd('/').let {
            if (it.endsWith("/chat/completions")) it else "$it/chat/completions"
        }

    companion object {
        const val DEFAULT_BASE_URL = "https://dashscope.aliyuncs.com/compatible-mode/v1"
        const val DEFAULT_MODEL = "deepseek-v4.1-flash"
    }
}

/**
 * API Key 等敏感配置使用 EncryptedSharedPreferences 保存在本机。
 *
 * 设备密钥库不可用（极少数机型/被改过的 ROM）时**不再**降级到普通明文 SharedPreferences：
 * 那等于把用户的 Key 以明文写进私有目录，而且用户完全不知情。现在只保存在内存里，
 * 并通过 [storageWarning] 明确告知「本次会话有效、重启需重新填写」。
 *
 * 内存态是**进程级共享**的（[appMemory]）：设置页与两条运行链路各自 new 出来的实例看到同一份值，
 * 否则「设置页填了 Key、模块里却报未配置」。
 *
 * 运行期一律用 [get] 拿单例，避免每次读设置都重开一次 Keystore。
 *
 * @param prefsProvider 仅供测试注入：返回 null 表示模拟密钥库不可用。
 * @param memory 仅供测试注入：默认是进程级共享内存，测试可传入独立 Map 模拟进程重启。
 */
class SettingsStore(
    context: Context,
    prefsProvider: ((Context) -> SharedPreferences?)? = null,
    private val memory: MutableMap<String, String> = appMemory,
) {

    private val prefs: SharedPreferences? = (prefsProvider ?: ::createPrefs)(context)

    val encryptionAvailable: Boolean get() = prefs != null

    /** 加密存储不可用时给用户的明确提示；可用时为 null。 */
    val storageWarning: String? = if (prefs == null) {
        "设备的安全存储不可用，API Key 只会保存在本次运行的内存中，不会以明文写入磁盘；重启 App 后需要重新填写。"
    } else {
        null
    }

    private fun createPrefs(context: Context): SharedPreferences? {
        return runCatching {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrElse { e ->
            Log.w("SettingsStore", "EncryptedSharedPreferences 不可用，本次只在内存中保存设置", e)
            null
        }
    }

    private fun read(key: String): String? =
        prefs?.getString(key, null) ?: memory[key]

    var settings: LlmSettings
        get() = LlmSettings(
            baseUrl = read(KEY_BASE_URL)?.takeIf { it.isNotBlank() }
                ?: LlmSettings.DEFAULT_BASE_URL,
            model = read(KEY_MODEL)?.takeIf { it.isNotBlank() }
                ?: LlmSettings.DEFAULT_MODEL,
            apiKey = read(KEY_API_KEY).orEmpty(),
        )
        set(value) {
            val baseUrl = value.baseUrl.trim()
            val model = value.model.trim()
            val apiKey = value.apiKey.trim()
            val store = prefs
            if (store == null) {
                memory[KEY_BASE_URL] = baseUrl
                memory[KEY_MODEL] = model
                memory[KEY_API_KEY] = apiKey
            } else {
                store.edit()
                    .putString(KEY_BASE_URL, baseUrl)
                    .putString(KEY_MODEL, model)
                    .putString(KEY_API_KEY, apiKey)
                    .apply()
            }
        }

    companion object {
        private const val FILE_NAME = "moduleforge_secure_settings"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_MODEL = "model"
        private const val KEY_API_KEY = "api_key"

        /**
         * 加密存储不可用时的进程内设置。必须是进程级的：
         * 设置页、默认运行链路、回退运行链路都会读设置，实例级内存会让它们互相看不见。
         */
        private val appMemory = java.util.concurrent.ConcurrentHashMap<String, String>()

        @Volatile
        private var shared: SettingsStore? = null

        /** 运行期唯一入口：整个进程只打开一次 Keystore，内存态也只有一份。 */
        fun get(context: Context): SettingsStore = shared ?: synchronized(this) {
            shared ?: SettingsStore(context.applicationContext).also { shared = it }
        }

        /**
         * 仅测试：清掉进程级单例与内存态。
         *
         * 单例与内存是静态的，跨测试方法/测试类存活；某个用例写了 Key 会污染后续用例的
         * 「已配置 / 未配置」状态，造成顺序依赖。
         */
        @androidx.annotation.VisibleForTesting
        internal fun resetForTests() {
            synchronized(this) {
                shared = null
                appMemory.clear()
            }
        }
    }
}
