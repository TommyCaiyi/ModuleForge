package com.moduleforge.app.web

import android.content.Context

/**
 * 宿主侧按模块 id 保存的全部数据：`window.native` 的键值（`module_kv_<id>`）与渲染兼容策略。
 *
 * 模块 id 会随合集导出/导入原样往返（[com.moduleforge.app.data.ModuleBundle.planMerge] 在不冲突时
 * 沿用文件里的 id），所以删除模块时只删目录不清这些数据，用同一个 id 重新导入就会把旧设置、
 * 旧记录、旧渲染策略一起「复活」。这里作为唯一的清理入口，保证删除语义完整。
 */
object ModuleScopedStorage {

    private const val KV_PREFIX = "module_kv_"

    fun clear(context: Context, moduleId: String) {
        if (moduleId.isBlank()) return
        val appContext = context.applicationContext
        // deleteSharedPreferences 会同时从 Context 的缓存里移除实例，
        // 之后再用同一个 id 取到的是重新从磁盘加载的空文件，而不是旧的内存快照。
        appContext.deleteSharedPreferences(KV_PREFIX + moduleId)
        RenderCompatStore(appContext).forget(moduleId)
    }
}
