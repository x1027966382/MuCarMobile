# MuMusic

安卓手机本地音乐播放器：以本地曲库为主，联网可选补全歌词/封面/详情，不联网也能完整播放。
支持蓝牙耳机与手环控制，带音效面板，按小米 15 适配。
（原名 MuCarMobile，1.4.4 起更名为 MuMusic；包名与签名不变，可覆盖升级。）

当前版本：**1.4.22**（versionCode 47）。
（移除 LX、插件能力全接入为未发版的本地改动，尚未真机验证。）手机版版本线为 **1.4.x**；
开发日志里的 2.x / 3.x 是另一分支的历史记录，与 1.4.x 不对应，不要按 3.x 编号发版。
完整开发日志见 [docs/DEVLOG.md](docs/DEVLOG.md)。

## 功能

- **本地曲库**：MediaStore 扫描，歌曲/专辑/歌手视图、搜索、歌单、M3U 导入、标签编辑、智能推荐首页
- **播放**：Media3 ExoPlayer，后台/通知/锁屏/蓝牙耳机按键、Android Auto 曲库、crossfade 混音交接、队列恢复、桌面小部件、悬浮歌词
- **歌词**：内嵌标签（ID3 USLT/SYLT、FLAC/Vorbis LYRICS 等）→ 同名 .lrc（含逐字版）→ 在线搜索补全；逐字填色、对轴微调；歌词可上通知/锁屏
- **在线补全（可选）**：QQ音乐 / 酷狗音乐 / 网易云音乐 / 酷我音乐四平台并发竞速补全歌词、封面、详情与评论，歌名/歌手/时长三重打分匹配（歌名后缀/简繁/多歌手归一），单平台短超时+熔断，结果缓存、下一首预热；只补真实缺项，本地齐全不联网
- **LrcAPI（可选）**：设置里填自建 LrcAPI 地址+鉴权 key（加密存储），歌词/封面优先走它、失败回退四源，残句自动判无效
- **在线播放/下载（MusicFree 插件）**：只保留 MusicFree 插件协议，用户自行导入插件（本地文件多选 / 在线链接 / 粘贴全文 / 订阅清单 .json 批量安装，MuMusic 不内置、不分发任何插件）；搜索（歌曲/专辑/歌手/歌单）、播放、下载、歌词补全只走插件，多插件竞速+直链探活（验容器魔数）；播放音质可选（128k–FLAC 24bit，默认 320k，高音质短等、降档保能播，详情显示实际音质）；下载音质可选、下载文件夹可改（SAF）；每个插件/平台独立开关，连续解析失败自动关闭（断网不误关），可手动重开；插件声明的 userVariables 可在设置页填写
- **发现**：插件榜单（getTopLists）、推荐歌单（getRecommendPlaylistTags）、专辑/歌手/歌单详情、链接导入单曲/歌单（importMusicItem/importPlaylist），详情可整队播放、收藏、保存为本地歌单；首页有发现入口与榜单预览。插件评论（getMusicComments）在在线曲目上优先，四源评论兜底
- **兼容说明**：旧版导入的 LX 脚本升级后保留在插件列表并标注「已不支持」，不执行、不崩溃，请删除后导入 MusicFree 插件；LX 协议已移除，不再支持导入
- **Navidrome/Subsonic**：多服务器，专辑/歌手/歌单/收藏/随机浏览，服务器封面，浏览器内+全局搜索，播放回传（nowPlaying/scrobble）
- **更新**：APP 内检查更新（GitHub API 403 时自动走 releases 跳转兜底），APP 内下载并安装
- 听歌识曲、云同步
- **音效**：7 个预设 + 五滑杆自定义，卷积/增益/降采样处理器、DSD 解码、响度测量
- **UI**：Jetpack Compose + Material 3，真液态玻璃（AGSL）、黑胶唱片页、深浅双主题

## 架构

单模块 `:app`，Kotlin + Compose，依赖克制（无 Retrofit/Room，网络与持久化手写）。

```
app/src/main/java/com/mucar/player/
├── MainViewModel*.kt   # 状态与业务（按域拆分：Library/Playback/Lyrics/Online/Subsonic）
├── ui/                 # Compose 界面
├── data/               # 曲库与持久化，online/ 为四平台补全与 MusicFree 插件宿主/目录
├── player/             # 播放服务与 crossfade 引擎
├── audio/              # 音效处理器
└── widget/             # 桌面小部件
```

工具链：AGP 9.1.1、Kotlin 2.2.10、compile/target SDK 37、minSdk 26、Gradle 9.3.1。

## 构建与发版

```bash
./gradlew assembleRelease
```

- **签名**：1.4.3 起使用固定签名密钥，证书 SHA-256 指纹
  `CD:05:40:B5:0E:C3:58:FD:F3:FA:84:9A:9C:17:E1:6D:DF:16:16:2D:4F:7D:A3:84:A0:02:BA:90:DE:ED:B6:22`。
  加密的密钥文件 `ci-keystore.p12.b64` 在仓库内，密码只存 GitHub Secrets
  （`CI_KEYSTORE_PASSWORD` / `CI_KEY_PASSWORD`）。与旧签名不同，首次安装需卸载旧版，之后可覆盖升级。
  本地无密钥时回退 debug 签名（不可覆盖正式版）。
- **CI**：GitHub Actions 仅手动触发（workflow_dispatch）或推送 `v*` tag 时构建，
  push main 不自动构建。构建后校验签名指纹，通过才发布 GitHub Release 并附 APK。

## 致谢 / 借鉴说明

在线插件协议借鉴 [MusicFree](https://github.com/maotoumao/MusicFree)
（maotoumao/MusicFree，AGPL-3.0）的插件约定：MuMusic 仅兼容其插件协议
（`module.exports` 导出、`search` / `getMediaSource` / `getLyric` /
榜单、推荐、详情、评论、导入等方法与 `env` 宿主接口），**未复制其代码**。
插件由用户自行导入，MuMusic 不内置、不分发任何插件，插件内容与可用性
由插件作者与用户自行负责。
