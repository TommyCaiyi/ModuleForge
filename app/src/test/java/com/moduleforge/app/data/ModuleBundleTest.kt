package com.moduleforge.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ModuleBundleTest {

    private val htmlA = "<!DOCTYPE html><html><head><title>番茄钟</title></head><body>A</body></html>"
    private val htmlB = "<!DOCTYPE html><html><head><title>记账本</title></head><body>B</body></html>"

    private fun module(
        id: String,
        name: String,
        description: String = "",
        usesAI: Boolean = false,
        emoji: String = "🧩",
    ) = Module(
        id = id,
        name = name,
        description = description,
        requirement = "需求 $name",
        createdAt = 1000L,
        updatedAt = 2000L,
        usesAI = usesAI,
        emoji = emoji,
    )

    @Test
    fun `bundle round trip keeps metadata and html`() {
        val entries = listOf(
            module("a", "番茄钟", "25 分钟专注", usesAI = true, emoji = "🍅") to htmlA,
            module("b", "记账本", "记录收支") to htmlB,
        )
        val text = ModuleBundle.build(entries, exportedAt = 123L)

        assertTrue(ModuleBundle.isBundle(text.toByteArray()))

        val parsed = ModuleBundle.parse(text.toByteArray())
        assertEquals(2, parsed.size)
        assertEquals("a", parsed[0].id)
        assertEquals("番茄钟", parsed[0].name)
        assertEquals("25 分钟专注", parsed[0].description)
        assertEquals("需求 番茄钟", parsed[0].requirement)
        assertEquals(1000L, parsed[0].createdAt)
        assertEquals(2000L, parsed[0].updatedAt)
        assertTrue(parsed[0].usesAI)
        assertEquals("🍅", parsed[0].emoji)
        assertEquals(htmlA, parsed[0].html)
        assertEquals(htmlB, parsed[1].html)
    }

    @Test
    fun `html file is not treated as bundle`() {
        assertFalse(ModuleBundle.isBundle(htmlA.toByteArray()))
        assertFalse(ModuleBundle.isBundle("plain text".toByteArray()))
        assertFalse(ModuleBundle.isBundle(ByteArray(0)))
    }

    @Test
    fun `bundle file name is readable and json`() {
        val name = ModuleBundle.fileName(0L)
        assertTrue(name, name.contains("全部模块"))
        assertTrue(name, name.endsWith(".json"))
    }

    @Test
    fun `parse rejects empty file`() {
        val message = failure { ModuleBundle.parse(ByteArray(0)) }
        assertTrue(message, message.contains("空"))
    }

    @Test
    fun `parse rejects non bundle json`() {
        val message = failure { ModuleBundle.parse("""{"a":1}""".toByteArray()) }
        assertTrue(message, message.contains("导出"))
        assertTrue(message, message.contains(".json"))
    }

    @Test
    fun `parse rejects newer version`() {
        val text = """{"format":"${ModuleBundle.FORMAT}","version":${ModuleBundle.VERSION + 1},"modules":[]}"""
        val message = failure { ModuleBundle.parse(text.toByteArray()) }
        assertTrue(message, message.contains("版本"))
    }

    @Test
    fun `parse rejects bundle without modules`() {
        val empty = """{"format":"${ModuleBundle.FORMAT}","version":1,"modules":[]}"""
        val message = failure { ModuleBundle.parse(empty.toByteArray()) }
        assertTrue(message, message.contains("没有可导入"))
    }

    @Test
    fun `parse rejects module with blank html`() {
        val text = ModuleBundle.build(listOf(module("a", "空模块") to " "))
        val message = failure { ModuleBundle.parse(text.toByteArray()) }
        assertTrue(message, message.contains("空模块"))
        assertTrue(message, message.contains("为空"))
    }

    @Test
    fun `parse rejects module that is not html`() {
        val text = ModuleBundle.build(listOf(module("a", "文本模块") to "just text"))
        val message = failure { ModuleBundle.parse(text.toByteArray()) }
        assertTrue(message, message.contains("文本模块"))
        assertTrue(message, message.contains("HTML"))
    }

    @Test
    fun `parse rejects single module over single import limit`() {
        val bigHtml = "<html><body>" + "a".repeat(ModuleTransfer.MAX_IMPORT_BYTES) + "</body></html>"
        val text = ModuleBundle.build(listOf(module("a", "超大模块") to bigHtml))
        val message = failure { ModuleBundle.parse(text.toByteArray()) }
        assertTrue(message, message.contains("超大模块"))
        assertTrue(message, message.contains("超过"))
    }

    @Test
    fun `parse rejects bundle over total limit`() {
        val bytes = ByteArray(ModuleBundle.MAX_BUNDLE_BYTES + 1) { 'a'.code.toByte() }
        val message = failure { ModuleBundle.parse(bytes) }
        assertTrue(message, message.contains("过大"))
    }

    @Test
    fun `merge resolves id and name conflicts`() {
        val existing = listOf(module("same", "记账本"), module("keep", "日历"))
        val entries = listOf(
            ModuleBundle.Entry(
                id = "same",
                name = "记账本",
                description = "",
                requirement = "",
                createdAt = 1L,
                updatedAt = 2L,
                usesAI = false,
                emoji = "🧩",
                html = htmlA,
            ),
            ModuleBundle.Entry(
                id = "fresh",
                name = "日历",
                description = "",
                requirement = "",
                createdAt = 1L,
                updatedAt = 2L,
                usesAI = false,
                emoji = "🧩",
                html = htmlB,
            ),
        )
        var counter = 0
        val plan = ModuleBundle.planMerge(existing, entries) { "new-${counter++}" }

        assertEquals(4, plan.modules.size)
        assertEquals(2, plan.added)
        assertEquals(2, plan.renamed)
        // 只有第一条的 id 与已有模块冲突，第二条沿用合集里的 id
        assertEquals(1, plan.reidentified)
        // 原模块顺序与内容不变，导入模块按文件顺序追加
        assertEquals(listOf("记账本", "日历"), plan.modules.take(2).map { it.name })
        assertEquals(listOf("same", "keep"), plan.modules.take(2).map { it.id })
        assertEquals("new-0", plan.modules[2].id)
        assertEquals("记账本 (2)", plan.modules[2].name)
        assertEquals("日历 (2)", plan.modules[3].name)
        assertEquals(htmlA, plan.html["new-0"])
    }

    @Test
    fun `merge keeps id when there is no conflict`() {
        val entries = listOf(
            ModuleBundle.Entry(
                id = "only",
                name = "新模块",
                description = "说明",
                requirement = "",
                createdAt = 0L,
                updatedAt = 0L,
                usesAI = false,
                emoji = "非法图标",
                html = htmlA,
            )
        )
        val plan = ModuleBundle.planMerge(emptyList(), entries) { "unused" }

        assertEquals("only", plan.modules.single().id)
        assertEquals("新模块", plan.modules.single().name)
        assertEquals("说明", plan.modules.single().description)
        assertEquals(ModuleEmoji.DEFAULT, plan.modules.single().emoji)
        assertEquals(0, plan.renamed)
        assertEquals(0, plan.reidentified)
        assertNotEquals(0L, plan.modules.single().createdAt)
    }

    @Test
    fun `merge dedupes ids repeated inside the bundle`() {
        val entry = ModuleBundle.Entry(
            id = "dup",
            name = "同名",
            description = "",
            requirement = "",
            createdAt = 1L,
            updatedAt = 1L,
            usesAI = false,
            emoji = "🧩",
            html = htmlA,
        )
        var counter = 0
        val plan = ModuleBundle.planMerge(emptyList(), listOf(entry, entry)) { "n${counter++}" }

        assertEquals(2, plan.modules.size)
        assertEquals(listOf("dup", "n0"), plan.modules.map { it.id })
        assertEquals(listOf("同名", "同名 (2)"), plan.modules.map { it.name })
        assertEquals(1, plan.renamed)
        assertEquals(1, plan.reidentified)
    }

    @Test
    fun `single module export keeps every index field`() {
        val source = module("a", "番茄钟", "25 分钟专注", usesAI = true, emoji = "🍅")
            .copy(lastUsedAt = 5000L, usageUntracked = false)
        val text = ModuleBundle.build(listOf(source to htmlA), exportedAt = 1L)

        // 单模块导出与整库导出是同一套结构，modules 里只有一条
        val root = org.json.JSONObject(text)
        assertEquals(ModuleBundle.FORMAT, root.getString("format"))
        assertEquals(1, root.getJSONArray("modules").length())

        val parsed = ModuleBundle.parse(text.toByteArray()).single()
        assertEquals("a", parsed.id)
        assertEquals("番茄钟", parsed.name)
        assertEquals("25 分钟专注", parsed.description)
        assertEquals("需求 番茄钟", parsed.requirement)
        assertEquals(1000L, parsed.createdAt)
        assertEquals(2000L, parsed.updatedAt)
        assertTrue(parsed.usesAI)
        assertEquals("🍅", parsed.emoji)
        assertEquals(5000L, parsed.lastUsedAt)
        assertFalse(parsed.usageUntracked)
        assertEquals(htmlA, parsed.html)
    }

    @Test
    fun `legacy bundle without usage fields imports as untracked`() {
        val legacy = """
            {"format":"${ModuleBundle.FORMAT}","version":1,"count":1,"modules":[
              {"id":"old","name":"旧模块","description":"","requirement":"",
               "createdAt":10,"updatedAt":20,"usesAI":false,"emoji":"","html":"$htmlA"}
            ]}
        """.trimIndent()

        val entry = ModuleBundle.parse(legacy.toByteArray()).single()

        // 旧文件没有使用记录：不能猜成「从未使用」，也不能编一个使用时间
        assertEquals(null, entry.lastUsedAt)
        assertTrue(entry.usageUntracked)
        val plan = ModuleBundle.planMerge(emptyList(), listOf(entry)) { "x" }
        assertEquals(null, plan.modules.single().lastUsedAt)
        assertTrue(plan.modules.single().usageUntracked)
    }

    @Test
    fun `single export file name is module name plus json`() {
        assertEquals("番茄钟.json", ModuleBundle.singleFileName("番茄钟"))
        assertEquals("a_b.json", ModuleBundle.singleFileName("a/b"))
        assertTrue(ModuleBundle.singleFileName("   ").endsWith(".json"))
    }

    @Test
    fun `merge restores usage fields instead of forcing untracked`() {
        val entry = ModuleBundle.Entry(
            id = "used",
            name = "用过的模块",
            description = "",
            requirement = "",
            createdAt = 1L,
            updatedAt = 2L,
            usesAI = false,
            emoji = "🧩",
            html = htmlA,
            lastUsedAt = 9000L,
            usageUntracked = false,
        )

        val merged = ModuleBundle.planMerge(emptyList(), listOf(entry)) { "x" }.modules.single()

        assertEquals(9000L, merged.lastUsedAt)
        assertFalse(merged.usageUntracked)
    }

    private fun failure(block: () -> Unit): String {
        try {
            block()
            fail("应当抛出 BundleException")
        } catch (e: ModuleBundle.BundleException) {
            return e.message.orEmpty()
        }
        return ""
    }
}
