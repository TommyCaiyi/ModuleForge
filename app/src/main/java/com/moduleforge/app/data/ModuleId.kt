package com.moduleforge.app.data

/**
 * 模块 id 的唯一合法形式。
 *
 * id 会被直接拼成 `filesDir/modules/<id>` 目录名，也会拼成 `module_kv_<id>` 的
 * SharedPreferences 文件名与模块间跳转参数，因此必须是受限字符集：
 * 只允许字母、数字、下划线与连字符，长度 1..64。
 *
 * 这从根上排除了 `..`、`/`、`\`、绝对路径、空串等路径穿越写法。正常生成的 id 是 UUID
 * （见 [ModuleRepository.newId]），导入的文件里出现的其它写法一律按非法处理，重新分配 id。
 */
object ModuleId {

    const val MAX_LENGTH = 64

    private val PATTERN = Regex("^[A-Za-z0-9_-]{1,$MAX_LENGTH}$")

    fun isValid(id: String?): Boolean = id != null && PATTERN.matches(id)

    /** 合法则原样返回（去首尾空白），否则返回 null，由调用方决定重新分配。 */
    fun sanitize(id: String?): String? = id?.trim()?.takeIf { isValid(it) }
}
