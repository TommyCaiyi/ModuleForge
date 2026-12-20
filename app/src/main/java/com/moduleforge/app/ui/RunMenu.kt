package com.moduleforge.app.ui

/**
 * 模块运行页右上角菜单的唯一来源：Compose 运行页与裸 WebView 运行页（[BareModuleActivity]）
 * 都按这里的顺序展示，避免两处文案/顺序走偏。
 */
internal enum class RunMenuAction {
    REGENERATE,
    SOURCE,
    LOGS,
    RELOAD,
    BACK,
}

internal object RunMenu {

    val actions: List<Pair<RunMenuAction, String>> = listOf(
        RunMenuAction.REGENERATE to "改需求",
        RunMenuAction.SOURCE to "源码",
        RunMenuAction.LOGS to "日志",
        RunMenuAction.RELOAD to "刷新",
        RunMenuAction.BACK to "返回",
    )

    fun actionAt(index: Int): RunMenuAction? = actions.getOrNull(index)?.first
}
