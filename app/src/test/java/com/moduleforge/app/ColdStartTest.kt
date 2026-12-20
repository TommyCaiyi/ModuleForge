package com.moduleforge.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class ColdStartTest {

    @Before
    fun clear() {
        File(ApplicationProvider.getApplicationContext<Application>().filesDir, "modules")
            .deleteRecursively()
    }

    @Test
    fun `view model keeps an application-only constructor for the default factory`() {
        // ViewModelProvider.AndroidViewModelFactory 只会反射查找 (Application) 构造器
        val ctor = com.moduleforge.app.ui.AppViewModel::class.java
            .getConstructor(Application::class.java)
        assertTrue(ctor.parameterCount == 1)
    }

    @Test
    fun `cold start with empty storage`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertTrue(!activity.isFinishing)
    }

    @Test
    fun `cold start with legacy index json without emoji`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val root = File(app.filesDir, "modules").apply { mkdirs() }
        File(root, "legacy").mkdirs()
        File(File(root, "legacy"), "index.html").writeText("<html><body>old</body></html>")
        val arr = JSONArray().put(
            JSONObject()
                .put("id", "legacy")
                .put("name", "旧模块")
                .put("description", "老数据")
                .put("requirement", "")
                .put("createdAt", 1L)
                .put("updatedAt", 2L)
                .put("enabled", false)
        )
        File(root, "index.json").writeText(arr.toString())

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertTrue(!activity.isFinishing)
    }
}
