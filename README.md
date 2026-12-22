# MuMusic

安卓手机本地音乐播放器：以本地曲库为主，联网可选补全歌词/封面/详情，不联网也能完整播放。
支持蓝牙耳机与手环控制，带音效面板，按小米 15 适配。
（原名 MuCarMobile，1.4.4 起更名为 MuMusic；包名与签名不变，可覆盖升级。）

当前版本：**1.4.12**（versionCode 37，本地批次未发布；1.4.11 已发布）。手机版版本线为 **1.4.x**；
开发日志里的 2.x / 3.x 是另一分支的历史记录，与 1.4.x 不对应，不要按 3.x 编号发版。
完整开发日志见 [docs/DEVLOG.md](docs/DEVLOG.md)。

## 功能

- **本地曲库**：MediaStore 扫描，歌曲/专辑/歌手视图、搜索、歌单、M3U 导入、标签编辑、智能推荐首页
- **播放**：Media3 ExoPlayer，后台/通知/锁屏/蓝牙耳机按键、Android Auto 曲库、crossfade 混音交接、队列恢复、桌面小部件、悬浮歌词
- **歌词**：内嵌标签（ID3 USLT/SYLT、FLAC/Vorbis LYRICS 等）→ 同名 .lrc（含逐字版）→ 在线搜索补全；逐字填色、对轴微调；歌词可上通知/锁屏
- **在线补全（可选）**：QQ音乐 / 酷狗音乐 / 网易云音乐 / 酷我音乐四平台并发竞速补全歌词、封面、详情与评论，歌名/歌手/时长三重打分匹配，单平台短超时+熔断，结果缓存、下一首预热；用户导入 LX 自定义 JS 音源脚本在线搜索播放/下载（不内置音源）；Subsonic 服务器、听歌识曲、云同步
- **音效**：7 个预设 + 五滑杆自定义，卷积/增益/降采样处理器、DSD 解码、响度测量
- **UI**：Jetpack Compose + Material 3，真液态玻璃（AGSL）、黑胶唱片页、深浅双主题

## 架构

单模块 `:app`，Kotlin + Compose，依赖克制（无 Retrofit/Room，网络与持久化手写）。

```
app/src/main/java/com/mucar/player/
├── MainViewModel*.kt   # 状态与业务（按域拆分：Library/Playback/Lyrics/Online/Subsonic）
├── ui/                 # Compose 界面
├── data/               # 曲库与持久化，online/ 为四平台补全与音源脚本宿主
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
