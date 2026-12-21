package com.mucar.player.ui

/**
 * 设置搜索索引（纯逻辑，可单测）：标题 + 关键词 → 目标页面 + 锚点。
 * 点结果跳到对应分类页并高亮锚点行（见 SettingsCommon.settingsAnchor）。
 * 新增设置项时在这里加一条，anchor 必须与行上的 anchor 参数一致。
 */
object SettingsSearch {

    data class Entry(
        val anchor: String,
        val title: String,
        val keywords: String,
        val page: SettingsPage,
    )

    val entries: List<Entry> = listOf(
        // 外观
        Entry("appearance.dynamicColor", "封面动态取色", "取色 主题 颜色 动态", SettingsPage.Appearance),
        Entry("appearance.glass", "玻璃质感", "玻璃 磨砂 liquid glass", SettingsPage.Appearance),
        Entry("appearance.lyricsColor", "歌词填色", "歌词颜色 高亮 色块", SettingsPage.Appearance),
        Entry("appearance.weather", "首页问候天气", "天气 定位 问候 场景 温度", SettingsPage.Appearance),
        // 播放
        Entry("playback.restore", "启动时恢复上次播放", "恢复 启动 继续播放 会话", SettingsPage.Playback),
        Entry("playback.headset", "耳机按键控制", "耳机 线控 双击 三击", SettingsPage.Playback),
        Entry("playback.btDisconnect", "蓝牙断开自动暂停", "蓝牙 断开 暂停 车机", SettingsPage.Playback),
        Entry("playback.btReconnect", "蓝牙重连后自动继续", "蓝牙 重连 继续", SettingsPage.Playback),
        Entry("playback.transition", "衔接方式", "交叉淡化 crossfade 淡出淡入 直接切换 切歌", SettingsPage.Playback),
        Entry("playback.albumGapless", "整张专辑不交叉", "专辑 无缝 gapless", SettingsPage.Playback),
        Entry("playback.autoMix", "智能混音", "automix 对拍 节拍 dj 混音", SettingsPage.Playback),
        Entry("playback.autoMixStrength", "混音强度", "轻柔 标准 强劲 强度 automix", SettingsPage.Playback),
        Entry("playback.sleepDefault", "睡眠定时默认", "睡眠 定时 默认 自动暂停", SettingsPage.Playback),
        Entry("playback.speedDefault", "播放倍速默认", "倍速 速度 默认 1.5x 变速", SettingsPage.Playback),
        Entry("playback.effectPreset", "音效预设", "音效 预设 eq 均衡器 preset", SettingsPage.Playback),
        // 歌词与通知
        Entry("lyrics.status", "歌词状态", "歌词 检查 来源", SettingsPage.Lyrics),
        Entry("lyrics.allFiles", "所有文件访问", "lrc 同目录 权限 所有文件", SettingsPage.Lyrics),
        Entry("lyrics.floating", "桌面浮动歌词", "悬浮 浮动歌词 桌面", SettingsPage.Lyrics),
        Entry("lyrics.lockscreenNav", "锁屏 / 通知歌词", "锁屏 通知栏 蓝牙 歌手行", SettingsPage.Lyrics),
        Entry("lyrics.notificationNav", "通知与超级岛", "通知 超级岛 焦点通知 小米", SettingsPage.Lyrics),
        Entry("lockscreen.inNotification", "通知栏显示歌词", "通知栏 歌词 卡片", SettingsPage.Lockscreen),
        Entry("lockscreen.replaceArtist", "锁屏显示歌词", "锁屏 歌手行 歌词", SettingsPage.Lockscreen),
        Entry("lockscreen.toBluetooth", "蓝牙设备尝试显示歌词", "蓝牙 avrcp 专辑字段 车机 手环", SettingsPage.Lockscreen),
        Entry("lockscreen.btPriority", "蓝牙播放时优先锁屏歌词", "蓝牙 锁屏 优先", SettingsPage.Lockscreen),
        Entry("notification.selfCheck", "通知自检", "通知 检查 播放条", SettingsPage.Notification),
        Entry("notification.test", "发一条测试通知", "测试通知", SettingsPage.Notification),
        Entry("notification.system", "打开系统的通知设置", "系统通知设置 锁屏通知", SettingsPage.Notification),
        Entry("notification.focus", "小米焦点通知 / 超级岛", "超级岛 焦点通知 小米 hyperos", SettingsPage.Notification),
        // 媒体库
        Entry("library.rescan", "重新扫描音乐", "扫描 曲库 刷新", SettingsPage.Library),
        Entry("library.rematch", "重新匹配当前歌曲", "匹配 封面 歌词 详情 重查", SettingsPage.Library),
        Entry("library.onlineNav", "在线补全", "联网 补全 刮削 qq 网易云", SettingsPage.Library),
        Entry("library.jsNav", "JS 音源（自定义源）", "js 音源 lx 脚本 自定义", SettingsPage.Library),
        Entry("library.health", "曲库健康", "健康 缺封面 缺歌词 缺详情 批量补全 扫描", SettingsPage.Library),
        Entry("online.enabled", "允许联网补全", "联网 在线 补全 总开关", SettingsPage.Online),
        Entry("online.autoLyrics", "自动补歌词", "自动 歌词 联网", SettingsPage.Online),
        Entry("online.autoCover", "自动补封面", "自动 封面 联网", SettingsPage.Online),
        Entry("js.enabled", "启用 JS 音源", "js 音源 启用 脚本", SettingsPage.JsSource),
        // 网络与存储
        Entry("network.navidrome", "Navidrome 音乐库", "navidrome subsonic nas 服务器 直连", SettingsPage.Network),
        Entry("network.cache", "缓存管理", "缓存 清理 占用 封面 歌词 节拍 天气 存储", SettingsPage.Network),
        Entry("network.storage", "存储占用", "存储 占用 空间 下载 大小", SettingsPage.Network),
        Entry("network.downloads", "已下载歌曲", "下载 批量删除 已下载 download", SettingsPage.Network),
        Entry("network.pageSize", "Navidrome 每页条数", "每页 条数 分页 pagesize", SettingsPage.Network),
        // 数据与诊断 / 关于
        Entry("diagnostics.permissions", "权限总览", "权限 通知 所有文件 悬浮窗 定位 授权", SettingsPage.Diagnostics),
        Entry("diagnostics.playback", "播放诊断", "诊断 没声音 播不了", SettingsPage.Diagnostics),
        Entry("diagnostics.crash", "查看崩溃记录", "崩溃 闪退 日志", SettingsPage.Diagnostics),
        Entry("diagnostics.backupExport", "导出数据备份", "备份 导出 json", SettingsPage.Diagnostics),
        Entry("diagnostics.backupImport", "导入数据备份", "备份 导入 恢复", SettingsPage.Diagnostics),
        Entry("diagnostics.log", "诊断日志", "日志 debug 复制 分享", SettingsPage.Diagnostics),
        Entry("about.version", "关于 MuMusic", "版本 关于", SettingsPage.About),
        Entry("about.update", "检查更新", "检查更新 github release 新版本 升级", SettingsPage.About),
        Entry("about.changelog", "更新日志", "更新日志 changelog 本版更新", SettingsPage.About),
        // 分区重置（anchor 与 SettingsResetSection 一致）
        Entry("reset.appearance", "恢复外观默认设置", "恢复默认 重置 外观", SettingsPage.Appearance),
        Entry("reset.playback", "恢复播放默认设置", "恢复默认 重置 播放", SettingsPage.Playback),
        Entry("reset.lyrics", "恢复歌词与通知默认设置", "恢复默认 重置 歌词 通知", SettingsPage.Lyrics),
        Entry("reset.library", "恢复媒体库默认设置", "恢复默认 重置 媒体库 在线", SettingsPage.Library),
        Entry("reset.network", "恢复网络与存储默认设置", "恢复默认 重置 网络 存储", SettingsPage.Network),
    )

    /**
     * 搜索：空查询返回空；标题精确/前缀命中排最前，其次标题包含、关键词包含。
     * 大小写不敏感；多词查询要求每个词都命中（标题或关键词）。
     */
    fun search(query: String, limit: Int = 20): List<Entry> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val terms = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
        fun score(e: Entry): Int? {
            val title = e.title.lowercase()
            val hay = title + " " + e.keywords.lowercase()
            if (!terms.all { it in hay }) return null
            return when {
                title == q -> 0
                title.startsWith(q) -> 1
                q in title -> 2
                terms.all { it in title } -> 3
                else -> 4
            }
        }
        return entries.mapNotNull { e -> score(e)?.let { e to it } }
            .sortedWith(compareBy<Pair<Entry, Int>> { it.second }.thenBy { it.first.title })
            .take(limit)
            .map { it.first }
    }
}
