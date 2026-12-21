package com.mucar.player.ui

/**
 * 设置页显式导航栈（纯逻辑，可单测）。
 * 栈以页面名列表保存，便于 rememberSaveable 跨配置变化/进程回收恢复；
 * 系统返回与顶栏返回共用同一 pop 逻辑，栈底时交回外层路由。
 */
enum class SettingsPage(val title: String) {
    Root("设置"),
    Appearance("外观"),
    Playback("播放"),
    Lyrics("歌词与通知"),
    Lockscreen("锁屏 / 通知歌词"),
    Notification("通知与超级岛"),
    Library("媒体库"),
    Online("在线补全"),
    JsSource("JS 音源"),
    Network("网络与存储"),
    Diagnostics("数据与诊断"),
    About("关于"),
}

object SettingsNav {
    fun initial(): List<String> = listOf(SettingsPage.Root.name)

    fun current(stack: List<String>): SettingsPage =
        stack.lastOrNull()?.let { name ->
            runCatching { SettingsPage.valueOf(name) }.getOrNull()
        } ?: SettingsPage.Root

    /** 入栈；已在栈顶的页面不重复入栈（防连点叠页）。 */
    fun push(stack: List<String>, page: SettingsPage): List<String> =
        if (current(stack) == page) stack else stack + page.name

    /** 出栈；栈底（只剩 Root）时原样返回，由外层处理返回。 */
    fun pop(stack: List<String>): List<String> =
        if (stack.size <= 1) initial() else stack.dropLast(1)

    fun canPop(stack: List<String>): Boolean = stack.size > 1
}
