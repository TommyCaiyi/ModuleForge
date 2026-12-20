package com.moduleforge.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 一个由大模型生成的功能模块。HTML 源码保存在私有目录中，元数据以 JSON 形式持久化。
 *
 * 列表顺序即 JSON 数组顺序，完全由用户拖动排序决定；旧版本写入的 `enabled` 字段会被忽略，
 * 停用过的模块升级后一律视为正常可用。
 */
data class Module(
    val id: String,
    val name: String,
    val description: String,
    val requirement: String,
    val createdAt: Long,
    val updatedAt: Long,
    val usesAI: Boolean = false,
    val emoji: String = ModuleEmoji.DEFAULT,
    /** 最后一次打开/运行该模块的时间；null 表示没有记录（从未打开，或没有可信记录）。 */
    val lastUsedAt: Long? = null,
    /**
     * true = 升级前的旧数据，或外部导入的文件：没有可信的使用记录。
     *
     * 这类模块在清理页里单独标注「使用记录未知」，不能被当成「从未使用」——
     * 旧版本根本没记过使用时间，把它们算成从未使用会误删正在用的模块。
     */
    val usageUntracked: Boolean = false,
)

/**
 * 模块索引与源码的落盘实现。
 *
 * 两条硬约束：
 * 1. **id 只能是受限字符集**（[ModuleId]）。id 会拼成目录名、SharedPreferences 文件名，
 *    未校验时 `{"id":"../shared_prefs"}` 这样的导入文件可以在私有目录外建目录，
 *    后续删除该模块会连带 `deleteRecursively()` 删掉任意目录。
 *    这里在写入 / 读取 / 删除三处都用 canonical path 复核一遍，作为解析层之外的兜底。
 * 2. **索引只做原子写**（[AtomicJsonFile]）。索引损坏时先隔离现场再尝试 `.bak` 恢复，
 *    恢复不了就按磁盘上的模块目录重建；绝不用空列表覆盖已有索引。
 */
class ModuleRepository(context: Context) {

    /** 索引读取过程中发生过的异常情况，供 UI 给出可见提示。 */
    sealed interface IndexIssue {
        /** 索引损坏，已用 `.bak` 恢复（最近一次写入可能丢失）。 */
        data class RecoveredFromBackup(val quarantined: File?) : IndexIssue

        /** 索引损坏且无可用备份，已按磁盘上的模块目录重建。 */
        data class RebuiltFromDisk(val count: Int, val quarantined: File?) : IndexIssue

        /** 索引损坏且磁盘上也没有可恢复的模块：保持空库，但不覆盖任何文件。 */
        data class Unavailable(val quarantined: File?) : IndexIssue
    }

    private val root = File(context.filesDir, "modules").apply { mkdirs() }
    private val indexFile = File(root, "index.json")
    private val index = AtomicJsonFile(indexFile)

    @Volatile
    var lastIndexIssue: IndexIssue? = null
        private set

    // ---------------------------------------------------------------- 路径安全

    /**
     * id → 模块目录；非法 id 或规范化后跑到 [root] 之外时返回 null。
     *
     * 解析层已经把 id 收窄到 `[A-Za-z0-9_-]`，这里是第二道防线：
     * 任何绕过解析层写进索引的历史数据也不会把 IO 落到别的目录。
     */
    private fun safeDir(id: String): File? {
        if (!ModuleId.isValid(id)) return null
        val base = runCatching { root.canonicalFile }.getOrNull() ?: return null
        val dir = File(root, id)
        val canonical = runCatching { dir.canonicalFile }.getOrNull() ?: return null
        if (!canonical.path.startsWith(base.path + File.separator)) return null
        return canonical
    }

    private fun requireDir(id: String): File =
        safeDir(id) ?: throw IllegalArgumentException("非法的模块 id：$id")

    fun moduleDir(id: String): File = requireDir(id)

    fun htmlFile(id: String): File? = safeDir(id)?.let { File(it, "index.html") }

    // ---------------------------------------------------------------- 索引

    @Synchronized
    fun loadAll(): List<Module> {
        lastIndexIssue = null
        val read = index.read { text -> runCatching { JSONArray(text) }.isSuccess }
        return when (read) {
            is AtomicJsonFile.Read.Missing -> emptyList()
            is AtomicJsonFile.Read.Ok -> {
                if (read.restoredFromBackup) {
                    lastIndexIssue = IndexIssue.RecoveredFromBackup(null)
                }
                parseIndex(read.text)
            }

            is AtomicJsonFile.Read.Corrupt -> recoverFromDisk(read.quarantined)
        }
    }

