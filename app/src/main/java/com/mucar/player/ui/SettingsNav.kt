package com.mucar.player.ui

/**
 * 设置页显式导航栈（纯逻辑，可单测）。
 * 首页只保留六个一级分类；插件因管理较长保留为媒体库子页，
 * 其余功能都在所属分类页内分区展示，不再层层嵌套。
 * 栈以页面名列表保存，便于 rememberSaveable 跨配置变化/进程回收恢复；
 * 系统返回与顶栏返回共用同一 pop 逻辑，栈底时交回外层路由。
 */
enum class SettingsPage(val title: String) {
    Root("设置"),
    Appearance("外观与首页"),
    Playback("播放与音效"),
    Lyrics("歌词与通知"),
    Library("媒体库与在线"),
    Plugins("插件"),
    Network("网络与存储"),
    Downloads("下载管理"),
    Data("数据与关于"),
}

object SettingsNav {
    fun initial(): List<String> = listOf(SettingsPage.Root.name)

    /** 清理旧版本/脏数据留下的页面名，保证栈底始终是 Root。 */
    fun sanitize(stack: List<String>): List<String> {
        val valid = SettingsPage.entries.map { it.name }.toSet()
        // 旧版本插件页名 JsSource 映射到 Plugins，升级后不丢导航栈
        val mapped = stack.map { if (it == "JsSource") SettingsPage.Plugins.name else it }
        val cleaned = mapped.filter { it in valid }
            .fold(mutableListOf<String>()) { acc, name ->
                if (acc.lastOrNull() != name) acc += name
                acc
            }
        return if (cleaned.firstOrNull() == SettingsPage.Root.name) {
            cleaned
        } else {
            initial() + cleaned.filter { it != SettingsPage.Root.name }
        }
    }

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
