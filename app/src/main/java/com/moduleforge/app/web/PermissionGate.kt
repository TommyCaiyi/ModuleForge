package com.moduleforge.app.web

/**
 * Web 能力（摄像头/麦克风/定位）到 Android 运行时权限的桥。
 *
 * 已授权直接放行；缺权限时交给界面层申请，用户拒绝后回调 false，
 * 页面侧拿到拒绝结果而不是一直挂着。
 */
class PermissionGate(
    private val isGranted: (String) -> Boolean,
    private val request: (Array<String>, (Map<String, Boolean>) -> Unit) -> Unit,
) {
    fun require(permissions: Array<String>, onResult: (Boolean) -> Unit) {
        val missing = permissions.distinct().filterNot(isGranted).toTypedArray()
        if (missing.isEmpty()) {
            onResult(true)
            return
        }
        request(missing) { grants ->
            onResult(missing.all { grants[it] == true })
        }
    }
}
