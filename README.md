# MuMusic

面向 Android 的本地音乐播放器，基于 Kotlin、Jetpack Compose 与 Media3 构建。以本地曲库为核心，离线可完整播放；联网时可选补全歌词与封面，并通过用户导入的 MusicFree 插件、Navidrome/Subsonic 扩展在线与自建媒体库能力。原名 MuCarMobile，包名与签名保持不变，支持覆盖升级。

当前版本：**1.4.46**（versionCode 71），版本线 1.4.x。开发日志见 [docs/DEVLOG.md](docs/DEVLOG.md)。

## 功能

- **本地曲库**：扫描、专辑/歌手/文件夹浏览、搜索（拼音过滤）、歌单、M3U 导入、标签编辑、智能推荐首页
- **播放**：Media3，后台/通知/锁屏/蓝牙与手环控制、crossfade 混音交接、队列恢复、小部件、悬浮歌词、睡眠定时、Android Auto
- **歌词**：内嵌标签 → 同名 .lrc → 在线补全；逐字填色、可上通知/锁屏；支持自建 LrcAPI（设置填地址）
- **在线（MusicFree 插件）**：用户自行导入插件（文件/链接/订阅清单），搜索、播放、下载、榜单、推荐歌单、详情、评论、收藏歌单链接导入（QQ/网易云/酷狗等）；严格匹配宁可失败不播错歌；插件/平台独立开关，失败自动关闭
- **Navidrome/Subsonic**：多服务器浏览、搜索、封面、播放回传；服务器密码加密存储（AndroidKeyStore），备份不含密码、恢复后需重填
- **音效**：豪华座舱预设、10 段 EQ、低音/环绕/混响/响度、重低音拉满；自有音效插件 `.mueffect.json`，示例见 [`effects/`](effects/README.md)
- **其它**：下载管理、备份恢复（含 WebDAV）、听歌识曲、云同步、APP 内检查更新并安装
- **小米/HyperOS 优化**：后台播放保障引导（电池优化白名单/自启动/省电策略深链+状态）、120Hz LTPO 刷新率投票（列表高刷、播放页 60Hz 省电）、焦点通知/超级岛状态可见
- **UI**：Compose + Material 3，纯黑底、液态玻璃、黑胶唱片页；B 版启动动画（黑底 Logo + 应用名，系统启动屏衔接，不拖慢启动）

## 架构

Kotlin + Compose，网络与持久化手写（无 Retrofit/Room）。4 个库模块 + `:app`，依赖单向：

```
:core    # 模型、日志、纯逻辑
:audio   # DSP/音效/响度/节拍
:data    # 曲库、歌词、Subsonic、MusicFree 插件宿主
:player  # 播放服务、混音引擎、通知、小部件
:app     # 界面与 ViewModel
```

工具链：AGP 9.1.1、Kotlin 2.2.10、compile/target SDK 37、minSdk 26。

## 构建与安装

```bash
./gradlew assembleRelease
```

- 固定签名（1.4.3 起），证书 SHA-256：`CD:05:40:B5:0E:C3:58:FD:F3:FA:84:9A:9C:17:E1:6D:DF:16:16:2D:4F:7D:A3:84:A0:02:BA:90:DE:ED:B6:22`；加密密钥在仓库，密码只存 GitHub Secrets。首次装需卸载旧签名版，之后覆盖升级。
- CI：push main / `v*` tag / 手动触发自动构建，校验签名后发布 GitHub Release 附 APK，下载安装即可。

## 致谢

在线插件协议兼容 [MusicFree](https://github.com/maotoumao/MusicFree)（AGPL-3.0）约定，未复制其代码。插件由用户自行导入，本项目不内置、不分发任何插件。
