package com.moduleforge.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ModuleEmojiTest {

    @Test
    fun `accepts single emoji`() {
        assertEquals("🍅", ModuleEmoji.sanitize("🍅"))
        assertEquals("🧩", ModuleEmoji.sanitize(" 🧩 "))
        assertEquals("❤️", ModuleEmoji.sanitize("❤️"))
        assertEquals("☀", ModuleEmoji.sanitize("☀"))
    }

    @Test
    fun `falls back for missing or empty`() {
        assertEquals(ModuleEmoji.DEFAULT, ModuleEmoji.sanitize(null))
        assertEquals(ModuleEmoji.DEFAULT, ModuleEmoji.sanitize(""))
        assertEquals(ModuleEmoji.DEFAULT, ModuleEmoji.sanitize("   "))
    }

    @Test
    fun `falls back for words instead of emoji`() {
        assertEquals(ModuleEmoji.DEFAULT, ModuleEmoji.sanitize("番茄钟"))
        assertEquals(ModuleEmoji.DEFAULT, ModuleEmoji.sanitize("tomato"))
        assertEquals(ModuleEmoji.DEFAULT, ModuleEmoji.sanitize("🍅 tomato"))
    }

    @Test
    fun `falls back for multiple emoji or overlong text`() {
        assertEquals(ModuleEmoji.DEFAULT, ModuleEmoji.sanitize("🍅🍅"))
        assertEquals(ModuleEmoji.DEFAULT, ModuleEmoji.sanitize("🧩🧩🧩"))
        assertEquals(ModuleEmoji.DEFAULT, ModuleEmoji.sanitize("x".repeat(30)))
        assertEquals(ModuleEmoji.DEFAULT, ModuleEmoji.sanitize("🍅✅📅"))
    }
}
