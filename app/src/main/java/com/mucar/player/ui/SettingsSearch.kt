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
        // 外观与首页
        Entry("appearance.dynamicColor", "封面动态取色", "取色 主题 颜色 动态", SettingsPage.Appearance),
        Entry("appearance.glass", "玻璃质感", "玻璃 磨砂 liquid glass", SettingsPage.Appearance),
        Entry("appearance.lyricsColor", "歌词填色", "歌词颜色 高亮 色块", SettingsPage.Appearance),
        Entry("appearance.weather", "首页问候天气", "天气 定位 问候 场景 温度", SettingsPage.Appearance),
        // 播放与音效
        Entry("playback.restore", "启动时恢复上次播放", "恢复 启动 继续播放 会话", SettingsPage.Playback),
        Entry("playback.headset", "耳机按键控制", "耳机 线控 双击 三击", SettingsPage.Playback),
        Entry("playback.btDisconnect", "蓝牙断开自动暂停", "蓝牙 断开 暂停 车机", SettingsPage.Playback),
        Entry("playback.btReconnect", "蓝牙重连后自动继续", "蓝牙 重连 继续", SettingsPage.Playback),
        Entry("playback.transition", "衔接方式", "交叉淡化 crossfade 淡出淡入 直接切换 切歌", SettingsPage.Playback),
        Entry("playback.albumGapless", "整张专辑不交叉", "专辑 无缝 gapless", SettingsPage.Playback),
        Entry("playback.autoMix", "智能混音", "automix 对拍 节拍 dj 混音", SettingsPage.Playback),
        Entry("playback.autoMixStrength", "混音强度", "轻柔 标准 强劲 强度 automix", SettingsPage.Playback),
        Entry("playback.sleepDefault", "睡眠定时默认", "睡眠 定时 默认 自动暂停", SettingsPage.Playback),
        Entry("playback.sleepWaitTrackEnd", "定时关闭等当前曲放完", "睡眠 定时 等当前曲放完 曲终 暂停", SettingsPage.Playback),
        Entry("playback.simultaneous", "同时播放（不抢音频焦点）", "同时播放 音频焦点 audio focus 混音 抢占", SettingsPage.Playback),
        Entry("playback.speedDefault", "播放倍速默认", "倍速 速度 默认 1.5x 变速", SettingsPage.Playback),
        Entry("playback.effectPreset", "音效预设", "音效 预设 插件 mueffect eq 均衡器 preset 导入", SettingsPage.Playback),
        // 歌词与通知
        Entry("lyrics.status", "歌词状态", "歌词 检查 来源", SettingsPage.Lyrics),
        Entry("lyrics.allFiles", "所有文件访问", "lrc 同目录 权限 所有文件", SettingsPage.Lyrics),
        Entry("lyrics.translation", "显示歌词译文", "译文 翻译 双语 在线歌词", SettingsPage.Lyrics),
        Entry("lyrics.floating", "悬浮歌词", "悬浮 浮动歌词 桌面 状态栏", SettingsPage.Lyrics),
        Entry("lyrics.floatingMode", "悬浮歌词形态", "悬浮 桌面卡 状态栏条 形态", SettingsPage.Lyrics),
        Entry("lyrics.floatingLock", "悬浮歌词锁定位置", "悬浮 锁定 拖动 位置 穿透", SettingsPage.Lyrics),
        Entry("lyrics.floatingThrough", "悬浮歌词点击穿透", "悬浮 穿透 触摸 桌面卡", SettingsPage.Lyrics),
        Entry("lyrics.floatingTitle", "悬浮歌词显示歌名", "悬浮 歌名 显示 桌面卡", SettingsPage.Lyrics),
        Entry("lyrics.floatingBarShadow", "悬浮歌词文字阴影", "悬浮 阴影 状态栏条 文字", SettingsPage.Lyrics),
        Entry("lockscreen.inNotification", "通知栏显示歌词", "通知栏 歌词 卡片", SettingsPage.Lyrics),
        Entry("lockscreen.replaceArtist", "锁屏显示歌词", "锁屏 歌手行 歌词", SettingsPage.Lyrics),
        Entry("lockscreen.toBluetooth", "蓝牙设备尝试显示歌词", "蓝牙 avrcp 专辑字段 车机 手环", SettingsPage.Lyrics),
        Entry("lockscreen.btPriority", "蓝牙播放时优先锁屏歌词", "蓝牙 锁屏 优先", SettingsPage.Lyrics),
        Entry("notification.selfCheck", "通知自检", "通知 检查 播放条", SettingsPage.Lyrics),
        Entry("notification.test", "发一条测试通知", "测试通知", SettingsPage.Lyrics),
        Entry("notification.system", "打开系统的通知设置", "系统通知设置 锁屏通知", SettingsPage.Lyrics),
        Entry("notification.focus", "小米焦点通知 / 超级岛", "超级岛 焦点通知 小米 hyperos", SettingsPage.Lyrics),
        Entry("notification.batteryWhitelist", "加入电池优化白名单", "电池优化 白名单 后台 保活 省电", SettingsPage.Lyrics),
        Entry("notification.autoStart", "自启动管理（小米）", "自启动 小米 hyperos 后台 保活", SettingsPage.Lyrics),
        Entry("notification.powerPolicy", "省电策略 / 后台运行（小米）", "省电策略 后台运行 无限制 小米 hyperos", SettingsPage.Lyrics),
        // 媒体库与在线
        Entry("library.rescan", "重新扫描音乐", "扫描 曲库 刷新", SettingsPage.Library),
        Entry("library.scanDirs", "扫描目录", "扫描 目录 文件夹 白名单 黑名单 排除", SettingsPage.Library),
        Entry("library.rematch", "重新匹配当前歌曲", "匹配 封面 歌词 详情 重查", SettingsPage.Library),
        Entry("library.jsNav", "插件", "musicfree 插件 订阅 导入 榜单 推荐", SettingsPage.Library),
        Entry("library.health", "曲库健康", "健康 缺封面 缺歌词 缺详情 批量补全 扫描", SettingsPage.Library),
        Entry("online.enabled", "允许联网补全", "联网 在线 补全 总开关", SettingsPage.Library),
        Entry("online.autoLyrics", "自动补歌词", "自动 歌词 联网", SettingsPage.Library),
        Entry("online.autoCover", "自动补封面", "自动 封面 联网", SettingsPage.Library),
        Entry("js.enabled", "启用 MusicFree 插件", "musicfree 插件 启用", SettingsPage.Plugins),
        Entry("js.subscriptions", "插件订阅源", "订阅源 订阅清单 一键更新 自动更新 同步 更新全部", SettingsPage.Plugins),
        // 网络与存储
        Entry("network.navidrome", "Navidrome 音乐库", "navidrome subsonic nas 服务器 直连", SettingsPage.Network),
        Entry("network.cache", "缓存管理", "缓存 清理 占用 封面 歌词 节拍 天气 存储", SettingsPage.Network),
        Entry("network.storage", "存储占用", "存储 占用 空间 下载 大小", SettingsPage.Network),
        Entry("network.downloads", "已下载歌曲", "下载 批量删除 已下载 download", SettingsPage.Network),
        Entry("network.downloadQueue", "下载管理", "下载 队列 暂停 继续 重试 并发 download queue", SettingsPage.Downloads),
        Entry("network.pageSize", "Navidrome 每页条数", "每页 条数 分页 pagesize", SettingsPage.Network),
        Entry("network.cellularPlay", "移动网络播放", "移动网络 蜂窝 计费 流量 播放 在线", SettingsPage.Network),
        Entry("network.cellularDownload", "移动网络下载", "移动网络 蜂窝 计费 流量 下载 等待 wifi", SettingsPage.Network),
        Entry("network.playQuality", "在线播放音质", "在线 播放 音质 320k flac 高音质 码率", SettingsPage.Network),
        Entry("network.downloadQuality", "默认下载音质", "下载 音质 320k flac 高音质", SettingsPage.Network),
        Entry("network.downloadDir", "下载目录", "下载 目录 文件夹 saf 路径", SettingsPage.Network),
        Entry("network.lrcapi", "LrcAPI 歌词服务", "lrcapi 歌词 封面 nas 自建 鉴权 28883", SettingsPage.Network),
        // 数据与关于
        Entry("diagnostics.permissions", "权限总览", "权限 通知 所有文件 悬浮窗 定位 授权", SettingsPage.Data),
        Entry("diagnostics.playback", "播放诊断", "诊断 没声音 播不了", SettingsPage.Data),
        Entry("diagnostics.crash", "查看崩溃记录", "崩溃 闪退 日志", SettingsPage.Data),
        Entry("diagnostics.backupExport", "备份与恢复", "备份 导出 恢复 追加 替换 预览 json", SettingsPage.Data),
        Entry("diagnostics.backupImport", "WebDAV 备份", "备份 webdav nas 上传 下载 恢复", SettingsPage.Data),
        Entry("diagnostics.log", "诊断日志", "日志 debug 复制 分享", SettingsPage.Data),
        Entry("diagnostics.clearLog", "清除调试日志", "清除 删除 日志 崩溃记录", SettingsPage.Data),
        Entry("about.version", "关于 MuMusic", "版本 关于", SettingsPage.Data),
        Entry("about.update", "检查更新", "检查更新 github release 新版本 升级", SettingsPage.Data),
        Entry("about.project", "软件介绍", "软件介绍 项目地址 github MuMusic 关于", SettingsPage.Data),
        Entry("reset.all", "恢复全部默认设置", "恢复默认 重置 全部设置", SettingsPage.Data),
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
