package com.moduleforge.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * 设置存储：加密可用时正常持久化；不可用时只存内存，并给出明确提示，
 * 绝不再静默降级成明文文件。
 */
@RunWith(RobolectricTestRunner::class)
class SettingsStoreTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun resetSharedState() {
        // 进程级单例与内存态是静态的：先清掉，避免用例之间互相污染
        SettingsStore.resetForTests()
    }

    @Test
    fun `unavailable keystore keeps values in memory only`() {
        val memory = HashMap<String, String>()
        val store = SettingsStore(app, { null }, memory)

        assertFalse(store.encryptionAvailable)
        assertNotNull("必须给用户明确提示", store.storageWarning)
        assertTrue(store.storageWarning!!.contains("内存"))

        store.settings = LlmSettings(baseUrl = "https://api.example.com", apiKey = "sk-secret")
        assertEquals("sk-secret", store.settings.apiKey)
        assertEquals("https://api.example.com", store.settings.baseUrl)

        // 模拟进程重启：内存值丢失，说明确实没有落盘
        val restarted = SettingsStore(app, { null }, HashMap())
        assertEquals("", restarted.settings.apiKey)

        val fallbackFile = File(
            app.applicationInfo.dataDir,
            "shared_prefs/moduleforge_secure_settings_fallback.xml",
        )
        assertFalse("不得再写明文降级文件", fallbackFile.exists())
    }

    /**
     * 回归：加密存储不可用时，运行页曾经各自 new 一个 SettingsStore，
     * 看到的是实例级空内存 → 模块里 AI 恒报「还没有配置 API Key」。
     * 内存态必须是进程级的，第二个实例（运行页）必须读得到设置页写入的 Key。
     */
    @Test
    fun `runtime instances see the key saved when encryption is unavailable`() {
        val memory = HashMap<String, String>()
        val settingsPage = SettingsStore(app, { null }, memory)
        settingsPage.settings = LlmSettings(baseUrl = "https://api.example.com", apiKey = "sk-mem")

        // 运行链路（默认裸页 / 回退页）各自新建实例，但共享同一份进程内存
        val bareRunPage = SettingsStore(app, { null }, memory)
        val composeRunPage = SettingsStore(app, { null }, memory)

        assertEquals("sk-mem", bareRunPage.settings.apiKey)
        assertTrue("模块内 AI 必须能用上这份 Key", bareRunPage.settings.isConfigured)
        assertEquals("sk-mem", composeRunPage.settings.apiKey)
    }

    @Test
    fun `runtime entry point is a process singleton`() {
        assertSame(SettingsStore.get(app), SettingsStore.get(app))
    }

    @Test
    fun `encrypted store round trips when the platform supports it`() {
        val store = runCatching { SettingsStore(app) }.getOrNull() ?: return
        assumeTrue("当前测试环境没有可用的加密存储", store.encryptionAvailable)
        assertNull(store.storageWarning)

        store.settings = LlmSettings(apiKey = "sk-encrypted", model = "qwen-max")

        val reloaded = SettingsStore(app)
        assertEquals("sk-encrypted", reloaded.settings.apiKey)
        assertEquals("qwen-max", reloaded.settings.model)
    }

    @Test
    fun `blank storage falls back to defaults`() {
        val store = SettingsStore(app, { null })
        store.settings = LlmSettings(baseUrl = "", model = "", apiKey = "")

        assertEquals(LlmSettings.DEFAULT_BASE_URL, store.settings.baseUrl)
        assertEquals(LlmSettings.DEFAULT_MODEL, store.settings.model)
        assertEquals("", store.settings.apiKey)
        assertFalse(store.settings.isConfigured)
    }
}
