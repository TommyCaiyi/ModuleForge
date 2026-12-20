package com.moduleforge.app.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 单个 JSON 文件的原子读写。
 *
 * 写入：临时文件 → `fd.sync()` → 原子替换目标文件，并把上一版留成 `.bak`。
 * 读取：解析失败时先把损坏文件隔离成 `xxx.corrupt-<时间戳>`，再尝试用 `.bak` 恢复；
 *      两者都不可用时返回 [Read.Corrupt]，由调用方决定怎么提示，绝不返回「空数据」冒充正常。
 *
 * 这样即使写入过程中掉电/进程被杀，也只会留下「旧文件完好」或「新文件完好」两种状态，
 * 不会出现半截 JSON；而半截 JSON 一旦被当成空库再写回，就是不可逆的数据丢失。
 */
class AtomicJsonFile(val target: File) {

    val backup: File = File(target.parentFile, target.name + ".bak")

    sealed interface Read {
        /** 目标与备份都不存在：首次启动的正常状态。 */
        data object Missing : Read

        /** 读到可用内容。 [restoredFromBackup] 表示内容来自 `.bak` 恢复。 */
        data class Ok(val text: String, val restoredFromBackup: Boolean = false) : Read

        /** 目标损坏且没有可用备份；[quarantined] 是保留现场的文件。 */
        data class Corrupt(val quarantined: File?) : Read
    }

    fun read(isValid: (String) -> Boolean): Read {
        val exists = target.exists()
        if (exists) {
            val text = runCatching { target.readText() }.getOrNull()
            if (text != null && isValid(text)) return Read.Ok(text)
        }
        val fromBackup = readBackup(isValid)
        if (!exists) {
            // 目标不在（掉电时 rename 之前崩溃 / 被外部删除），备份可用就直接顶上
            return if (fromBackup != null) Read.Ok(fromBackup, restoredFromBackup = true) else Read.Missing
        }
        // 目标存在但内容不可用：先隔离现场，再尝试备份恢复
        val quarantined = quarantine()
        if (fromBackup != null) {
            runCatching { write(fromBackup) }
            return Read.Ok(fromBackup, restoredFromBackup = true)
        }
        return Read.Corrupt(quarantined)
    }

    /** 原子写入；失败抛 [IOException]，不会退化成「直接覆盖」。 */
    fun write(text: String) {
        val dir = target.parentFile ?: throw IOException("无法写入 ${target.name}：目录不存在")
        dir.mkdirs()
        if (target.exists()) keepBackup()
        writeAtomically(target, text)
    }

    private fun readBackup(isValid: (String) -> Boolean): String? {
        if (!backup.exists()) return null
        val text = runCatching { backup.readText() }.getOrNull() ?: return null
        return text.takeIf(isValid)
    }

    private fun keepBackup() {
        val current = runCatching { target.readText() }.getOrNull() ?: return
        if (current.isBlank()) return
        runCatching { writeAtomically(backup, current) }
    }

    private fun quarantine(): File? {
        val stamp = System.currentTimeMillis()
        val dest = File(target.parentFile, target.name + ".corrupt-" + stamp)
        return runCatching {
            if (target.renameTo(dest)) dest else null
        }.getOrNull()
    }

    private fun writeAtomically(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        try {
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (e: IOException) {
            // 少数文件系统不支持 ATOMIC_MOVE：退回到 rename（仍然是「换名」而不是截断覆盖）
            if (!tmp.renameTo(file)) {
                tmp.delete()
                throw IOException("写入 ${file.name} 失败", e)
            }
        }
    }
}
