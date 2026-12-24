package com.mucar.player.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设置页导航栈纯逻辑测试：入栈去重、逐级回退、栈底交回外层、脏数据恢复。 */
class SettingsNavTest {

    @Test
    fun pushAndPopThroughSubPages() {
        var stack = SettingsNav.initial()
        assertEquals(SettingsPage.Root, SettingsNav.current(stack))
        assertFalse(SettingsNav.canPop(stack))

        stack = SettingsNav.push(stack, SettingsPage.Library)
        stack = SettingsNav.push(stack, SettingsPage.Plugins)
        assertEquals(SettingsPage.Plugins, SettingsNav.current(stack))
        assertTrue(SettingsNav.canPop(stack))

        stack = SettingsNav.pop(stack)
        assertEquals(SettingsPage.Library, SettingsNav.current(stack))
        stack = SettingsNav.pop(stack)
        assertEquals(SettingsPage.Root, SettingsNav.current(stack))
        assertFalse(SettingsNav.canPop(stack))
    }

    @Test
    fun popAtRootStaysAtRoot() {
        val stack = SettingsNav.pop(SettingsNav.initial())
        assertEquals(listOf(SettingsPage.Root.name), stack)
    }

    @Test
    fun pushSamePageDoesNotStackDuplicates() {
        var stack = SettingsNav.push(SettingsNav.initial(), SettingsPage.Library)
        stack = SettingsNav.push(stack, SettingsPage.Library)
        assertEquals(2, stack.size)
        // MusicFree 插件子页正常入栈
        stack = SettingsNav.push(stack, SettingsPage.Plugins)
        assertEquals(SettingsPage.Plugins, SettingsNav.current(stack))
        assertEquals(SettingsPage.Library, SettingsNav.current(SettingsNav.pop(stack)))
    }

    @Test
    fun corruptStackFallsBackToRoot() {
        assertEquals(SettingsPage.Root, SettingsNav.current(emptyList()))
        assertEquals(SettingsPage.Root, SettingsNav.current(listOf("NoSuchPage")))
        assertEquals("歌词与通知", SettingsPage.Lyrics.title)
        assertEquals("数据与关于", SettingsPage.Data.title)
        // 旧版本已删除的页面名会被 sanitize 清掉，不会卡在未知页
        assertEquals(
            listOf("Root", "Lyrics"),
            SettingsNav.sanitize(listOf("Root", "Lyrics", "Lockscreen")),
        )
        assertEquals(
            listOf("Root", "Data"),
            SettingsNav.sanitize(listOf("About", "Data", "Data")),
        )
    }
}
