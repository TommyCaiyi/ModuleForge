package com.moduleforge.app.web

/**
 * 待保存文件队列。
 *
 * 以前的实现只有一个 `pendingSave` 槽位：模块连续触发两次下载（或用户在保存对话框未关时
 * 又点了一次导出）时，后一个请求会把前一个覆盖掉，前一个既没保存也没收到失败回调。
 * 现在统一进队列，按顺序逐个弹 SAF 对话框；超过 [limit] 个时明确拒绝并回传错误。
 *
 * 线程约定：宿主必须**在主线程**推动队列（弹 SAF 只能在主线程）；方法本身加锁，
 * 即使有调用方漏了切线程也不会把 `ArrayDeque` 写坏。
 */
class SaveQueue(private val limit: Int = MAX_PENDING) {

    private val items = ArrayDeque<SaveRequest>()

    @get:Synchronized
    val pendingCount: Int get() = items.size

    /** 入队；队列已满返回 false（调用方负责回传「同时保存的文件太多」）。 */
    @Synchronized
    fun add(request: SaveRequest): Boolean {
        if (items.size >= limit) return false
        items.addLast(request)
        return true
    }

    /** 取下一个待保存项；没有时返回 null。 */
    @Synchronized
    fun take(): SaveRequest? = items.removeFirstOrNull()

    /** 清空队列（页面销毁时调用，调用方负责把被丢弃的请求逐个 reject）。 */
    @Synchronized
    fun drain(): List<SaveRequest> {
        val drained = items.toList()
        items.clear()
        return drained
    }

    @Synchronized
    fun clear() = items.clear()

    companion object {
        const val MAX_PENDING = 20
    }
}