    private fun parseIndex(raw: String): List<Module> {
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val result = ArrayList<Module>(array.length())
        // 旧版本的索引里没有使用时间字段：这类模块迁移为「使用记录未知」，并立刻写回新格式
        var needsMigration = false
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val rawId = obj.optString("id")
            var id = ModuleId.sanitize(rawId)
            if (id == null) {
                // 历史数据/手工改过的索引里可能出现非法 id：分配新 id 并同步改名目录，尽量保住内容
                id = newId()
                migrateDir(rawId, id)
                needsMigration = true
            }
            val hasUsage =
                obj.has(KEY_LAST_USED) || obj.has(KEY_USAGE_UNTRACKED)
            if (!hasUsage) needsMigration = true
            result.add(
                Module(
                    id = id,
                    name = obj.optString("name", "未命名模块"),
                    description = obj.optString("description", ""),
                    requirement = obj.optString("requirement", ""),
                    createdAt = obj.optLong("createdAt", 0L),
                    updatedAt = obj.optLong("updatedAt", 0L),
                    usesAI = obj.optBoolean("usesAI", false),
                    // 旧数据没有 emoji 字段，或存了非法值，都回退到默认图标
                    emoji = ModuleEmoji.sanitize(obj.optString("emoji", "")),
                    lastUsedAt = if (hasUsage) {
                        obj.optLong(KEY_LAST_USED, 0L).takeIf { it > 0L }
                    } else {
                        null
                    },
                    usageUntracked = if (hasUsage) {
                        obj.optBoolean(KEY_USAGE_UNTRACKED, false)
                    } else {
                        true
                    },
                )
            )
        }
        if (needsMigration) runCatching { saveAll(result) }
        // 保持 JSON 中的顺序：这是用户拖动排序后的结果
        return result
    }

    /**
     * 索引损坏时的恢复：按磁盘上的模块目录重建索引。
     *
     * 只有真的找到模块时才写新索引；一个都找不到就保持空库、不落盘，
     * 损坏的原始文件已经被隔离成 `index.json.corrupt-<时间戳>`，随时可以人工取回。
     */
    private fun recoverFromDisk(quarantined: File?): List<Module> {
        val rebuilt = rebuildFromDisk()
        if (rebuilt.isEmpty()) {
            lastIndexIssue = IndexIssue.Unavailable(quarantined)
            return emptyList()
        }
        runCatching { saveAll(rebuilt) }
        lastIndexIssue = IndexIssue.RebuiltFromDisk(rebuilt.size, quarantined)
        return rebuilt
    }

    private fun rebuildFromDisk(): List<Module> {
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        if (dirs.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        val result = ArrayList<Module>(dirs.size)
        dirs.sortedBy { it.name }.forEach { dir ->
            val html = File(dir, "index.html")
            if (!html.isFile) return@forEach
            var id = dir.name
            if (!ModuleId.isValid(id)) {
                val fresh = newId()
                migrateDir(id, fresh)
                id = fresh
            }
            val raw = runCatching { html.readText() }.getOrNull() ?: return@forEach
            val modified = html.lastModified().takeIf { it > 0L } ?: now
            result.add(
                Module(
                    id = id,
                    name = ModuleTransfer.titleFromHtml(raw) ?: id.take(ModuleLimits.NAME_LENGTH),
                    description = "",
                    requirement = "",
                    createdAt = modified,
                    updatedAt = modified,
                    emoji = ModuleEmoji.DEFAULT,
                    // 重建出来的模块没有可信使用记录，清理页按「未知」处理
                    usageUntracked = true,
                )
            )
        }
        return result
    }

    @Synchronized
    fun saveAll(modules: List<Module>) {
        modules.firstOrNull { !ModuleId.isValid(it.id) }?.let {
            throw IllegalArgumentException("非法的模块 id：${it.id}")
        }
        val array = JSONArray()
        modules.forEach { m ->
            array.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("name", m.name)
                    put("description", m.description)
                    put("requirement", m.requirement)
                    put("createdAt", m.createdAt)
                    put("updatedAt", m.updatedAt)
                    put("usesAI", m.usesAI)
                    put("emoji", m.emoji)
                    // 始终写入这两个字段，旧版本升级后被改写过一次就永久带上迁移标记
                    put(KEY_LAST_USED, m.lastUsedAt ?: JSONObject.NULL)
                    put(KEY_USAGE_UNTRACKED, m.usageUntracked)
                }
            )
        }
        index.write(array.toString())
    }

    fun readHtml(id: String): String =
        runCatching { htmlFile(id)?.readText() }.getOrNull().orEmpty()

    /** 当前索引文件的原始内容，供批量导入失败时回滚（文件不存在时为 null）。 */
    fun readIndexRaw(): String? =
        if (indexFile.exists()) runCatching { indexFile.readText() }.getOrNull() else null

    /** 回滚索引文件：传 null 表示导入前本来就没有索引。 */
    fun restoreIndexRaw(raw: String?) {
        if (raw == null) {
            indexFile.delete()
        } else {
            index.write(raw)
        }
    }

    fun writeHtml(id: String, html: String) {
        val dir = requireDir(id).apply { mkdirs() }
        File(dir, "index.html").writeText(html)
    }

    fun deleteModule(id: String) {
        safeDir(id)?.deleteRecursively()
    }

    fun newId(): String = UUID.randomUUID().toString()

    /** 旧 id 的目录改名成新 id 的目录（只在旧路径确实位于模块根目录之内时进行）。 */
    private fun migrateDir(oldId: String?, newId: String) {
        if (oldId.isNullOrBlank() || oldId == newId) return
        val base = runCatching { root.canonicalFile }.getOrNull() ?: return
        val old = runCatching { File(root, oldId).canonicalFile }.getOrNull() ?: return
        if (!old.path.startsWith(base.path + File.separator)) return
        if (!old.isDirectory) return
        val target = File(root, newId)
        if (target.exists()) return
        runCatching { old.renameTo(target) }
    }

    private companion object {
        const val KEY_LAST_USED = "lastUsedAt"
        const val KEY_USAGE_UNTRACKED = "usageUntracked"
    }
}
