package com.moduleforge.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 全部模块的整包导入 / 导出（「一键导入 / 导出所有模块」）。
 *
 * 一个文件里装下模块的元数据与页面源码，格式是带标识的 JSON。单模块导出也用这一套结构，
 * 只是 `modules` 里只有一条：导入链路因此只有一条，字段不会因为「单条 / 整库」两种格式而丢失。
 *
 * 校验与命名规则刻意与单模块导入保持一致：
 * - 单个页面沿用 [ModuleTransfer.MAX_IMPORT_BYTES] 上限与 [ModuleTransfer.looksLikeHtml] 判定；
 * - 名称清洗用 [ModuleTransfer.sanitizeName]，重名用 [ModuleTransfer.uniqueName] 自动加序号；
 * - 合集导入按原文恢复页面源码，不再二次注入或改写内容。
 *
 * 合并策略由 [planMerge] 负责，纯函数、不碰磁盘，便于校验与回滚前先算清楚结果。
 */
object ModuleBundle {

    const val FORMAT = "moduleforge.bundle"
    const val VERSION = 1

    /** 合集文件大小上限：20 MB（单模块 2 MB，允许整库存十几二十个模块）。 */
    const val MAX_BUNDLE_BYTES = 20 * 1024 * 1024

    private const val KEY_FORMAT = "format"
    private const val KEY_VERSION = "version"
    private const val KEY_EXPORTED_AT = "exportedAt"
    private const val KEY_COUNT = "count"
    private const val KEY_MODULES = "modules"

    private const val DEFAULT_NAME = "导入的模块"
    private const val MAX_DESCRIPTION_LENGTH = ModuleLimits.DESCRIPTION_LENGTH

    class BundleException(message: String) : Exception(message)

    /** 合集里的一个模块：元数据 + 页面源码。 */
    data class Entry(
        val id: String,
        val name: String,
        val description: String,
        val requirement: String,
        val createdAt: Long,
        val updatedAt: Long,
        val usesAI: Boolean,
        val emoji: String,
        val html: String,
        /** 最后使用时间；null 表示没有记录。旧版合集文件没有这个字段。 */
        val lastUsedAt: Long? = null,
        /**
         * 使用记录是否不可信（升级前迁移来的旧模块、旧版合集文件导入的模块）。
         * 默认 true：旧文件没有使用记录，不能当成「从未使用」。
         */
        val usageUntracked: Boolean = true,
    )

    /** 合并结果：最终列表（原模块在前、导入模块按文件顺序追加）、待写入的 HTML 与新 id 统计。 */
    data class MergePlan(
        val modules: List<Module>,
        val html: Map<String, String>,
        val added: Int,
        val renamed: Int,
        val reidentified: Int,
    )

    // ---------------------------------------------------------------- 导出

    fun build(
        entries: List<Pair<Module, String>>,
        exportedAt: Long = System.currentTimeMillis(),
    ): String {
        val array = JSONArray()
        entries.forEach { (module, html) ->
            array.put(
                JSONObject().apply {
                    put("id", module.id)
                    put("name", module.name)
                    put("description", module.description)
                    put("requirement", module.requirement)
                    put("createdAt", module.createdAt)
                    put("updatedAt", module.updatedAt)
                    put("usesAI", module.usesAI)
                    put("emoji", module.emoji)
                    put("lastUsedAt", module.lastUsedAt ?: JSONObject.NULL)
                    put("usageUntracked", module.usageUntracked)
                    put("html", html)
                }
            )
        }
        return JSONObject().apply {
            put(KEY_FORMAT, FORMAT)
            put(KEY_VERSION, VERSION)
            put(KEY_EXPORTED_AT, exportedAt)
            put(KEY_COUNT, entries.size)
            put(KEY_MODULES, array)
        }.toString()
    }

