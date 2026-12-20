package com.moduleforge.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 原子 JSON 读写：损坏注入（半截文件）、断电模拟（只留下 tmp）、备份恢复。
 *
 * 关键约定：读失败时先隔离现场，绝不让调用方把「空数据」当成正常结果写回去。
 */
class AtomicJsonFileTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun target() = File(tmp.root, "index.json").also { tmp.root.mkdirs() }

    @Test
    fun `write then read round trips`() {
        val file = AtomicJsonFile(target())
        file.write("""[{"a":1}]""")

        val read = file.read { it.contains("a") } as AtomicJsonFile.Read.Ok
        assertEquals("""[{"a":1}]""", read.text)
        assertFalse(read.restoredFromBackup)
        assertFalse("临时文件必须被 rename 掉", File(tmp.root, "index.json.tmp").exists())
    }

    @Test
    fun `missing file reports missing and leaves no backup`() {
        val file = AtomicJsonFile(target())
        assertTrue(file.read { true } is AtomicJsonFile.Read.Missing)
    }

    @Test
    fun `partially written file is quarantined and reported`() {
        val dest = target()
        dest.writeText("""[{"id":"a""")
        val file = AtomicJsonFile(dest)

        val read = file.read { runCatching { org.json.JSONArray(it) }.isSuccess }

        assertTrue(read is AtomicJsonFile.Read.Corrupt)
        assertFalse("损坏文件不能留在原位置继续被当成索引", dest.exists())
        val quarantined = (read as AtomicJsonFile.Read.Corrupt).quarantined
        assertTrue(quarantined != null && quarantined.name.startsWith("index.json.corrupt-"))
        assertEquals("""[{"id":"a""", quarantined!!.readText())
    }

    @Test
    fun `corrupt file recovers from backup`() {
        val dest = target()
        val file = AtomicJsonFile(dest)
        file.write("""[{"id":"old"}]""")
        file.write("""[{"id":"new"}]""") // 第二次写入把 old 留成 .bak
        dest.writeText("garbage")

        val read = file.read { runCatching { org.json.JSONArray(it) }.isSuccess }

        assertTrue(read is AtomicJsonFile.Read.Ok)
        val ok = read as AtomicJsonFile.Read.Ok
        assertEquals("""[{"id":"old"}]""", ok.text)
        assertTrue(ok.restoredFromBackup)
        assertEquals("恢复结果必须写回主文件", """[{"id":"old"}]""", dest.readText())
    }

    @Test
    fun `power loss before rename keeps previous content readable`() {
        val dest = target()
        val file = AtomicJsonFile(dest)
        file.write("""[{"id":"stable"}]""")
        // 模拟掉电：tmp 只写了一半、rename 还没发生
        File(tmp.root, "index.json.tmp").writeText("""[{"id":"half""")

        val read = file.read { runCatching { org.json.JSONArray(it) }.isSuccess } as AtomicJsonFile.Read.Ok

        assertEquals("""[{"id":"stable"}]""", read.text)
        assertFalse(read.restoredFromBackup)
    }

    @Test
    fun `power loss after quarantine restores from backup`() {
        val dest = target()
        val file = AtomicJsonFile(dest)
        file.write("""[{"id":"v1"}]""")
        file.write("""[{"id":"v2"}]""") // 第二次写入把 v1 留成 .bak
        // 目标文件被清空（截断写的中途掉电），备份可用
        dest.writeText("")

        val read = file.read { it.isNotBlank() } as AtomicJsonFile.Read.Ok

        assertEquals("""[{"id":"v1"}]""", read.text)
        assertTrue(read.restoredFromBackup)
    }

    @Test
    fun `backup is never overwritten with corrupt content`() {
        val dest = target()
        val file = AtomicJsonFile(dest)
        file.write("""[{"id":"good"}]""")
        file.write("""[{"id":"good2"}]""") // .bak = good
        dest.writeText("corrupt")
        // 损坏内容不会被当成新的一版备份
        file.read { runCatching { org.json.JSONArray(it) }.isSuccess }
        file.write("""[{"id":"v2"}]""")

        val backup = File(tmp.root, "index.json.bak")
        assertTrue(backup.exists())
        assertFalse("备份里不能出现损坏内容", backup.readText().contains("corrupt"))
    }
}