    /** 用于 SAF 保存对话框的默认文件名。 */
    fun fileName(now: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(now))
        return "愿望魔方-全部模块-$stamp.json"
    }

    /** 单模块导出的默认文件名：模块名 + `.json`（与整库导出同为 JSON）。 */
    fun singleFileName(moduleName: String): String =
        ModuleTransfer.fileBaseName(moduleName) + ".json"

    // ---------------------------------------------------------------- 导入

    /** 是不是一个合集文件：能解析成 JSON 且带本应用的格式标识。 */
    fun isBundle(bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_BUNDLE_BYTES) return false
        val text = runCatching { ModuleTransfer.decodeText(bytes) }.getOrNull() ?: return false
        if (!text.trimStart().startsWith("{")) return false
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return false
        return root.optString(KEY_FORMAT) == FORMAT
    }

    /** 校验并读出全部条目；任何一条不合规都整体拒绝，避免半截导入。 */
    fun parse(bytes: ByteArray): List<Entry> {
        if (bytes.isEmpty()) throw BundleException("文件是空的，没有可导入的内容。")
        if (bytes.size > MAX_BUNDLE_BYTES) {
            throw BundleException(
                "文件过大（超过 ${MAX_BUNDLE_BYTES / 1024 / 1024} MB），无法导入。"
            )
        }
        val text = ModuleTransfer.decodeText(bytes)
        if (text.isBlank()) throw BundleException("文件内容为空，无法导入。")
        val root = runCatching { JSONObject(text) }.getOrNull()
            ?: throw BundleException("这不是「愿望魔方」导出的模块文件，请选择 App 导出的 .json 文件。")
        if (root.optString(KEY_FORMAT) != FORMAT) {
            throw BundleException("这不是「愿望魔方」导出的模块文件，请选择 App 导出的 .json 文件。")
        }
        val version = root.optInt(KEY_VERSION, 0)
        if (version > VERSION) {
            throw BundleException("合集文件来自更新的版本（v$version），请先升级 App 再导入。")
        }
        val array = root.optJSONArray(KEY_MODULES)
            ?: throw BundleException("合集文件里没有模块数据，无法导入。")
        if (array.length() == 0) throw BundleException("合集里没有可导入的模块。")

        val entries = ArrayList<Entry>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i)
                ?: throw BundleException("第 ${i + 1} 个模块的数据损坏，无法导入。")
            val rawName = obj.optString("name")
            val name = ModuleTransfer.sanitizeName(rawName) ?: DEFAULT_NAME
            val html = obj.optString("html")
            if (html.isBlank()) throw BundleException("「$name」的页面内容为空，无法导入。")
            if (html.toByteArray(Charsets.UTF_8).size > ModuleTransfer.MAX_IMPORT_BYTES) {
                throw BundleException(
                    "「$name」的页面超过 ${ModuleTransfer.MAX_IMPORT_BYTES / 1024 / 1024} MB，无法导入。"
                )
            }
            if (!ModuleTransfer.looksLikeHtml(html)) {
                throw BundleException("「$name」的内容不是 HTML 页面，无法导入。")
            }
            entries.add(
                Entry(
                    // 文件里的 id 只作参考：非法（含 `..` / 路径分隔符 / 空串）一律当没有 id，
                    // 由 planMerge 分配新 id，避免把不可信字符串拼进模块目录
                    id = ModuleId.sanitize(obj.optString("id")).orEmpty(),
                    name = name,
                    description = obj.optString("description"),
                    requirement = obj.optString("requirement"),
                    createdAt = obj.optLong("createdAt", 0L),
                    updatedAt = obj.optLong("updatedAt", 0L),
                    usesAI = obj.optBoolean("usesAI", false),
                    emoji = ModuleEmoji.sanitize(obj.optString("emoji", "")),
                    html = html,
                    lastUsedAt = if (obj.has("lastUsedAt") && !obj.isNull("lastUsedAt")) {
                        obj.optLong("lastUsedAt", 0L).takeIf { it > 0 }
                    } else {
                        null
                    },
                    // 旧版文件没有这个字段：使用记录不可信，按「未知」处理，不冒充「从未使用」
                    usageUntracked = if (obj.has("usageUntracked")) {
                        obj.optBoolean("usageUntracked", true)
                    } else {
                        true
                    },
                )
            )
        }
        return entries
    }

    /**
     * 算出合并后的列表：id 冲突（含合集内部重复）换新 id，重名自动加序号。
     *
     * @param newId 供测试注入的 id 生成器，正常调用方传入 [ModuleRepository.newId]。
     */
    fun planMerge(
        existing: List<Module>,
        entries: List<Entry>,
        newId: () -> String,
    ): MergePlan {
        val names = existing.mapTo(mutableSetOf()) { it.name }
        val ids = existing.mapTo(mutableSetOf()) { it.id }
        val added = ArrayList<Module>(entries.size)
        val html = LinkedHashMap<String, String>()
        var renamed = 0
        var reidentified = 0
        val now = System.currentTimeMillis()

        entries.forEach { entry ->
            val id = if (!ModuleId.isValid(entry.id) || entry.id in ids) {
                reidentified++
                newId()
            } else {
                entry.id
            }
            ids.add(id)
            val base = ModuleTransfer.sanitizeName(entry.name) ?: DEFAULT_NAME
            val name = ModuleTransfer.uniqueName(base, names)
            if (name != base) renamed++
            names.add(name)
            val module = Module(
                id = id,
                name = name,
                description = entry.description.trim().take(MAX_DESCRIPTION_LENGTH),
                requirement = entry.requirement,
                createdAt = entry.createdAt.takeIf { it > 0 } ?: now,
                updatedAt = entry.updatedAt.takeIf { it > 0 } ?: now,
                usesAI = entry.usesAI,
                emoji = ModuleEmoji.sanitize(entry.emoji),
                // 新格式带上真实的使用记录；旧版文件没有这两个字段，导入后归为「使用记录未知」
                lastUsedAt = entry.lastUsedAt?.takeIf { it > 0 },
                usageUntracked = entry.usageUntracked,
            )
            added.add(module)
            html[id] = entry.html
        }

        return MergePlan(
            modules = existing + added,
            html = html,
            added = added.size,
            renamed = renamed,
            reidentified = reidentified,
        )
    }
}
