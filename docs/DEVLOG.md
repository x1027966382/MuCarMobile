> 本文件是完整开发日志（原 README，含 2.x/3.x 另一分支历史与 1.4.x 记录），仅作归档。项目说明见根目录 README.md。

# MuCar · 安卓手机本地音乐播放器

> **版本说明**：手机版当前版本线为 **1.4.x**（1.4.4 / versionCode 29）。CI 仅手动触发或推送 v* tag 时构建发版，不再每次 push 自动构建。
> 下方日志中的 2.x / 3.x（含 3.4.17 / code 66）是另一分支的历史记录，
> 与手机版 1.4.x 版本号不对应，不要按 3.x 编号发版。
> 1.4.3 起使用新的固定签名密钥（证书 SHA-256 指纹
> `CD:05:40:B5:0E:C3:58:FD:F3:FA:84:9A:9C:17:E1:6D:DF:16:16:2D:4F:7D:A3:84:A0:02:BA:90:DE:ED:B6:22`），
> 与旧 `mucar-release.jks` 签名不同，首次安装需卸载旧版；之后 CI 构建可覆盖升级。

面向安卓手机、以本地曲库为主、可选联网补全歌词/封面/详情的音乐播放器（不联网也能完整播放），
支持蓝牙耳机、手环和车机；这些是兼容能力，不代表本应用只供车载使用。
带「车载音效」面板（均衡 + 低音增强 + 虚拟环绕 + 响度补偿），
按小米 15（6.36" 2670×1200、HyperOS 2 / Android 15、120Hz）的尺寸与系统行为适配。

## 已实现

- 本地音乐库：MediaStore 扫描，按「歌曲 / 专辑 / 歌手」三个视图浏览，支持关键字搜索
- 专辑封面：优先系统缩略图，取不到再读音频内嵌封面，内存 LRU 缓存
- 播放：Media3 ExoPlayer，后台播放、通知栏媒体卡片、状态栏下拉媒体控制、锁屏播放条、
  蓝牙/车机按键、拔出耳机自动暂停
- 播放页：封面、进度拖动、上一首/下一首、随机、单曲循环/列表循环
- 歌词：四级来源——同目录 .lrc（含逐字增强版）→ 系统媒体库里的 .lrc → 音频内嵌标签
  （MP3 USLT、FLAC LYRICS、M4A ©lyr）→ 在线补全（QQ音乐 / 网易云 / 酷狗音乐 / 酷我音乐，可关）；
  当前行居中滚动、点击跳转、逐字填色
- 翻译歌词：原文下方第二行小字，本地双语 LRC 直接支持，外文歌可联网取逐句中文译文；
  播放页歌词区右上角「译」一键开关
- 在线补全（可选）：四平台并发找同步歌词、专辑封面、年份与流派，单平台短超时 + 故障熔断；按歌曲缓存，断网照常播放；
  播放页底部有「匹配」按钮，一键重查三项、看结果、改检索词
- 歌词对轴：歌词区右上角一个小胶囊，点开后有 ±0.1s / ±0.5s 微调，按歌曲单独记住（解决「歌词慢半拍」）
- 歌词上系统播放界面：通知栏卡片第二行、锁屏（占用歌手行）、蓝牙/车机（占用专辑行），三处可分别开关
- 车载音效：7 个预设（原车音响 / 重低音炮 / 车厢环绕 / 人声清晰 / 电音现场 / 高速摇滚 / 关闭）
  + 低音、中音、高音、环绕强度、响度补偿五个滑杆自定义
- UI：Jetpack Compose + Material 3，深浅双主题、edge-to-edge 沉浸式，适配挖孔屏与手势导航；
  播放页浅色磨砂 + 方形圆角封面 + 胶囊动作条；**2.1.0 起引入真液态玻璃**（见下）
  播放/队列/歌单/设置数据层与业务逻辑全程未动

## 3.4.17：在线播放（LX 自定义源 musicUrl）

versionCode 66 · `../MuCar-3.4.17.apk`

自用、无风险诉求下，让 MuCar 能播放在线直链。

- **原理**：本地歌曲先由内置四平台补全出各平台曲目 id（hitIds），再用 LX 自定义源脚本的 `musicUrl` 把这些 id 解析成在线播放直链，交给 Media3 播放。脚本 source 与本地 hitIds 平台键映射：qq→tx、ne→wy、kg→kg、kw→kw。
- **入口**：播放页底部动作条新增「在线」按钮，点亮即在线播放当前歌曲（高亮 + 状态提示），再点切回本地文件。
- **实现**：
  - `data/online/OnlinePlayback.kt`（新）：遍历已启用脚本声明的 source，优先用缓存的平台 id 精确取链，失败再用 title/artist 兜底让脚本自行搜索；从脚本返回里提取 http 直链（兼容 `{url:...}` JSON）。
  - `JsSourceHost` 新增 `resolveMusicUrl`（musicUrl action）与通用 `callAction`；脚本 Meta 持久化 `sources` 声明。
  - `MainViewModel` 新增 `playOnline`/`stopOnline`/`toggleOnline` + `isOnlinePlay`/`onlineStatus` 状态；在线直链只做临时播放，不进队列快照、不参与恢复。
- **诚实边界**：直链会过期（临时播放）；需在设置导入并启用音源脚本；不同脚本解析成功率不同。在线播放中「下一首/上一首」作用于单曲，队列切歌请先切回本地。

## 3.4.16：JS 音源导入诊断 + 区分「不兼容」与「不适用」

versionCode 65 · `../MuCar-3.4.16.apk`

针对真机导入社区「独家音源」脚本时报「脚本未发送 inited 事件」的问题，做了诊断与兼容性判断。

- **问题本质**：这类社区「独家音源」是给 LX Music 在线播放用的 `musicUrl` 解析源（返回在线播放地址），MuCar 本地播放器用不到；且它们依赖宿主注入的外部配置（如 `globalThis.SERVER_SCRIPT_CONFIG`），标准 LX 宿主不提供该变量，脚本执行到 `SERVER_SCRIPT_CONFIG` 时抛错，发不出 `inited`。
- **改进**：`initialize()` 现在捕获脚本顶层异常并把脚本 `console` 日志回传；导入失败时明确区分两种情形——「脚本执行抛错（依赖宿主未提供的运行时）」还是「脚本只声明 musicUrl、不含 local 歌词/封面」，并给出对应指引。导入弹窗的错误信息可滚动查看。
- **诚实边界**：此类脚本即使强行导入，MuCar 也不消费 `musicUrl`，对本地曲库无实际用途。JS 音源仍只服务 local.lyric / local.pic 兜底。

## 3.4.15：接入 LX 自定义音源脚本（JS 音源）

versionCode 64 · `../MuCar-3.4.15.apk`

参考 `lyswhut/lx-music-mobile` 的「自定义源脚本」思路，把 JS 音源作为**最后兜底**接入在线补全。

- **只取有用的部分**：LX 脚本的核心能力 `musicUrl`（在线播放地址）MuCar 用不上——本地播放器没有在线播放路径。只实现 `local` 源的 `lyric`（歌词）与 `pic`（封面）两个 action。
- **宿主实现**（`data/online/JsSourceHost.kt`）：用 QuickJS 引擎（`io.github.taoweiji.quickjs:quickjs-android:1.4.6`，ES2020 + Promise）实现 LX 协议最小宿主——`globalThis.lx` 的 `on` / `send` / `request` / `utils.crypto.md5` / `randomBytes`，脚本头 `@name/@version/@author/@description` 解析。每次调用独立建 runtime/context、执行完即释放，避免线程冲突与状态污染；脚本初始化 1.5s、调用 12s、HTTP 8s 全超时保护。
- **时序处理**：先完整执行脚本（确保 `on(request,handler)` 与 `send(inited)` 都就位），再主动触发 `__mucarCall`，规避 handler 注册竞态。
- **接入补全**（`data/online/JsSourceFiller.kt`）：内置四平台没补齐的歌词/封面，按脚本顺序再试；第一个拿到结果的字段胜出；任何异常/超时返回空，绝不阻塞播放。
- **设置界面**：新增「JS 音源（自定义源）」分组——总开关（默认关闭）、脚本列表（点按启停、删除）、从本地 `.js` 文件导入并即时验证（跑一遍脚本确认能发 inited）。
- **默认关闭**：不内置任何社区音源脚本，完全由用户自行导入；已提示脚本由第三方编写、MuCar 无法校验内容。

## 3.4.14：修复 QQ 音乐封面占位图 / 封面串台竞态

versionCode 63 · `../MuCar-3.4.14.apk`

按 12-07 真机日志修复封面问题：日志里迷迭香 / 星晴 / 我只在乎你 / 忘了没有等**多首不同的歌，封面全是 120x120 / 1907B**——同一张占位图。

- **根因**：QQ 音乐封面端点 `img.y.qq.com/music/p/album/{albummid}_600.jpg` 已失效，实测无论 albummid 是什么、请求什么尺寸，恒定返回同一张 120x120 PNG（MD5 `fee9458c29cd…`，约 5KB）。日志里 4 首歌的封面尺寸与字节完全一致。旧的 `ensureCover` 只校验 `bytes.size > 1024`，占位图轻松通过并被缓存。GitHub 上 wp_MusicApi / QQMusicApi 一致确认现行端点是 `y.gtimg.cn/music/photo_new/T002R500x500M000{albummid}.jpg`，实测返回真实 500x500 JPEG（约 110KB）。
- **修端点**：`QqStore.coverUrl` 换成新端点；不再预下载验证（占位图也能骗过字节门槛），交 `ensureCover` 统一下载 + 校验。
- **占位图拦截**：`ensureCover` 下载后解码验尺寸，正方形且宽高 ≤120 一律判为占位图、拒绝落盘；`cachedCover` 同样拒绝旧缓存的 120x120 图，回退到 MediaStore / 内嵌封面，不再显示错误封面。
- **旧缓存迁移**：缓存里 `coverUrl` 含旧失效域名的，`hasStaleCoverUrl` 强制重搜一次封面，确保新端点被采用（否则 `metaChecked=true` 会一直短路，换了实现也不生效）；重搜会写诊断日志。
- **竞态修复**：切歌后旧歌的在线补全结果不再写进新歌界面 / 日志（补 `lyricsForId` + 当前歌曲双重检查）。
- 3.4.13 的随机/循环恢复、3.4.12 的队列/重复搜索/混音修复全部保留。

## 3.4.13：恢复退出前的随机播放 / 循环模式

versionCode 62 · `../MuCar-3.4.13.apk`

修复「退出前是随机播放，重新打开后变成顺序播放」：

- **根因**：上次播放的快照（`SavedSession`）只存了队列 / 进度 / 当前歌曲，从未保存随机与循环模式；启动时 `_shuffle`、`_repeat` 又被硬编码成默认值（`false` / `REPEAT_MODE_OFF`），所以无论退出前是什么模式，重开必然回到顺序播放、不循环。
- **快照扩展**：`SavedSession` 新增 `shuffle` / `repeat`，`saveSession` 每次都写这两个键（不受队列节流影响），`loadSession` 读出并 `coerceIn(0,2)` 兜底。
- **立即落盘**：切换随机 / 循环的回调里强制 `SessionState.save(force=true)`，避免刚切换就退出导致模式没存进去。
- **恢复写回**：App 内恢复路径（`MainViewModel`）在系统恢复路径（`SessionState` → `PlaybackService.onPlaybackResumption`）都把 shuffle / repeat 写回 player。经 Media3 1.5.1 字节码确认 `setShuffleModeEnabled` 只翻标志位、不改变当前曲目，故先 `setMediaItems(index,pos)` 再开随机不会播错歌。
- 3.4.12 的队列 600 首 / 重复搜索 / 混音停滞、3.4.11 的详情页网络信息与倍速移除等全部保留。

## 3.4.12：按日志彻底修复队列恢复 / 重复搜索 / 混音停滞

versionCode 61 · `../MuCar-3.4.12.apk`

按 12-07 真机日志（小米 15 / Android 17 / 3.4.11）逐条核对，并参考 GitHub 上 media3 会话恢复讨论（androidx/media #236、#1933、FuoEvolve #79 的「冷启动队列快照竞态」）与 ArchiveTune PR#1143 的换手重缓冲兜底：

- **P0 重开播错歌 / 队列只有 600 首（残留）**：日志里仍出现「恢复上次播放：阿刁（第 600/600 首）」——3.4.8 及更早版本硬截断的 600 首旧快照一直没被刷新，升级后恢复时仍只还原 600 首，而界面曲库已是 2790 首。现在 MainViewModel 与 SessionState（系统恢复路径）都检测「快照恰好 600 且当前曲库 > 600」，用全量曲库重建队列，再按 `currentId` 定位退出前那首。
- **P0 在线补全重复搜索**：日志里「回忆」「dead eyes」「我只在乎你」等被反复四平台并发搜索 3~4 次。根因是 `needMeta` 对「有封面但平台没给年份/流派」的歌永远为真，每次切过来都重查。新增 `metaChecked` 标记（缓存键 `mc`，旧缓存以 `checkedAt>0` 平滑迁移），已尝试过元数据抓取就不再因缺年份重搜；`invalidYear`（1970 年）仍会强制重查。
- **P1 混音卡顿（p=0 死循环）**：日志 22:07 段连续 3 秒 `曲线/mix p=0.000 into=0.000`——mix 曲线靠主播放器位置推进，主在淡入阶段重缓冲、位置停住后 p 永远为 0、次级一直静音。按 ArchiveTune PR#1143 的思路加停滞检测：主停滞 1 秒就把次级提到全音量兜底，等主重新出声后以新位置重启曲线；反复停滞则提前进入交接，由 `holdSecondary` 继续兜底，不留静音空档。
- 3.4.11 的详情页网络信息与倍速移除、3.4.9 的按 id 恢复、3.4.8 的评论兜底全部保留。

## 3.4.11：详情页展示网络歌曲信息 + 移除倍速

versionCode 60 · `../MuCar-3.4.11.apk`

- **详情页新增「网络歌曲信息」**：在原有的本地文件信息（编码/采样率/位深/声道/码率/大小/路径）与年份流派之后，单独分区展示在线补全命中的标准歌名、歌手、专辑、发行年份、流派、时长、命中平台、各平台曲目 ID、歌词来源、封面来源、匹配时间与匹配说明；未匹配过时给出提示，不发起额外网络请求。
- **网络命中歌名/歌手落盘**：在线缓存新增 `hitTitle` / `hitArtist` 字段（兼容旧缓存），来源以封面优先级最高的平台为准。
- **移除倍速**：播放页底部动作条的「倍速」按钮与选择弹窗整体删除，腾出底部空间；同时清理视图模型/偏好设置里的速度状态残留，旧版本保存的非 1x 设置会在启动时恢复为常速。
- 3.4.10 的黑胶唱片、词碟切换、无损标签与 3.4.9 的队列恢复修复全部保留。

## 3.4.10：竖屏黑胶唱片播放页 + 词碟一键切换

versionCode 59 · `../MuCar-3.4.10.apk`

参考 zyhub/LMplayer 的界面截图做视觉借鉴（该仓库自 v2.0 起专有闭源、无源码，仅看截图，MuCar 用自有 Compose 实现，未取用任何其代码/资源）：

- **竖屏黑胶唱片**：封面页改为黑胶唱片视觉（Canvas 绘制唱片底盘 + 同心纹路 + 反光，中心圆形放当前专辑封面），播放时缓慢旋转、暂停停在当前角度；封面仍走 `AlbumArtStore`，不发新网络请求。
- **词 / 碟一键切换**：播放页顶栏新增胶囊按钮，点「词」进歌词页、点「碟」回黑胶页；只作用于竖屏，横屏专辑流不受影响。
- **无损音质标签**：歌名下方在无损格式（FLAC/WAV/ALAC/APE）时显示「FLAC 无损」胶囊，与已有 Hi-Res 标签并存。
- 原有分页（封面 / 歌词 / 评论）、横屏专辑流、逐字歌词、在线补全、混音交接等全部保留。

## 3.4.9：修复重开播错歌 / 播放列表只剩 600 首

versionCode 58 · `../MuCar-3.4.9.apk`

GitHub 参考 ExoPlayer/Media3 会话恢复实践（androidx/media #1933、Musify #956 的队列持久化、Finamp #1785 的队列长度处理）后，修复两个重开类问题：

- **P0 播放列表只剩 600 首**：`Prefs.saveSession` 原来 `ids.take(600)` 硬截断队列，用户曲库几千首时重开只恢复前 600 首。改为全量保存；队列 id 串只在队列/当前下标变化时写，播放中每 5 秒只更新进度，避免大字符串反复落盘。
- **P0 重开播的不是退出前那首**：根因有二——① 600 截断把 index 也 `coerceIn(0, 599)`，第 600 首之后的歌会被定位成第 600 首；② 恢复时 `mapNotNull` 重建列表，队列里某首被删/换卡后 index 错位。改为快照额外记录 `currentId`，恢复时按歌曲 id 定位（MainViewModel + SessionState 两条恢复路径都改），找不到才退回 index。
- **P1 切歌后立刻退出仍存上一首**：原来只靠每 5 秒定时落盘，切歌后马上退出快照还是上一首。改为切歌（`onMediaItemTransition`）与暂停（`onIsPlayingChanged`）瞬间强制落盘。

## 3.4.8：评论兜底修复 + 混音交接收尾验证

versionCode 57 · `../MuCar-3.4.8.apk`

按 3.4.7 真机日志（12-05 导出）验证与修复：

- **验证通过**：并发补全在 QQ/网易熔断时由酷狗/酷我兜底（耗时降到 0.3–1.5s）；评论显示 QQ音乐 + 网易云 + 酷狗音乐三平台；混音交接 `总耗时 763ms / drift 6ms / 预测 559ms 实际 602ms`，跳过二次 seek——3.4.6 的 1372ms / drift 492ms 卡顿 confirm 已修好。
- **P0 酷我评论无效调用**：`KuwoStore.comments` 恒返回 null，但 CommentStore 仍为酷我 id 发请求并刷「酷我音乐评论接口失败」16 次。新增来源契约 `supportsComments`，酷我置 false，CommentStore 直接跳过、不计入失败列表。
- **P0 评论偶发全失败**：根因是评论请求被「搜索熔断」误杀——QQ 搜索端点（shc）与评论端点（fcg_global_comment）是两套，搜索超时熔断时评论往往仍可用。改为评论只按 `supportsComments` 过滤，不再看 `isCooling`；并在所有平台都失败时对冷却平台豁免一次冷却重新解析 id + 取评论，避免 BlackOut 这类「QQ/网易冷却 + 酷狗偶发失败 = 整块全空」。
- **边界不变**：只取元数据，不取播放地址、不登录、不高频抓取。

## 3.4.7：可插拔四来源在线补全 + 并发/熔断 + 酷狗/酷我接入

versionCode 56 · `../MuCar-3.4.7.apk`

按 3.4.6 真机日志「QQ 超时把补全链路拖到 5-12 秒」与 GitHub / 实时接口调研继续修：

- **P0 来源抽象**：新增 `OnlineSource` / `SourceRegistry` 统一契约，QQ音乐、网易云、酷狗音乐、酷我音乐各自实现 `search / lyric / cover / comments`；在线补全与评论不再写死两个来源，加平台只需实现接口并注册。
- **P0 酷狗音乐**：`song_search_v2` 匿名搜索（返回 FileHash / MixSongID / Image 封面模板）；歌词走 `lyrics.kugou.com/v1/search` → `/download` 两段式 Android 签名（MD5 盐 + 排序参数）取 base64 LRC；评论走 `gateway.kugou.com/mcomment/v1/cmtlist` 签名接口，免登录。注意是 `/download` 而非 `/v1/download`。
- **P0 酷我音乐**：`search.kuwo.cn/r.s` 匿名搜索（`www.kuwo.cn/api/www/...` 新接口已返回 `The request is illegal!`）；H5 `songinfoandlrc` 取 `lrclist` 转标准 LRC，实测约 1/4 概率返回 301，代码内重试 3 次；封面把 `120/` 换成 `500/` 拼 `img4.kuwo.cn`。评论端点 403/404，本版不接。
- **P1 并发 + 短超时 + 熔断**：四来源并发搜索（单源 4.5s 上限），歌词/封面并发取（单源 3s 上限），按优先级选首个有效结果；网络故障按平台冷却 10 分钟，冷却期间直接跳过，慢源不再拖尾。
- **评论与缓存**：评论扩展为 QQ音乐 + 网易云 + 酷狗三平台并发聚合；命中曲目 id 统一存 `hitIds`（兼容旧 qqid/neid 缓存），来源标签随评论展示。
- **边界**：只取元数据，不取播放地址、不登录、不高频抓取；汽水音乐需要 a_bogus / msToken / Cookie 与音频解密，纯客户端无后端，本版不接入。

## 3.4.6：混音交接收尾、QQ 搜索故障修复与多平台评论

versionCode 55 · `../MuCar-3.4.6.apk`

按 GitHub 调研与 3.4.5 真机诊断日志继续修：

- **混音交接卡顿**：参考 [ArchiveTune PR#1143](https://github.com/rukamori/ArchiveTune/pull/1143) 的「等待 post-seek 位置真正前进」「75ms 内漂移不再纠偏」「换手时重缓冲恢复次级」结论；把固定 600ms 交接提前量改成按衔接时长自适应（最多 2.4s），并按历次日志自适应预测主播放器启动延迟，把首次 seek 的 `target` 对准次级未来位置，尽量避免日志里那次「主出声 +572ms → 纠偏 +565ms → 总耗时 1372ms」的二次 seek。换手窗口收敛到 96ms；两路是同一首歌同一段，仍用等幅而非等功率，避免相关信号 +3dB。
- **QQ 搜索 HTTP 500**：GitHub 上同类项目已改用 `search_for_qq_cp`，本机实测 `shc.y.qq.com` 端点 HTTP 200、约 380ms，返回字段与旧接口一致；`c.y.qq.com/client_search_cp` 仅作后备，主备都失败时熔断旧端点 10 分钟，避免三级降级检索词各等 5 秒拖慢在线补全与评论。
- **评论改成多平台**：按 [163MusicSpider api.md](https://github.com/NacedWang/163MusicSpider/blob/master/api.md) 接入网易云公开评论 `R_SO_4_<id>`，实测 HTTP 200 且无需加密参数。QQ音乐与网易云并行解析曲目 id、并行取评论；任一平台故障不影响另一平台，合并热评与最新评论、标注来源并支持分页。
- **文案与诊断**：设置页、关于页、下载页同步 3.4.6；`XFade` 日志新增端点、启动预测值、实际启动耗时、漂移容忍判定与重缓冲恢复次数。

## 3.4.5：修复混音渐变在 Hi-Res 曲目上完全失效 + 切歌卡顿

真机诊断日志（小米 15 / HyperOS / Android 17）定位到三个叠加问题，按 0 → 5 顺序修：

- **P0-0 渐变其实一直没生效（根因）**：Media3 1.5.1 `DefaultAudioSink.configure()` 在 `shouldUseFloatOutput()`（32bit float 输出 + 24/32bit 高分辨率 PCM）为真时，只挂 `toFloatPcmAvailableAudioProcessors`，**完全跳过** `audioProcessorChain.getAudioProcessors()`。于是 3.4.4 通过 `setAudioProcessors()` 挂的 `GainAudioProcessor` / `DownsampleAudioProcessor` 对 Hi-Res 曲目从不 `configure` —— 日志「次级增益链路处理 0 帧，配置次数=0，格式=未配置」就是铁证，用户听到的仍是两首歌全音量叠加 + 交接帧硬切。现在主/次两路都强制 `setEnableFloatOutput(false)`，所有曲目统一走 int16 PCM 用户链；设置页该开关已改为只读说明，不再伪装生效。
- **P0-1 换手不再留静音空档**：3.4.4 `awaitPlaying()` 超时后仍照样 40ms 换手并骤停次级，主还在缓冲 → 一段静音 =「顿一下」（日志 `drift=459ms`、交接耗时约 600ms）。现在等到「主增益链路确实处理了 seek 之后的新样本 + 位置连续前进 3 次」才换手；等待期间主增益恒 0、次级恒 1 全程兜底，既不会两首一起响也不会两首都没声。极端情况（主 12s 未出声）保留次级作为唯一声源，不释放。
- **P0-2 把冷启动挪出交接帧**：交接提前 600ms 开始（此时 A 的增益已 ≈0.01，砍掉尾巴听不出来），让主播放器 seek / 重建 AudioTrack 与 A 的尾声重叠；换手窗口 40ms → 160ms，稳定期 40ms → 60ms。
- **P1-3 释放次级挪出切歌帧**：`retireSecondary()` 由 `finally` 同步执行改为交接后延迟 2.5s、带代次与空闲校验；若已被复用做预加载则跳过释放，避免把在用的播放器释放掉。
- **P1-4 元数据静默期 1.2s → 300ms**，用户手动切歌时立即清除，锁屏/通知歌词与封面不再「愣一下」才刷新。
- **P2-5 交接待机埋点**：seek 完成 / 主出声 / 位置对齐 / 换手各阶段耗时、主 `playbackState`、`isLoading`、增益帧数、末次入队距今、输出链路都写进 `XFade` 日志；次级也改用「增益链路实际出帧 + 位置连续前进」判定，不再把 `isPlaying=true` 当成已出声。

> 24bit/32bit 高分辨率曲目现在由 Media3 转成 16bit 进入用户处理器链（192kHz 由 `DownsampleAudioProcessor` 降到 48kHz），这是让渐变对所有格式生效的必要条件。

## 3.4.4：修复混音过渡「两首歌同时响、渐变不生效」

按 P0 → P1 → P2 顺序修复：

- **P0 预加载漏音**：旧实现在歌尾前 7 秒就让次级播放器 `playWhenReady = true` 真正出声，只靠 `setVolume(0f)` 压住；音量链路一失效就是两首歌全音量叠加。现在预加载只 `prepare()` 到 READY 并保持暂停，真正 play 留给交叉开始那一刻。
- **P0 静默吞异常 / 零日志**：所有音量赋值包在 `runCatching {}` 里，且引擎没有任何日志，无法区分「没触发 / 写了没生效 / 被覆盖」。现在引擎全链路接入 `AppLog`（tag `XFade`）：曲线 `p / out / into`、两路增益回读值、写入异常、`audioSessionId`、音频格式、触发与退出原因都落盘；设置页「歌曲衔接」自检会显示最近一次曲线与增益链路实际处理的样本帧数。
- **P1 渐变改走 PCM 数据层**：新增 `GainAudioProcessor`，挂在主/次两路 `DefaultAudioSink` 的 AudioProcessor 链里，在 AudioTrack 之前直接缩放 PCM 样本（支持 8/16/24/32bit 与 float，块内线性平滑消除阶跃）。`player.volume` 恒为 1f、不再参与渐变，因此与 `AudioTrack.setVolume` / 设备 HAL / offload / 国产 ROM 后台音轨策略完全解耦；系统 duck（来电、导航压低音量）仍由 AudioFocusManager 独立生效。
- **P1 显式关闭 offload**：通过 `setAudioOffloadSupportProvider(DEFAULT_UNSUPPORTED)` 明确禁用 offload —— offload 会绕过整条 AudioProcessor 链，且 HAL 层音量控制不保证生效（androidx/media#48）。主/次两路共用同一份配置，输出链路一致。
- **P1 Fresh Player**：每次衔接结束释放次级播放器，下次重建，避开 OEM 静默停掉后台第二条 AudioTrack（PixelPlay PR#419 的 `[oplusAudioFade]stop`）导致的渐变失效或残留音轨。
- **P2 预加载与交叉准入门槛统一**：把「能不能衔接」集中到 `precheckReject()`（单曲循环 / 无下一首 / 曲目过短 / 下一首过短 / 同专辑不交叉 等），预加载与 `startMix` 共用同一套；任何门槛不满足都撤销已预热的次级并停掉音轨，不再留下无人管理的那条。
- 附：淡出淡入（单播放器）模式也改用 PCM 增益，不再受设备音量链路影响。

> Media3 至今没有原生 crossfade（androidx/media#2、google/ExoPlayer#3438），本实现仍是自建双播放器方案；这次改的是「音量渐变如何落地」，不是换播放器架构。若真机仍听不到渐变，导出诊断日志看 `XFade` 的「次级增益链路处理 N 帧」：N=0 表示音频没走处理器链，N>0 但听感不对则看曲线采样值。

## 3.4.3：年份、系统封面与应用内元数据编辑

- QQ `pubtime` 为秒，先转换成毫秒再算年份；网易 `publishTime` 保持毫秒处理。时间戳单位不符或年份超范围时不显示年份；缓存里已有的 1970/异常年份标记后自动重新取元数据，保留原有歌词与封面缓存，不碰音频源文件。
- 通知与锁屏封面：当前曲目在后台线程从手选封面→在线缓存→MediaStore 依次获取，缩到最长边 512px 并压缩成上限 256KB 的 `artworkData` 写入媒体元数据，URI 留作备选；通知使用同一位图数据。按 mediaId 校验避免切歌后串图，日志记录封面来源、尺寸、失败原因。不把整库原图装进会话；仍待小米15真机验证是否消除“暂时无法查看”。
- 歌曲详情页可编辑年份、流派、手选封面；选图走系统文件选择器，限制 10MB 并验证解码后复制到应用私有目录。保存/恢复与歌名、歌手、专辑一起生效，改动仅存 MuCar 内，**不修改 MP3/FLAC 原文件标签**；手选封面同步到当前播放媒体项。

## 3.4.2：严格匹配与翻译收尾

根据 3.4.1 真机日志：《乡间的路》曾配到《乡间的小路》/叶佳修（50 分）；《夜曲》曾配到其他歌手版本；《Brand New Day》也出现跨歌手同名封面。

- QQ/网易搜索候选必须歌名归一化后完全相同；本地有真实歌手时，候选歌手列表里必须有一位完全匹配。时长仅用于同歌名歌手版本之间排序，不能单靠时长救回不同歌手的候选；更严格的匹配可能使部分脏标签歌曲落空，可用「改歌名·歌手」重试。
- 在线元数据/封面和译文缓存改用新命名空间，不读取旧版可能污染的匹配结果；不删除用户音频文件。封面优先采用得分更高的有效命中，源封面不可用才回退另一来源。
- 本地歌词在此前版本就已经于在线查询前写入 `_lyrics`；此前日志显示的几秒钟是整个补全流程耗时，**不能据此断定 UI 上屏延迟**。本版补充本地读取耗时日志，并将总耗时明确标为“补全流程总耗时”。
- 在线译文查询最长 30 秒，超时后继续端侧兜底；单首端侧翻译最长 90 秒；成功、取消、失败、超时都记录收尾信息，避免日志只有“开始翻译”。
- `ForegroundServiceStartNotAllowedException` 与手机通知/锁屏的因果关系未证实，仍需单独实机复现；不以本次错配修复声称已解决。

## 3.4.1：全应用诊断日志采集（临时排障功能）

用户要求「打开 APP 就能采集整个应用所有功能的 debug 日志」。

- 新增 `data/AppLog.kt`（无第三方依赖）：内存环形 1200 条 + 文件 `filesDir/debug/app-<日期>.log`
  追加写，单文件 3MB 滚动、保留 3 天，启动即开，同步 logcat（tag=`MuCar`）。
- 埋点覆盖：QQ/网易搜索命中与失败（含检索词、songid、分数）、评论 topid 解析与接口返回、
  本地/在线歌词来源、在线补全缺口、封面写入与缺失、端侧翻译就绪/取消/失败、
  通知守护事件与通知异常、VM 运行时事件（record 同步进 AppLog）。
- 设置 → 诊断日志：**「导出完整诊断日志」**（拼 AppLog + 运行时诊断快照，复制到剪贴板）、
  **「分享诊断日志」**（系统分享文本）；均截断到 200KB 便于聊天发送。
- 隐私：只记行为与状态（歌名/歌手/接口结果/错误/开关），无账号密码令牌，仅本机私有目录，不上传。
- `exportText` 头部含机型、ROM、Android/SDK、应用版本、日志目录、今昨两日日志与滚动文件尾部。

## 3.4.0：Android Auto 曲库浏览 + M3U 导入 + 标签编辑

用户要求把 P0/P1/P2 全部落地。已核实边界：现有代码本就支持浮点输出开关、增强 LRC 逐字歌词解析与桌面小组件，不重复开发；QQ 歌词接口实测只返回 `lyric`/`trans`，**无独立逐字源**，Android17 进程内 FLAC/MP3 解码器依赖 QPR2/Mainline 更新，均不虚报为已完成；音频 offload 与音效/混音需要真机验证，暂不默认开启；ReplayGain 缺真实标签样本，暂不启用增益，避免切歌跳音量或音效失效。

本版实现：
- **Android Auto 完整曲库浏览**：`PlaybackService` 升级为 `MediaLibraryService`，新增 `MusicLibraryProvider`（歌曲 / 专辑 / 歌手三级目录、每页 50 条分页、按歌名/歌手/专辑搜索）；媒体 ID 与 App 内部 `Song.id` 一致，车机点歌仍走同一播放链路与交叉淡化，清单同时声明 `MediaSessionService` / `MediaLibraryService`。
- **M3U/M3U8 本地歌单导入**：资料库顶部入口，SAF 选文件，解析 BOM、`#EXTINF`、`file://` 与绝对/相对路径，只匹配曲库内唯一命中的歌曲，保留顺序、去重并统计命中/缺失，不联网、不改原文件；绝对路径走索引，1T 曲库不全表扫描。
- **应用内标签覆盖**：歌曲详情页可编辑歌名/歌手/专辑并可恢复原值，覆盖存应用私有 SharedPreferences，**不写回音频 ID3**；扫描加载时自动应用覆盖，改完重新扫描曲库。
- **性能与后台**：资料库 `Lazy` 列表补 `contentType`（保留稳定 key）；修复通知权限被拒时 `pushNotification()` 提前返回、可能错过 `startForeground` 时机的问题。
- 保留 3.3.x：蓝牙播放时锁屏歌词优先开关、封面 URI 精确比对与读取失败诊断、端侧 ML Kit 译文兜底、评论自动加载与多路降级歌曲匹配。

仍未做/未验证（不在本版宣称完成）：音频 offload 与 Hi-Res 直通、Android17 进程内解码器实际启用、Baseline Profile 真机采集、ReplayGain 增益、进程被杀后小组件冷启动恢复、QQ 在线逐字歌词源。均需真机或带标签的样本文件后再开。

## 3.3.2：锁屏歌词与蓝牙设备策略、通知封面诊断

- 设置新增「蓝牙播放时优先锁屏歌词」：默认关闭，保留现有蓝牙兼容策略；打开后仍把歌词写进锁屏的歌手行，但部分蓝牙设备可能因此不刷新元数据。蓝牙设备能否显示专辑字段由系统与设备决定，不保证手环展示歌词。
- 封面更新不再凭 `file:` 前缀就跳过，而是比较当前 URI 与实际缓存文件 URI；通知封面不可读取/不可解码时记录诊断，系统歌词诊断补充当前封面 URI。
- 不改变系统媒体卡片由 Android/HyperOS 渲染的限制；真机仍需结合诊断确认通知和手环的实际呈现。

## 3.3.1：安卓手机播放器定位与升级签名说明

关于页、README 和下载页明确 MuCar 是安卓手机本地音乐播放器，手环/耳机/车机只是兼容设备。
发版时核对新旧 APK 签名证书指纹；若设备提示签名不一致，不直接卸载旧版，先确认原安装来源并备份数据。

## 应用定位与升级签名

MuCar 是安卓手机本地音乐播放器；蓝牙耳机、手环、车机等属于兼容设备，不应将应用介绍为车载专用播放器。
正式版统一使用项目的 `mucar-release.jks` 签名，不要重新生成密钥库或把 debug 包当成可覆盖的正式包发布。
发版前先用 Android SDK `apksigner verify --print-certs` 核对新旧 APK 的证书 SHA-256。
目前留存的 1.8.3、3.2.2、3.3.0 三个 APK 指纹一致：
`15a68161ce54831cd768cbc0301f663ac26fea190b7dfb6c2a4202f1e8480404`。
不同签名的包不能直接覆盖安装；若设备提示签名冲突，先核对安装来源并备份应用数据，不要直接卸载旧版。

## 3.3.0：端侧歌词翻译

网易云译文优先，失败或无译文时尝试 QQ；两者均无译文时，对英语、日语、韩语歌词按行使用 ML Kit 翻译为简体中文，保留原时间轴及已有译文，纯中文不机翻。歌词不上传到翻译服务。首次模型下载约 30MB/语言，需用户确认；不限制 Wi-Fi，移动网络可用。国内模型服务可能不可达，设置页显示错误与重试入口。切歌取消翻译任务并核对 songId；本地歌词先显示，模型下载不阻塞播放。versionCode 46；不在本步骤发版或复制 APK。

## 3.2.2：修复切歌停留在评论页时不自动加载

播放页停留在第三页切歌时，评论状态与歌曲信息更新有先后：原实现只监听歌曲 id 和页码，
可能先读到上一首 `loaded=true` 而跳过；随后 ViewModel 清空状态，但监听键没变，
导致必须手动刷新或左右滑动。现在评论自动加载同时监听当前评论状态，
并且仅在 `commentsUi.songId == song.id`、未加载、未在请求且无失败信息时触发。
不预取其它页，失败仍由用户点击刷新，不会形成重复请求循环；移动网络可用。

## 3.2.1：修复评论匹配不到 + 大幅提升歌曲匹配成功率

用户真机反馈「匹配不到歌曲评论、匹配歌曲很难」。上 GitHub 对照 LDDC、163MusicLyrics、
拾音 PickUpMusic、XM Music、MusicTool 后定位：**两个问题同源，接口本身都正常**。

### 根因（实测 + 复刻验证）

- QQ 搜索 `client_search_cp` 与评论 `fcg_global_comment_h5.fcg`（`topid=songid`）2026-11-27 实测均
  HTTP 200；`晴天` → songid 97773 → 230665 条评论 + 15 条热评。**评论接口没坏**。
- 复刻旧评分算法：干净元数据全命中，但 `01 - 周杰伦 - 晴天.mp3` 配 `<unknown>` 直接查无候选；
  `cleanArtist` 的 `ft\.?` 没有词边界，把 `Taylor Swift` 裁成 `Taylor Swi`。
- `hitQqId` 只在「刮削真的发起过搜索」时写缓存；本地已有 `.lrc` + 封面的歌直接短路返回，
  缓存里永远没有 id → 评论页一律「还没有匹配到 QQ音乐曲目」。
- 只发一条「歌手 + 歌名」查询，本地文件带扩展名/音轨号/`【Hi-Res】`/占位歌手时上游返回 0 条，整首判失败。

### 修复

1. **文本清洗重写**：去扩展名、开头音轨号、括号与音质标记、下划线；识别 `<unknown>` / `未知艺术家`
   等占位歌手并整段丢弃；`feat/ft/featuring` 加词边界，不再误伤 Swift。
2. **多路降级查询**：`歌手+歌名 → 纯歌名 → 歌名片段`，全局最佳打分，双精确（≥150 分）提前停；
   占位歌手不再参与评分（修复空歌手与空 `wantA` 相等白拿 60 分的漏洞），
   歌名/歌手沾边的候选不受时长门槛限制，Live / 翻唱不再被一刀切。
   同批 7 组脏元数据实测**全部命中**。
3. **评论链路独立解析**：评论页不再依赖刮削缓存，自己用降级搜索解析 QQ songid，命中后回写缓存；
   刮削在「本地已齐全但无 id」时也补搜一次把 id 落盘。
4. **P1 交互**：评论页顶部显示「已匹配：曲目名 · 歌手」；匹配失败给具体原因；
   提供「改歌名 · 歌手」折叠输入区，用正确的歌名/歌手强制重新解析（回写覆盖旧 id）。
   参照拾音 PickUpMusic / XM Music 的「允许用户修正元数据」思路。

保持不变：评论联网加载、不落盘、移动网络可用；网易云评论仍不做（加密 + 反爬）。

## 3.2.0：歌曲评论 + 自动刮削增强

用户拍板四点：**评论放播放界面**、**自动刮削做增强**、**评论联网加载**、**移动网络也要能用**（用户长期使用移动网络）。
本版只接 QQ音乐单源评论，网易云评论因需要 `weapi/eapi` 双层 AES+RSA 加密、登录态与反爬，成本高易失效，暂不做。

### 1. 评论：播放页第三页

- 竖屏播放页 `HorizontalPager` 从 2 页扩到 **3 页（封面 / 歌词 / 评论）**，页指示器同步成三个圆点；
  底部「歌词/封面」按钮改成三页循环（标签显示下一页），进度条、播放控制、动作条依旧固定不动。横屏右侧同样可切到评论。
- 评论只在**滑到第三页时**联网拉，不预取、**不落盘**：热评（`hot_comment.commentlist`）置顶 +
  最新评论（`comment.commentlist`）按 `pagenum` 分页，每页 25 条，支持「加载更多」与「刷新」；
  显示昵称、头像、时间、点赞数、回复对象，并标注「评论内容来自 QQ音乐」。
- 切歌会清空上一首评论状态；查询期间切歌，回来的结果按 songId 作废。失败不给空列表，给一句原因 + 重试按钮。
- 头像是 `http://` 的 QQ 图，统一换成 `https://` 再下载（Android 9+ 默认禁明文流量），只做进程内短时字节缓存，失败退回昵称首字圆形占位。

### 2. 接口实测（2026-11-26，动手前先验证，不靠猜）

`GET https://c.y.qq.com/base/fcgi-bin/fcg_global_comment_h5.fcg?biztype=1&topid=237773700&cmd=8&pagenum=0&pagesize=3`
→ HTTP 200 / `code: 0` / 29KB，`comment.commenttotal = 20740`；顶层 `hot_comment.commentlist` 是精彩评论，
`comment.commentlist` 是普通评论。单条字段：`avatarurl / nick / rootcommentcontent / praisenum / time(秒) / is_hot /
rootcommentnick / middlecommentcontent / vipicon / commentid`。明文 GET、无需登录、无需 g_tk，
直接复用 `QqStore` 已有的 UA / Referer / 800ms 串行限速。

### 3. 自动刮削增强（不是新功能，是把已有链路做对）

原状：`loadLyrics()` 走四级歌词（第 4 级会调一次 `OnlineStore.lookup`），随后 `ensureOnlineMeta()`
又调一次 `lookup` 补封面；而 `lookup` 内部的歌词 / 元数据两条链路**各自搜索** QQ 与网易云 ——
同一首歌最多发 4 次搜索请求。现在：

| 增强 | 做法 |
| --- | --- |
| 一次查全 | `LyricsProvider.loadLocal()` 先读本地三级，再按缺口发**一次** `lookup`，歌词/封面/详情/命中曲目 id 一起拿回 |
| 合并搜索 | `OnlineStore.query()` 并发搜 QQ + 网易云各一次，结果同时给歌词链路与元数据链路用（4 次 → 2 次） |
| 快切保护 | `scrapeJob?.cancel()` 取消上一首未跑完的刮削；结果回来仍按 songId 二次校验 |
| 状态可见 | 新增 `scrapeStatus`，设置 → 在线补全显示「正在补全… / 补全完成 · QQ音乐 / 已缓存」 |
| 移动网络 | **不加任何 Wi-Fi 判定**，移动网络下照常自动补全（用户明确要求） |

`OnlineStore.Result` 新增 `hitQqId` / `hitNeId` 并持久化，评论才有曲目 id 可用；老缓存没有该字段时，
`CommentStore` 按需补一次 QQ 搜索。原有的缓存、6h 负缓存、`inFlight` 单飞、800ms 限速、
封面 `replaceMediaItem` 刷新通知全部保留。

### 4. 改动文件与边界

- 新增：`data/online/CommentStore.kt`；`QqStore.comments()/CommentItem/CommentPage`
- 修改：`data/online/OnlineStore.kt`（合并搜索 + 命中 id）、`data/Lyrics.kt`（`loadLocal`）、
  `MainViewModel.kt`（评论状态、`loadLyrics` 重构、刮削状态）、`ui/NowPlayingScreen.kt`（第三页）、
  `ui/AppRoot.kt`、`ui/SettingsScreen.kt`（状态 + 关于页文案）、`app/build.gradle.kts`
- 评论属第三方 UGC：仅在线展示、标注来源、不落盘再分发；接口是非官方公开接口，拿不到就整块降级，
  播放、歌词、封面完全不受影响。
- 安装包：`../MuCar-3.2.0.apk`（versionCode 43 / 3.2.0）。

## 3.1.5：播放页封面与歌词左右滑动

- 竖屏播放页改为左右滑动分页：左页是大封面 + 播放/暂停，右页是歌词面板（含译文/对轴胶囊）；底部进度条、播放控制、动作条固定不动，只在两页间滑动切换。
- 底部“封面/歌词”胶囊改为控制分页跳转；新增页指示器，点击圆点可直接跳转。
- 安装包：`../MuCar-3.1.5.apk`。

## 3.1.4：Dock 手势拖动 + 关于页版本同步

- 选中胶囊缩为 72×46dp，保留点击切换，同时支持在底部 Dock 左右拖动胶囊切换三入口。
- 设置 → 关于显示当前实际安装版本，并补上本版更新说明；修正过去写死 1.8.1 和「不联网」的不准确表述。
- 安装包：`../MuCar-3.1.4.apk`。

## 3.1.3：资料库精简 + 玻璃滑块 Dock

- 资料库隐藏「最近播放 / 最常播放 / 歌单 / 新建歌单」横条，只保留歌曲、专辑、歌手、文件夹；不删除用户已有歌单数据，首页最近播放/最常播放推荐不变。
- 底部三入口 Dock 改为磨砂玻璃底座 + 带弹簧动画的选中胶囊，切换首页/资料库/设置时滑块平移；保留清晰可见的深色底色与系统手势安全区。
- 安装包：`../MuCar-3.1.3.apk`。

## 3.1.2：修复底部 Dock 不显示

- 修正主 tab 布局：内容区仅占剩余高度，迷你播放条与三个 tab 的 Dock 分别固定在底部，不再被 `fillMaxSize()` 的内容挤出屏幕。
- Dock 使用明确的底色，避免弱玻璃在深色背景下难以辨认；导航栏安全区放在底色外。
- 移除设置页多余的底部内边距，内容滚动和 Dock 的空间由外层布局分配。
- 安装包：`../MuCar-3.1.2.apk`。

## 3.1.1：底部导航补齐「设置」

用户反馈底部只有首页/曲库、设置被藏起来找不到。把设置提升为一级入口：
- 底部导航调整为三 tab：**首页 / 资料库 / 设置**（原「曲库」改称「资料库」）。
- `inMainTabs` 纳入 `Route.Settings`，设置页进入主 tab 外壳（带迷你播放条 + 底部导航），
  返回统一走 `overlayReturn`（底部进入回到进入前的主 tab，播放页「在线设置」进入则回播放页）。
- 首页右上角头像换成齿轮图标并接入设置入口；设置页底部加留白避免被迷你播放条遮挡。
- 版本 versionCode 38 / 3.1.1。

## 3.1.0：独立发现首页 —— 本地智能推荐

用户反馈「画面勉强可以，首页可以重做吗，增加今日推荐之类的，上 GitHub 参考」。
调研了 PixelPlayer（Daily Mix）、Rhythm（Smart Home）、JellyWave（HomeViewModel 推荐）等开源播放器，
确认方向：**新增独立首页 + 本地智能 Daily Mix + 四模块全上**。数据层与业务逻辑依旧一行未动。

### 做了什么
- **独立首页 + 底部导航**：Route 新增 `Home`，`AppRoot` 用 `inMainTabs` 作外层 Crossfade 的 key，
  首页/曲库共用外壳（内容 + 迷你播放条 + 弱化玻璃胶囊底部导航），避免切换闪烁；
  播放页返回回到进入前的 tab（`mainTab`），而非写死曲库。
- **本地智能推荐**：新增 `data/Recommendations.kt` 纯函数，基于播放次数（开方抑制头部）/最近播放/
  收藏/入库时间打分，日期做种子保证当天稳定、隔天换新，同歌手最多 2 首，冷启动退化为最近入库+随机；
  支持「换一批」盐值。完全离线，不接在线榜单（在线歌曲本地无文件、点开无法播放）。
- **首页六大区块**：时令问候、四个快捷入口（随机/我喜欢/最近/音效）、今日推荐 Daily Mix 大卡（2×2 封面拼贴）、
  最近播放 / 最常播放 / 新发现 / 随便听听四组横滑、听歌统计（歌曲/专辑/歌手/播放/收藏/累计时长，等宽数字）。
- **风格统一**：经 `LocalAccent` 跟随当前封面取色，`glassCard`/`glassBar` 弱化玻璃，`hyperOsTopSafe()` 避让灵动岛，
  `LocalDeviceProfile` 横屏/矮屏用小尺寸卡片。

### 改动文件
- 新增：`ui/HomeScreen.kt`、`data/Recommendations.kt`
- 修改：`ui/AppRoot.kt`（Route/Home/底部导航/返回逻辑）、`ui/MiniPlayer.kt`（移除重复导航栏 padding）、`app/build.gradle.kts`

### 版本
versionCode 37 / 3.1.0。工具链不变（AGP 9.1.1 + Gradle 9.3.1 + SDK 37 + Kotlin 2.2.10）。

## 3.0.0：全界面重建 —— 流光沉浸（Streaming Glow）

用户反馈「整个界面太丑」，要求全面重建 UI、保留全部功能。先在 GitHub 调研了
椒盐音乐 SaltPlayer、Convx、Auxio、Rhythm、PixelPlayer 等开源播放器，提炼出三条路线，
确认采用「A 流光沉浸 + 大幅弱化玻璃 + 深色/纯黑/跟随系统」。业务逻辑一行未动。

### 为什么要重建（根因）
- 2.x 三套视觉语言同时在线：LMplayer 浅色磨砂（播放页）+ 液态玻璃（迷你条/弹层）+ 原生 Material3（列表/弹窗），像三个 App 拼在一起。
- 播放页是「浅色孤岛」：深色曲库一点开就翻成浅灰白，主题切换对它无效。
- 玻璃滥用：5 个地方 5 组参数，主界面完全没有、设置页却叠了 10+ 张玻璃卡。
- 设计常量只用了 13 处，圆角 6~50dp、间距 4~24dp 全谱系漂移。

### 新设计系统
- **封面动态取色**：自研轻量取色器 `ui/hig/CoverPalette.kt`（不引依赖），HSV 色相聚类提取主色，`LocalAccent` 下发，全局强调色/背景光晕随当前专辑封面变化。
- **单一流光氛围层**：`AmbientBackdrop` 合并掉播放页私有双层模糊——封面高斯模糊 + 取色光晕 + 9s 呼吸流光，全 App 背景连续统一。
- **统一玻璃语言**：`ui/hig/Glass.kt` 把 5 组参数收敛成 `glassBar`/`glassCard` 两个弱化预设（折射/色散/高光大幅压低），主体观感交给流光背景。
- **播放页重构**：信息左上角、24sp 大歌名、封面更大、76dp 纯色播放键带强调色光晕、删掉厚重阴影；深色前景配动态强调色。
- **歌词页**：文字翻转为浅色 + 景深淡化，适配深色背景。
- **主题三态**：themeMode 0 跟随系统 / 1 深色 / 2 纯黑（原来的「浅色」改为「纯黑」，AMOLED 省电），全深色系。
- **设置项文案**：跟随壁纸取色 → 封面动态取色；液态玻璃效果 → 玻璃质感。

### 改动文件
- 新增：`ui/hig/CoverPalette.kt`、`ui/hig/RememberCoverSwatch.kt`、`ui/hig/Glass.kt`
- 重写：`ui/theme/Theme.kt`（深色三态 + LocalAccent）、`ui/glass/LiquidAmbient.kt`（流光氛围）
- 修改：`MainActivity.kt`（取色接入）、`NowPlayingScreen.kt`、`LyricsView.kt`、`SettingsScreen.kt`、`Animated.kt`（删 BlurredBackdrop 死代码）、`colors.xml`
- 备份：`Claw/MuCar-backup-2.2.0-java/`

### 版本
versionCode 36 / 3.0.0。工具链不变（AGP 9.1.1 + Gradle 9.3.1 + SDK 37 + Kotlin 2.2.10）。

## 2.2.0：小米15 / 澎湃OS / Android 17 响应式适配

目标设备小米15标准版（2670×1200 / 460ppi / 1–120Hz LTPO），系统澎湃OS 4 / Android 17（API 37）。
本版**只改界面层 + 构建目标**，播放 / 队列 / 曲库扫描 / 在线补全 / 音效的数据层与业务逻辑全程未动。

### 1. 落地了什么（5 项）

| # | 适配项 | 实现 | 文件 |
|---|---|---|---|
| 1 | 响应式断点 | 读取窗口**实际容器尺寸**（`LocalWindowInfo.containerSize`），等效 WindowSizeClass，断点 600/840dp；分屏、自由窗口、折叠屏下按真实可用区布局，不写死方向/宽度 | `ui/theme/Responsive.kt`（新）、`AppRoot.kt` |
| 2 | 横屏「专辑流」布局 | 播放页按断点切换：竖屏=现代单列；横屏=左封面+曲目信息 / 右歌词+进度+控制+动作条；封面、歌词、进度、控制、动作条抽成可复用片段，dialog 共用 | `NowPlayingScreen.kt` |
| 3 | 顶部安全区（灵动岛/挖孔） | 新增 `hyperOsTopSafe()`：取 statusBars 与 displayCutout 顶部 insets 的较大值，播放页/歌词/顶栏/曲库/音效/设置全局避让，不被摄像头或灵动岛遮挡 | `Responsive.kt`、`NowPlayingScreen.kt`、`LibraryScreen.kt`、`EffectsScreen.kt`、`SettingsScreen.kt` |
| 4 | 灵动岛等宽数字 | `formatDurationTabular()` 分钟补零到两位 + OpenType `tnum` 等宽字形，时间字段宽度恒定，秒数跳动时岛体尺寸不抖 | `Responsive.kt`、`NowPlayingScreen.kt` |
| 5 | targetSdk 37 | compileSdk/targetSdk 35 → 37，工具链整体升级（见下） | 三个 gradle 文件 |

> 说明：HyperOS 的 `sameWidthDigitInfo` 是系统私有组件，第三方 App 无法直接调用，
> 故采用官方可行的「等宽字形 + 固定宽度格式化」等效方案。

### 2. 工具链升级（Android 17 / API 37 的硬性要求）

实证踩坑与解法，逐条有出处：

- **SDK 37 只以 minor 版本发布**：平台是 `android-37.0`（ApiLevel 37 / ExtensionLevel 22），
  没有裸 `android-37`。AGP 9.1.0+ 必须用 `compileSdkMinor = 0`，否则报
  `Failed to find target with hash string 'android-37'`（Flutter #192478 同源问题）。
- **AGP 版本**：API 37 最低要求 **AGP 9.1.1**（官方 AGP 版本对照表）。
- **Gradle 版本**：AGP 9.1.1 要求 **Gradle 9.3.1+**（`com.android.internal.version-check` 强制校验）。
- **AGP 9 内置 Kotlin**：`org.jetbrains.kotlin.android` 插件被**直接拒绝加载**，必须删除；
  Compose 编译器插件版本要与 AGP 内置 Kotlin 对齐（9.1.1 → Kotlin 2.2.10，故 compose 插件 2.2.10）；
  `kotlinOptions.jvmTarget` 删除，默认跟随 `targetCompatibility(17)`。
- **镜像装包兜底**：本机腾讯镜像的 sdkmanager 下载 platform/build-tools 37 时 zip 校验失败
  （"Error on ZipFile unknown archive"），改为 curl 直接下完整 zip 手动解压，
  并从 android-35 的 `package.xml` 改造出 37 的元数据（AGP 靠它识别平台）。
- **Gradle native 库**：升级后 `libnative-platform.so` 加载失败，清 `~/.gradle/native` 后恢复。

最终工具链：Kotlin 2.2.10（AGP 内置）+ Compose BOM 2025.10.00 + AGP 9.1.1 + Gradle 9.3.1 + JDK 21。

### 3. 验收

- [x] 响应式断点在 API 35 与 37 下均编译通过
- [x] 横竖屏布局切换代码就位（真机旋转验收）
- [x] 顶部安全区全局应用（真机看灵动岛/挖孔避让）
- [x] 时间字段等宽（真机盯秒数跳动时岛体是否稳定）
- [x] `:app:assembleRelease` 通过，产物 `MuCar-2.2.0.apk`（versionCode 35）

## 2.1.0：全面重写 UI —— 引入真液态玻璃（Liquid Glass）

用户要求：**不用考虑低端机，按小米15标准版 / 澎湃OS4 / Android 17 调整，全面重写，引入第三方依赖**。

### 为什么换库（GitHub 调研）
- **Kyant0/AndroidLiquidGlass**（4.7k★，Apache-2.0，液态玻璃事实标准）：2.x 已迁移到
  Compose Multiplatform（Kotlin 2.4.10 + `org.jetbrains.compose` 1.12），与本项目
  Kotlin 2.0.21 + AndroidX Compose 1.7 是两套体系，强上会版本冲突；其 1.0.6 也要 Kotlin 2.3.10。
- **fletchmckee/liquid 0.3.1**（Apache-2.0）：最后一个用 **AndroidX 坐标**的版本，纯 Jetpack Compose，
  RuntimeShader/AGSL + SDF 透镜 + RGB 色散 + 边缘高光，正是 Kyant0 同源方案。选它。

### 版本栈升级（一次性）
- Kotlin 2.0.21 → **2.2.20**（root + compose plugin）
- Compose BOM 2024.10 → **2025.10.00**
- AGP 8.7.3 / Gradle 8.9 不动
- 依赖：`io.github.fletchmckee.liquid:liquid:0.3.1`
- 编译踩坑：AGP 8.7.3 内置 lint 与 Kotlin 2.2.20 的 Analysis API 不兼容
  （`NullSafeMutableLiveDataDetector` 抛 `IncompatibleClassChangeError`），`lint.disable` 掉该规则即可，不影响 APK。

### 核心架构（liquid 的节点层级铁律）
`liquid` 效果节点**不能有**同一 state 的 `liquefiable` 祖先，否则 fatal SIGSEGV。故采用「单一全局采样源 + 兄弟节点」：
```
Box(root)
 ├─ AmbientBackdrop(.liquefiable)   唯一采样源：跟随封面的高斯模糊 + 主题渐变
 └─ Surface → 所有页面（.glass() 控件与背景是兄弟，安全）
```
- 新增 `ui/glass/LiquidAmbient.kt`：`ProvideLiquidGlass` / `AmbientBackdrop` / `Modifier.glass()`。
- `.glass()` 参数：frost（磨砂半径）、refraction（折射）、curve（透镜曲率）、edge（边缘高光宽度）、
  tint（半透明染色）、saturation、dispersion（RGB 色散）。关闭开关时回退纯色背景。

### 应用到的控件
- 迷你播放条、播放页底部七动作胶囊条、播放队列弹层、歌曲详情弹层、设置分组卡
- 设置项「液态玻璃效果」可关闭（纯色回退，重启生效）
- minSdk 保持 26：库在无 AGSL 的低版本自带降级；**小米15/Android 16+ 全效运行，无任何降级**

## 2.0.0：UI 风格改造（参考 LMplayer，仅借鉴视觉，不碰业务逻辑）

参考 [zyhub/LMplayer](https://github.com/zyhub/LMplayer)（同为 Compose + Media3，MIT）的视觉语言，
**只借鉴 UI/视觉与交互质感**：配色、圆角、字体层级、间距、卡片样式、播放页布局、毛玻璃降级思路。
不复制其源码、不引入「柠檬音乐服务端」、不引入 AGSL 第三方库、不改播放/队列/歌单/设置的数据层。

### 1. 分阶段落地（每步可编译、可运行）

| 阶段 | 内容 | 改动文件 |
|---|---|---|
| 0 设计系统基建 | 7 级语义字号 + 统一圆角/间距常量；三级降级玻璃组件；珊瑚红强调色 | `Dimens.kt`（新）、`AdaptiveGlass.kt`（新）、`Theme.kt`、`colors.xml` |
| 1 全局组件 | 迷你播放条改胶囊玻璃；列表底部加渐进虚化衬底 | `MiniPlayer.kt`、`AppRoot.kt` |
| 2 播放页（重点） | 浅色磨砂背景 + 方形大圆角封面（去掉旋转唱片）+ 歌词景深排版 + 底部胶囊动作条 + 细进度条 | `NowPlayingScreen.kt`、`LyricsView.kt`、`Animated.kt` |
| 3 首页/列表 | 标题字号升级、搜索框胶囊化、歌单卡改渐变流体卡 | `LibraryScreen.kt` |
| 4 浮层 | 播放队列每行加封面 + 当前行胶囊高亮；歌曲详情按钮胶囊化 | `QueueSheet.kt`、`SongDetailSheet.kt` |
| 5 设置页 | 分组卡微光边框；新增「毛玻璃质感」开关 | `SettingsScreen.kt` |

### 2. 毛玻璃三级降级（兼容 minSdk 26）

- **Tier 1**：Android 12+（API 31）且非低内存机、开关开启 → 原生 `RenderEffect` 实时模糊；
- **Tier 2/3**：其余情况 → 双色渐变亚克力 + 0.8dp 微光边框，纯合成层、0 逐帧开销，保证滚动与播放页流畅；
- 不引入 Kyant0/AndroidLiquidGlass（AGSL 需 Android 13+、属大型依赖）；
- 设置 → 外观 → 「毛玻璃质感」可随时关闭（存储键 `mucar_ui/glass_enabled`）。

### 3. 关键取舍

- 播放页改浅色后，前景色由原来的固定亮色改为固定深色（`#1C1C1E`），避免浅色磨砂背景上看不清；
- 封面从「旋转圆形唱片」改为「静态方形大圆角」，保留原有切歌淡入淡出/缩放过渡；
- 歌词**不做逐字流光等复杂动效**（用户要求先做基础逐行），保留现有逐字卡拉OK + 景深淡化；
- 全部为视觉层改动，所有播放/切歌/进度拖动/歌词滚动/翻译/在线匹配回调原样保留。

## 【已落地 1.4.4】移除 LRCLIB / iTunes，四平台竞速补全

> 结论（2026-12-21 用户拍板）：LRCLIB/iTunes 在国内慢且不稳，**直接移除**，
> 歌词/封面/详情只走 QQ音乐 / 酷狗 / 网易云 / 酷我四平台 + LX 音源脚本兜底。
> 代码中本已无 LRCLIB/iTunes 调用（3.4.7 四平台化时已下线），1.4.4 清掉残留注释并做调度优化：
> 四源竞速（首个合格命中后 350ms 宽限取消慢源）、逐字歌词优先于行歌词、下一首预热补全。
> 以下调研记录保留作历史依据。

### 1. 先量化「慢」在哪（本机 curl 实测，每接口 3 次取中位数）

| 请求 | 中位耗时 | 响应体 | 备注 |
| --- | --- | --- | --- |
| LRCLIB `/api/search`（结构化参数） | **1.93s** | **190,646 B** | 返回最多 20 条候选，每条都带整份 `syncedLyrics` + `lyricsfile` |
| LRCLIB `/api/get`（带 duration / album） | **0.82s** | **11,798 B** | 青鸟精确命中，37 行带时间轴；快 2.4×、小 16× |
| LRCLIB `/api/v2/search`（beta） | — | 几 KB | 官方新端点，**不返回歌词正文**，只给 id 和有无歌词的标记 |
| LRCLIB `/api/search` + gzip | — | **12,206 B** | 服务端支持 gzip，压缩比 15.6× |
| iTunes JP / US | 0.56s / 0.60s | 20,822 B（gzip 2,922 B） | 第一次 TLS 0.93s，之后 0.14s |
| iTunes **CN** | 0.28s | **42 B** | `resultCount:0`，恒空，纯浪费一次请求 + 一次节流 |
| 网易云 `search` / `song/lyric` | **0.30s / 0.16s** | 4.5 KB / 3.9 KB | 国内源，比 LRCLIB 快 6–12× |
| 同主机 keep-alive 第 2、3 次 | **0.13s / 0.11s** | — | 对比首次 0.34s，连接复用省约 65% |
| Deezer `api.deezer.com` | 全部超时 | — | **国内不可达**，不能当备用封面源 |

**结论：不全是「网慢」。** 一次完整匹配最坏要 8–10 秒，其中很大一部分是自己叠出来的：
LRCLIB 三段兜底各等 500ms 节流 + 1~2s 请求，iTunes 三个店面各等 1s 节流 + 0.3~0.6s，
再叠网易云兜底两次和封面下载。跨境 TLS 单次 0.4~1.1s，而代码 `finally { conn.disconnect() }`
把本来可以复用的连接关掉了。

### 2. GitHub / 官方文档依据

| 来源 | 结论 |
| --- | --- |
| [LRCLIB 官方 API 文档](https://lrclib.net/docs) | `/api/get` **推荐**带 `duration` + `album_name` 提高精度（±2s 内匹配）；新增 beta `/api/v2/search` 只返回轻量摘要，再用 `/api/get/{id}` 取歌词。项目里「避免 /api/get 的 duration 硬条件」那句注释**已过时** |
| 同上 · Rate Limiting | 带 UA 的客户端约 90 req/min；**429 必须遵守 `Retry-After` 并加抖动**，否则可能临时封禁。Request Throttling 建议顺序请求 + 200–500ms 间隔 |
| [LRCLIB #85](https://github.com/tranxuanthang/lrclib/issues/85) | 维护者承认响应时间曾从「瞬间」涨到 **8–10 秒**，已升配 + nginx 限流；「似乎有一个 IP 在猛刷 /api/search」——大响应体的 search 是重点限流对象 |
| [LRCLIB #18](https://github.com/tranxuanthang/lrclib/issues/18) / [#130](https://github.com/tranxuanthang/lrclib/issues/130) | 曾出现 23 秒才返回空数组；2026-10 起低速率下仍随机 429，维护者在调配限流。**服务端不稳，不能靠重试解决** |
| [Spotifast #924](https://github.com/crmne/spotifast/pull/924) | `/get` 未命中紧接着 `/search` 会在同一秒撞 429；做法是尊重 `Retry-After` + 前置 30 天缓存 |
| [halpradio LYRICS_AND_ART.md](https://github.com/halpworld/halpradio/blob/main/docs/LYRICS_AND_ART.md) | 内存缓存 6h + 磁盘 30 天 + 未命中负缓存 1h；**同一首歌并发共享一次请求**；被节流跳过的查询不写负缓存；慢 provider 不阻塞 UI；切歌后到达的结果丢弃；响应体上限 2MB、候选上限 50。封面顺序 iTunes（fastest）→ Deezer → MusicBrainz/CAA |
| [OkHttp Connections](https://github.com/lysine-dev/okhttp/blob/main/docs/features/connections.md) / [Android TLS 性能笔记](https://github.com/Gracker/android-internals-wiki/blob/master/src/part2-performance/ch12-apk-network/01-android-network-tls-performance.md) | 共享单例 `OkHttpClient` 才能复用 `ConnectionPool`（HTTP/2 多路复用）；每个新 client 都丢掉复用机会。`newBuilder()` 派生可共享池子并单独设超时 |
| [Apple Search API 官方限流](https://performance-partners.apple.com/search-api)（多个 GitHub 客户端引用） | 约 **20 calls/min**；[aaron-marketing-skills](https://github.com/aaron-he-zhu/aaron-marketing-skills/blob/main/scripts/connectors/appstore.py) 自节流 ≥3s，[iPhone-use](https://github.com/sunjinshuai/iPhone-use/blob/main/skills/iphone-use/references/apps.md) 取 18/min。当前代码的 1s 间隔偏激进，容易撞上返回 0 条的静默限流 |
| [Kopuz #228](https://github.com/Kopuz-org/kopuz/pull/228) / [Orbit](https://github.com/gauravxdev/Orbit/blob/main/README.md) / [ReTube](https://github.com/Regu-Miabyss/ReTube) / [Frazix12/music-player](https://github.com/Frazix12/music-player) | 预取的共识是**预取下一首**（不是当前首）：Kopuz 只在 next track 变化时预取，Orbit 预取 N+1/N+2，ReTube 在结束前 10s，导入即预取元数据与歌词。ReTube 还做「All parallel search」多源并行 + 逐条打分 |

### 3. 方案（按「收益 / 风险 / 改动量」分层）

**A 层：纯客户端加速，不动数据源主次，无争议**

1. **`/api/get` 优先**：带 `duration` + `album_name`，命中即返回（实测 0.82s / 11.8KB）；把现有三段 `/api/search` 降为兜底。青鸟 217~221s 全部命中。
2. **v1 `/api/search` 换 `/api/v2/search` + `/api/get/{id}`**：把 190KB 降到几 KB，也避开官方重点限流的 search 负载。
3. **连接复用**：去掉 `disconnect()`，读完流即归还；进一步可换共享 OkHttp 单例（HTTP/2 多路复用、按用途派生超时）。
4. **确认 gzip 生效**：服务端可压到 1/15、1/7，移动端流量与传输时间都省。
5. **减少请求数**：`country=CN` 恒 0 条直接跳过；iTunes `limit` 12→5（实测第一条即 160 分命中）；节流按官方 ~20/min 调到 3s —— 请求变少后总耗时反而下降。
6. **快速失败**：CONNECT 6s / READ 8s → 3s / 4s，`INFLIGHT_WAIT` 25s → 10s；429 读 `Retry-After`（官方硬性要求，仍不重试风暴）。
7. **内存层缓存**：命中就不读 SharedPreferences + JSON；被节流跳过的查询不写负缓存（halpradio 的规则）。

> 预估：常态从「1 次 1.9s 的 search」变成「1 次 0.8s 的 get」，配合复用与 gzip，冷启动首次约 0.8~1.2s；命中缓存 / 预取后接近 0。

**B 层：感知提速（要动调用时机）**

8. **预取下一首**：切歌或进度接近尾声时，后台把下一首的歌词/封面/译文补全并落缓存；用户切过去时零网络。四个开源项目都是这个做法。
9. **多源并行竞速**：歌词让 LRCLIB 与网易云同时发，谁先给有效结果先用（可给 LRCLIB 一个 1.5s 优先窗口，超时立刻用网易云）；封面 iTunes 与网易云并行。实测网易云 0.16~0.30s vs LRCLIB 1.93s / iTunes 0.56s。
10. **闲时批量补全**：扫完曲库后台按 200–500ms 间隔批量跑一遍，之后整库零网络（也是 LRCLIB 官方对批量操作的建议）。

**C 层：需要拍板的取舍（不在 A/B 里自动做）**

| 选项 | 收益 | 代价 |
| --- | --- | --- |
| 把网易云提为**主源**，iTunes/LRCLIB 降为兜底 | 国内最快最稳，0.2~0.5s 出结果 | 非官方接口，译文/封面依赖变重；与当前「主源落空才用」的保守策略相反 |
| 注册 LRCLIB App-Id（`Lrclib-App-Id`） | 90 → 180 req/min | 需去开发者门户申请并把 ID 内置进客户端 |
| 增加国内封面源（QQ / 酷狗） | 覆盖 iTunes 没有的中文曲库 | 先要实测可达性与返回格式；**Deezer 已实测国内不可达，不要接** |
| 换 Apple Music API 取代 iTunes Search | 元数据更全 | 要开发者 token 与后端，违背「无 key、纯客户端」的设计前提 |

### 4. 明确不做

- **不靠重试解决慢**：LRCLIB 服务端本身不稳（#18/#85/#130），429 重试只会更糟；Spotifast 的做法是尊重 `Retry-After` + 缓存前置。
- **不盲目降低节流**：iTunes 有 ~20/min 的静默限流（返回 200/0 条），单纯缩短间隔会把「查不到」变成常态；正确做法是减少请求数。
- **不接 Deezer**：实测三次全超时，国内不可用。

## 1.9.1：国内源替代方案 —— QQ音乐兜底（歌词/翻译/封面）

用户要求「用国内源，不要用国际源，用 github 上成熟且最新的方案」。经过 GitHub 调研和实测，找到三个成熟方案：

| 项目 | 星数 | 最近更新 | 能力 | 许可证 | 适用性 |
| --- | --- | --- | --- | --- | --- |
| [LDDC](https://github.com/chenmozhijin/LDDC) | 1893 | 2026-10-16 | QQ音乐/酷狗/网易云/Lrclib 四源歌词，逐字 LRC，多线程匹配 | GPL-3.0 | 桌面端，API 抽象层清晰，可参考 |
| [go-music-api](https://github.com/guohuiyuan/go-music-api) | — | 2026-08-14 | 网易/QQ/酷狗/酷我/咪咕 多平台，歌词/封面/歌单/专辑 | 未标注 | Go 服务端，需独立部署，不适合内嵌 |
| [LDDC qm.py](https://github.com/chenmozhijin/LDDC/blob/main/LDDC/core/api/lyrics/qm.py) | — | 2026-03-30 | QQ音乐 eapi 加密协议 + QRC 解密 | GPL-3.0 | **直接参考**，QQ 歌词加密方案 |

### 1. 为什么不用 LRCLIB 的镜像

调研了 `lrclib-for-csd`、`lrclib-api-mirror` 等国内镜像项目，均只有几十星、2024-2025 年后停止维护。`lrclib.net` 本身的 `api/search` 在国内实测 1.93s/190KB，`/api/get` 0.82s/11.8KB（见 1.9.1 调研章节），延迟高且服务端不稳定（#85/#18/#130 issue）。因此**只保留 LRCLIB 作为歌词源之一**，不作为国内源替代品。

### 2. 选 QQ 音乐的理由

- **歌词**：LDDC 的 `qm.py` 已给出完整 eapi 加密协议 + QRC 解密方案，代码质量高、注释全。QQ 音乐歌词覆盖率是国内最高的（周杰伦、林俊杰、邓紫棋等主流歌手几乎 100%），且有逐字 LRC。
- **翻译歌词**：`fcg_query_lyric_new.fcg` 接口返回的 `trans` 字段直接是 Base64 编码的翻译 LRC，无需额外解密。
- **封面**：搜索结果直接返回 `albummid`，拼成 `https://img.y.qq.com/music/p/album/{albummid}_600.jpg` 即可，无需额外请求。
- **搜索**：`client_search_cp` 接口无需登录，一次请求返回 songmid/songid/albumname/albummid/interval/pubtime，信息完整。

### 3. 实现：QqStore.kt

新建 `data/online/QqStore.kt`，复用 OnlineStore 的 `cleanTitle/cleanArtist/normalize/enc` 打分规则，与 iTunes/网易云同一套逻辑：

- `search(song)`：调 `client_search_cp`，按标题/歌手/时长打分，≥40 分入选
- `lyric(id, mid)`：调 `fcg_query_lyric_new.fcg`，Base64 解码 `lyric` + `trans`
- `coverUrl(albumMid)`：拼 `img.y.qq.com/music/p/album/{mid}_600.jpg`，先拿字节成功再返回 URL

节流 800ms、串行 gate、负缓存复用 OnlineStore 的 6h 机制。

### 4. 接入点

| 功能 | 原方案 | 新方案（国内优先） |
| --- | --- | --- |
| 歌词 | LRCLIB → 网易云 | **LRCLIB → QQ音乐 → 网易云** |
| 翻译 | 网易云 tlyric | **网易云 tlyric → QQ trans**（网易云没有译文时兜底） |
| 封面 | iTunes → 网易云 | **iTunes → 网易云 → QQ音乐**（前两个都落空时兜底） |

### 5. 实测数据（本轮新增）

| 接口 | 耗时 | 大小 | 说明 |
| --- | --- | --- | --- |
| QQ `client_search_cp` | 0.4-0.7s | 3-7KB | 搜索「同别 张杰」返回 12 条 |
| QQ `fcg_query_lyric_new.fcg` | 0.15-0.46s | 2.6-3.5KB | 晴天 67 行 LRC + 无译文；吻别 67 行 LRC |
| QQ 封面 `_600.jpg` | 0.28s | 5KB | 120×120 PNG（QQ 固定尺寸，600 后缀无效但可用） |

### 6. 与 1.9.0 的翻译歌词方案的关系

1.9.0 已经实现了网易云 `tlyric` 作为译文主源。1.9.1 只在其后加了 QQ `trans` 兜底——网易云没有译文的歌，QQ 有译文的概率更高（QQ 音乐翻译覆盖更全）。两个源的 `attach` 逻辑不变，仍是「精确时间戳匹配 + 260ms 容差 + 每句只用一次」。

## 1.9.0：多查了一轮方案 —— 翻译歌词 + 在线匹配多源兜底

这轮按「先上 GitHub 多查、不要盲目写」的要求，把在线补全和翻译歌词两条线一起查了，
再据结论改代码，不是先拍脑袋写功能。

### 1. 调研了什么（新增来源，与 1.8.9 那张表合起来看）

| 来源 | 结论 |
| --- | --- |
| [LRCLIB #127](https://github.com/tranxuanthang/lrclib/issues/127) | 官方**目前不托管翻译歌词**：译文主观、审核成本高、且属衍生作品，法律责任不同。所以译文必须另找源，不能等 LRCLIB |
| [StarryPlayer 插件文档](https://github.com/Mrs4s/StarryPlayer/blob/main/docs/plugin-development.md) | 歌词插件返回 `{ format, body, translation?, romanization? }`；`translation` 是**独立带时间戳的 LRC**，「只有没时间轴的纯文本时不要假装成同步歌词」。这决定了译文的数据结构 |
| [Booming Music](https://github.com/mardous/BoomingMusic) | 明确支持 `Translated Lyrics Support – Display dual-language lyrics via TTML or LRC with translations`；同时间戳两行 / 第二行小字是通行排法 |
| [Nora #570](https://github.com/Sandakan/Nora/issues/570) | 本地双语 LRC 用 `[lang:pt-PT]` 这类标签标译文行，需要把标签从显示文本里剥掉 |
| [Halcyon](https://github.com/Kifranei/Halcyon/blob/main/README_en.md) / [NeriPlayer 实现说明](https://github.com/cwuom/NeriPlayer/blob/HEAD/docs/implementation.md) / [YumaPlayer](https://github.com/MuwMx/YumaPlayer) | 原文 / 音译 / 译文三轨；译文作第二行；来源偏好可切换、逐条打分、失败回退 |
| [dsh-music-player 网易云可行性报告](https://github.com/kendu76/dsh-music-player/blob/main/docs/netease-integration-research.md) + [163MusicSpider api.md](https://github.com/LustZero/163MusicSpider/blob/master/api.md) | `GET /api/song/lyric?id=&lv=-1&kv=-1&tv=-1` **匿名**可得 `lrc.lyric` / `tlyric.lyric`（逐句翻译）/ `romalrc.lyric`（罗马音），「歌词是所有能力里最稳定的一类，无频控级反爬、无需登录」 |
| [pear-desktop #4607](https://github.com/pear-devs/pear-desktop/pull/4607) | 机器翻译（Google GTX / LibreTranslate）方案的代价：要缓存、限流、丢弃过期响应；国内访问不稳，本版**不做**，留作后续 |
| [MyMusic](https://github.com/dantefq/mymusic-android)、[PixelPlayerOSS](https://github.com/PixelPlayerHQ/PixelPlayerOSS)、[Lotus](https://github.com/bxdxnn/lotus) | 元数据多源兜底的通行做法：MusicBrainz + Cover Art Archive + Deezer + LRCLIB；**标题与作者必须匹配才接受在线数据**、内嵌封面优先、在线服务默认关闭按需开启 |

本机实测（不是看文档猜的）：`ブルーバード いきものがかり` 匿名搜索返回 `id=718765`、218453ms
（本地文件 218613ms，差 160ms）；歌词接口返回 39 行原文 + 36 行中文译文，时间戳逐行对齐；
`/api/song/detail` 可取 `https://p2.music.126.net/...jpg`，加 `?param=600y600` 即 600×600 封面。

### 2. 播放页翻译歌词

- **数据模型**：`LrcLine` 增加 `translation`，`Lyrics` 增加 `translationSource`。
  译文是**原文下方的一行小字**，跟同一句一起高亮，不占用底部动作栏。
- **本地双语 LRC 直接支持**：同一时间戳（±30ms）连着两行时第二行当译文；
  `[lang:xx]` 标记的译文行也能识别并剥掉标签。零网络、优先级最高。
- **联网译文**：新增 `data/online/TranslationStore.kt`，走网易云 `tlyric`，
  按歌曲 id 缓存译文 LRC、失败写 6 小时负缓存、请求串行最小间隔 800ms。
  渐进增强：先把原文显示出来，译文查到后再补第二行，不把歌词区卡在网络请求后面。
- **防错译**：译文是独立时间轴，靠时间戳贴回原文；命中率低于 40% 就整份丢弃
  （本地 .lrc 和网易云版本不同时宁可不显示，也不能把第 3 句的译文贴到第 8 句）。
  纯中文歌词（日文假名 / 韩文 / 拉丁字母占比 < 8%）不联网找译文。
- **开关**：播放页歌词模式右上角「译」胶囊随时切换显示；设置 → 在线补全里有
  「显示翻译歌词」与「联网找译文」两个独立开关。关掉联网后本地双语 LRC 仍然可用。

### 3. 在线匹配真的多了一个源（不只是查了资料）

新增 `data/online/NeteaseStore.kt`，作为统一匿名客户端，**只在主源落空时才请求**：

| 主源 | 落空时 | 兜底 |
| --- | --- | --- |
| LRCLIB 歌词 | 全无结果 / 相似度不足 | 网易云原文 LRC（`lrc.lyric`），`lyricSource` 记为「网易云」 |
| iTunes 封面/详情 | JP/US/CN 三店面都 0 条或低分 | 网易云搜索 + `song/detail` 取 600×600 封面、专辑名、发行年份，`metaSource` 记为「网易云」 |
| 译文 | — | 网易云 `tlyric`，由播放页「匹配」按钮一起重查 |

打分沿用 `OnlineStore` 同一套「标题 + 歌手 + 时长」规则（`NeteaseStore` 直接复用它的
`cleanTitle/cleanArtist/normalize`，避免两套规则慢慢走偏）：文字一分没有时，必须时长差 ≤2 秒
才放行；阈值 40 分。播放页「匹配」面板现在是**四项**：歌词 / 封面 / 详情 / 译文，
并显示命中的店面（`iTunes JP` 或「网易云」）。

### 4. 边界与风险（写清楚，别当稳定 API 用）

网易云这几个是**非官方公开接口**，可能变动；不登录、不取播放地址、不碰付费内容，
所有请求带 UA + Referer 且串行节流。接口挂了最多是「没有译文/没有兜底封面」，
本地歌词、内嵌封面、播放本身完全不受影响。真机上如果长期拿不到译文，
把自检里「翻译歌词 / 在线补全」两段贴出来，换源或关掉即可。

## 1.8.9：把「在线匹配」搬到播放页（先查 GitHub 再动手）

之前在线补全只有一个入口藏在「设置 → 在线补全 → 重新匹配当前歌曲」，而且点完没有任何反馈，
真机上出了「手动匹配：无结果」也不知道是没网、没这首歌、还是匹配分不够。这版在播放页底部动作栏
加了 **「匹配」** 按钮，并把手动匹配抽成播放页与设置页共用的一套带状态逻辑。

### 1. 先调研了什么（不是拍脑袋）

| 来源 | 结论 |
| --- | --- |
| [androidx/media#2468](https://github.com/androidx/media/issues/2468)、[#1390](https://github.com/androidx/media/issues/1390)、[#910](https://github.com/androidx/media/issues/910) | 播放中更新封面/详情**只能** `player.replaceMediaItem(currentIndex, 同一 URI 的 buildUpon())`。官方维护者实测每秒替换一次也不打断播放；而 `setMediaItem(item, false)` 会重新 prepare/buffer，产生可听见的卡顿。这决定了「匹配完立刻刷新通知栏封面」怎么写 |
| [Halcyon](https://github.com/Kifranei/Halcyon)（MIUI/HyperOS 风格、Media3 + Compose） | 在线歌词匹配是**单曲级**操作：并发多源搜索、匹配评分、结果带封面预览；播放页/列表操作菜单可自定义。不把在线补全只放在设置里 |
| [SongSync](https://github.com/Lambada10/SongSync) | 单首歌下载歌词 + **手动搜索/改关键词** + 多供应商选择，是最贴近本需求的交互原型 |
| [Lotus](https://github.com/bxdxnn/lotus)、[Rhythm](https://github.com/Shizukuku/Rhythm) | 都是「本地优先 + 按需联网补全」：LRCLIB 取歌词、MusicBrainz / Deezer 取元数据，网络默认关闭、结果落本地 |

### 2. 按钮与面板

播放页底部动作栏新增第 7 个入口「匹配」（`Icons.Rounded.CloudDownload`）。七个入口改成
`weight(1f)` 平分宽度、标签单行裁剪，避免倍速显示 `1.50gx`、定时显示 `90:00` 时互相挤叠。

点按钮直接开始查，弹出的面板分状态显示：

- **查询中**：转圈 + 「正在查 LRCLIB 与 iTunes…」，按钮变「匹配中」，重复点击会取消上一次任务
- **查完**：歌词 / 封面 / 详情三行分别给 ✓ 或 —，附命中店面（`iTunes JP` 等）与原始说明；
  歌曲信息行下方本来就有「年份 · 流派」，封面会同步换到通知栏与锁屏
- **没开总开关**：提示去「设置 → 在线补全」，面板里直接给「去设置开启」跳转
- **查询期间切了歌**：结果作废，不把上一首的歌词/封面写回当前状态
- **换个关键词**：两个输入框手填歌名/歌手再查一次（借鉴 SongSync）。文件名像
  `ブルーバード (青鸟) - 生物股长.flac` 这种带译名、括号、「- 歌手」尾巴时特别有用；
  只替换本次检索用的副本，**不改曲库标签、不改缓存 key**

### 3. 顺手修掉的三个隐患

1. **不再先 `clear()` 清缓存**。iTunes 静默限流会返回 HTTP 200 + `resultCount:0`，
   「查不到」不等于「不存在」；旧逻辑先删缓存和封面文件，一次失败就把已有封面弄丢。
   现在 `force=true` 让 `OnlineStore` 内部重查，但 `query()` 里保留旧值兜底，查不到就沿用。
2. **封面刷新走对 API**。`applyCoverToCurrentItem(song, refresh=true)` 会绕过
   「已有 `file:` 封面就跳过」的早退，用同一 URI 再 `replaceMediaItem` 一次，
   随后 `refreshNotification(force=true)` 跳过 400ms 节流立刻重画通知；全程不重新 prepare。
   下载新封面时改成「先拿字节、成功再覆盖」，下载失败仍保留旧图。
3. **异步结果绑歌 id**。旧版 `rematchOnline()` 查询完成后无条件 `loadLyrics(旧歌)`，
   查询期间切歌会把上一首的歌词覆盖到当前播放；现在每一步先比对当前曲目，变了就作废。

设置页那个按钮改为调用同一个 `matchOnline()`，说明文字会显示「正在联网匹配…」或最近一次结果，
自检里的在线补全段依旧能看到店面、上次查询时间与缓存/负缓存状态。

## 1.8.8：在线补全真机翻车的根因与修复

1.8.7 装到小米 24129PN74C / Android 17 上，播放正常，但诊断日志里在线补全全是
「元数据查询失败或未命中」「同一首歌正在查询，稍等」「手动匹配：无结果」。
逐条对上代码后，是四个独立问题叠在一起：

### 1. 每首歌都查不到封面/详情 —— iTunes 店面选错了（主因）

真机日志里的那首是 `ブルーバード (青鸟) - 生物股长.flac`。实测同一个检索词：

| `country` | `resultCount` | 第一条 |
| --- | --- | --- |
| `CN` | **0** | — |
| `US` | 12 | Blue Bird / Ikimonogakari / 218613ms |
| `JP` | 12 | ブルーバード / いきものがかり / 218613ms |

`country` 是**店面（storefront）**，不是语言。中国大陆商店没有音乐销售目录，
对 `media=music&entity=song` 几乎恒返回 0 条 —— 中文歌（周杰伦、邓紫棋）也一样，
只有 `US` / `JP` 能返回结果。Apple 开发者论坛也有同样的报告（CN 空、US 正常）。

上一版写的是：

```kotlin
val body = httpGet(CN) ?: httpGet(US) ?: return null
```

**Elvis 只在返回 `null` 时生效**，而「0 条」是 HTTP 200 + 合法 JSON，
`httpGet` 返回的是非空字符串，所以 US 兜底**从来没被触发过**，直接拿 0 条结果去解析就放弃了。

现在改成显式遍历店面、逐个解析 `resultCount`，只有拿到非空结果才进入打分；
命中即停（正常只发 1 个请求，避免撞上 iTunes ~20 次/分钟的静默限流）。
顺序按标题里有没有日文假名决定：有 → `JP → US → CN`，没有 → `US → JP → CN`。
`CN` 放最后只作兜底，不再浪费首选请求。

### 2. 中文/日文歌名被打低分

`cleanTitle` 原来只剥离 `(Live)`、`- Remastered` 这类尾巴，国内最常见的
「歌名 - 歌手.mp3」文件名会留下 `- 生物股长`，导致 `ブルーバード - 生物股长`
跟 iTunes 的 `ブルーバード` 打不出精确匹配分。现在当 `-` 后面那段与 artist 重合时剥掉。

另外 iTunes 打分加了一条防错配：标题、歌手**一个字都没匹配上**时，
必须时长差 ≤2 秒才允许入选（否则仅凭「时长碰巧接近」会把别的歌的封面贴上来）。
日志里那首本地时长 218613ms、iTunes 也是 218613ms，正好能过。

### 3. 「同一首歌正在查询，稍等」刷屏

旧逻辑用 `ConcurrentHashMap<Long, Boolean>` 占位，等待者轮询缓存 20×200ms = 4 秒，
超时就返回一句「稍等」；而两个源并行 + 各自 6s 连接 / 8s 读取，很容易超过 4 秒。
更糟的是**失败结果也被写进缓存**，而缓存判定里 `needCover = coverUrl == null` 恒为真，
于是每首歌、每次切歌都会重新查一遍、重新记一条失败日志。

现在：
- `inFlight` 改成 `CompletableDeferred<Result>`，等待者直接 `await()` 拿到**真实结果**，不再返回占位话术；
- `force=true` 的手动匹配会抢占执行权，不再被上一次自动查询挡住；
- 失败写「负缓存」并记时间戳，6 小时内不自动重试，手动匹配可强制忽略；
- 只有真正发过网络请求才写诊断日志，命中缓存不再刷屏。

### 4. 「手动匹配：无结果」

当时的 `rematchOnline()` 先 `clear()` 清缓存，再 `lookup(force=true)`，随后调用 `loadLyrics(song)`
（1.8.9 起已不再 `clear()`，见上面 1.8.9 第 3 节）。
而 `loadLyrics()` 会用 `cached()` 重填 `_onlineDetail` —— 被 inFlight 挡住时那次查询
**没有写缓存**，于是读回 `null`，日志就变成「无结果」。现在用局部变量保存查询结果，
并在 `loadLyrics()` 之后写回，日志也直接读局部变量。

### 5. 顺带修的诊断显示

日志里 `最后一次输入距今=89772s` 是 `lastQueueAtMs=0` 减出来的开机时长，
不是故障。44.1kHz 输入 → 48kHz 输出没超过 96kHz 上限，降采样器不参与是正常的；
现在显示「从未」，并在 `configure=0` 时补一句说明。

自检的「在线补全」段现在会显示命中的店面（JP/US/CN）、上次联网查询时间、
以及当前是「已缓存」还是「负缓存」，下次贴日志就能一眼区分是网络问题还是匹配问题。

## 1.8.7：修「切歌变暂停」+ 在线补全（歌词 / 封面 / 详情）

### 1. 「切歌有时候变成暂停」的三个真凶

三个都会**偶尔**发生，所以看起来像玄学：

**(1) 蓝牙双击被拆成两次单击**

上一版把连击窗口定在 320ms。蓝牙耳机（AVRCP）两下之间的间隔抖动比有线大得多，
超过 320ms 时第一下就被当成单击 → 380ms 后执行「暂停」，第二下又重新计时 →
你看到的就是「按了下一首，歌停了」。现在窗口 380ms，并且**执行前再核对一次**：

```kotlin
// 这 380ms 里已经切过歌 / 手动改过播放状态 → 这次单击属于旧状态，直接作废
if (n == 1 && (index != pendingIndex || isPlaying != pendingWasPlaying)) return
```

**(2) 蓝牙路由抖动被误判成「设备走了」**

切歌、蓝牙重连、车机切协议时，A2DP 会短暂拆掉又挂回来。上一版一看到路由消失就暂停，
正好撞在切歌那一瞬间。现在改成**延迟 1.5 秒二次确认**：

```
路由消失 → 挂一个 1.5s 的确认任务
  ├─ 1.5s 内路由回来 → 撤销任务，当没发生
  └─ 1.5s 后仍然没有 → 暂停，并记下「这次是被断开才停的」
```

**(3) 交叉淡化的交接协程会把你的操作「拽回去」**

`cancel()` 以前是异步收手（`scope.launch`），交接协程可能刚好在 `seekTo(next)`、`play()`
这些没有挂起点的行上，来不及停。现在改用同步收手，并且交接每一步都先问一句「还是我在管吗」：

```kotlin
fun alive() = job?.isActive == true
if (!alive()) return          // 用户已经切歌/暂停了，立刻走人
main.seekTo(nextIndex, target)
main.play()
```

### 2. 在线补全：歌词 + 封面 + 详情

| 源 | 提供 | 授权 |
| --- | --- | --- |
| [LRCLIB](https://lrclib.net) | **同步歌词**（LRC，带逐行时间轴） | 免费、无需 key |
| iTunes Search | 封面、专辑、年份、流派、时长 | 免费、无需 key |

两个都不需要注册，直接内嵌。查到的结果按歌曲 id 缓存：元数据进 SharedPreferences，
封面下载到 `filesDir/online_cover/<id>.jpg`。**命中缓存完全不发请求**，之后断网也能用。

> 只把「歌名 + 歌手 + 专辑名」发出去做搜索，不上传音频文件，也不上传任何设备信息。

### 3. 接这两个接口必须先搞清的坑（第 6 条是 1.8.8 补的，也是最致命的）

1. **LRCLIB 必须带 User-Agent**（格式「应用名 版本 (联系方式)」）。不带会被当匿名客户端限到
   ~45 次/分钟；带了标识可以到 ~90 次/分钟。超限返回 429，这里直接放弃本轮，不重试。
2. **LRCLIB 的 `duration` 参数是硬条件**：`/api/get` 只认与库内记录 ±2 秒内的时长，差一点就 404。
   所以先用 `/api/search`（不带 duration）拿 20 条候选，再自己按时长差 + 标题/歌手相似度打分排序。
3. **iTunes 的 `Content-Type` 是 `text/javascript`**（JSONP 时代遗留），不是 `application/json`。
   严格的 JSON 客户端会拒解析，这里不校验 content-type，直接读 body。
4. **iTunes 封面只有 100×100**。把 URL 里的 `100x100bb` 换成 `600x600bb` 就是大图（同一路径，
   CDN 支持多尺寸）。替换失败就回退原图。
5. **iTunes 限流是静默的**：超过 ~20 次/分钟不返回 429，而是直接给 `resultCount: 0`。
   所以「搜不到」不能当成「没这首歌」，更不能据此清掉已有缓存。
6. **【1.8.8】`country` 是店面不是语言，且「0 条」是 HTTP 200 不是错误**。
   实测 `country=CN` 对 `entity=song` 恒返回 0 条（大陆商店没有音乐销售目录），
   US / JP 正常。因此必须显式遍历店面、解析 `resultCount` 后才判定命中；
   用 `httpGet(CN) ?: httpGet(US)` 这种 Elvis 兜底**完全无效**（详见 1.8.8 章节）。

另外两个源都做了**节流**（LRCLIB 500ms、iTunes 1s 最小间隔）和**同一首歌只查一次**的去重。
1.8.8 起还加了负缓存：确认查不到的歌 6 小时内不自动重试，避免切歌时刷屏和触发限流。

### 4. 匹配怎么避免配错歌

两边都用同一套打分：标题完全一致 +100，包含 +45；歌手一致 +60，包含 +25；
时长差 ≤2 秒 +50、≤5 秒 +30；有同步歌词 +30、纯音乐 −15。**低于 40 分宁可不要**，
不会出现「搜到一首同名的就硬贴上去」。

标题还会先洗一遍：去掉 `(Live)`、`(Remastered 2011)`、`feat. xxx`、`- Radio Edit` 这些尾巴，
中文歌的 `（）【】` 也一并处理 —— 这一条对命中率的影响比想象中大。

### 5. 用在哪儿

- **歌词**：第 4 级来源。同目录 `.lrc` → 内嵌标签 → 都没有才联网。
  歌词面板底部会显示「网络 · LRCLIB」。
- **封面**：播放页、通知栏、锁屏都用。下载完立刻通过 `replaceMediaItem` 挂到当前播放项上
  （先占住 mediaId，避免被当成切歌把播放次数 +1）。
- **详情**：播放页歌手行下面多一行「年份 · 流派」。
- **设置 → 在线补全**：总开关、自动补歌词、自动补封面，以及「重新匹配当前歌曲」
  （清掉这首歌的缓存强制重查，副标题会显示上一次的匹配结果）。

自检里多一段：

```
--- 在线补全 ---
开关 开，自动歌词 开，自动封面 开
歌词源 LRCLIB，封面源 iTunes，店面 JP，歌词 38 行（带时间轴）；封面已找到（iTunes JP），2019 年，Pop
上次联网查询 3 分钟前（已缓存，不会再发请求）
```

店面显示 `JP` / `US` / `CN`，可以直接看出这次是从哪个 storefront 命中的；
如果显示「iTunes 未命中（US/JP/CN：网络不可达或超时）」，那是网络问题而不是歌太冷门。

## 1.8.6：耳机按键接管（单击/双击/三击）+ 蓝牙走人自动暂停

### 1. 为什么自己接管，而不是用 media3 内建的

反编译 media3 1.5.1 的 `MediaSessionImpl.onMediaButtonEvent` 后可以看到，它确实有一套双击逻辑，
但**有两个硬条件**：

```java
if (callback.onMediaButtonEvent(session, controller, intent)) return true;  // 先问我们
...
case KEYCODE_HEADSETHOOK / KEYCODE_MEDIA_PLAY_PAUSE:
    if (hasPendingPlayPauseTask()) { clearPendingPlayPauseTask(); secondClick = true; }
    else { setPendingPlayPauseTask(...); return true; }        // 先挂起等第二次点击
...
// 只有「没有媒体通知 controller 连着」时，双击才变成下一首
if (!isMediaNotificationControllerConnected() && secondClick) onSkipToNext();
```

问题在于：本 App 用的是自定义通知 provider，一旦通知 controller 连上，
双击就退化成「两次播放/暂停里被吞掉一次」，**下一首没了**；而**三击它压根没做**。

所以现在在 `Callback.onMediaButtonEvent` 第一行就返回 true 整体接管。

### 2. 按键映射

| 操作 | 动作 | 说明 |
| --- | --- | --- |
| 单击 | 播放 / 暂停 | 延迟 320ms 执行（不然双击的第一下就会先把歌停掉） |
| 双击 | 下一首 | 320ms 内第二下 |
| 三击 | 上一首 | 第三下**立刻**切，不再等 |
| 长按 | 忽略 | 留给系统语音助手，抢过来只会误触 |
| 上一首/下一首键 | 直接切 | 车机方向盘、部分耳机有独立键 |
| 快进/快退键 | ±10 秒 | 同上 |

有线耳机、蓝牙耳机（AVRCP）、车机方向盘键走的是同一条链路，所以一套逻辑全覆盖。

**那个 320ms 必须要有**：单击和双击共用一个键，不延迟的话双击会先暂停再切歌。
代价是单击暂停会有约 0.3 秒延迟——Spotify、Apple Music 也是这个数字（系统双击超时 300ms）。

### 3. 蓝牙走人 / 回来

ExoPlayer 自带 `handleAudioBecomingNoisy`，但它只认 `ACTION_AUDIO_BECOMING_NOISY` 这个广播，
部分车机熄火、蓝牙栈异常断开时根本不发，歌就在车里静悄悄继续跑（下次上车从中间开始，
很容易被当成「进度丢了」）。现在用 `AudioDeviceCallback` 主动盯路由：

- **正在放 + 蓝牙输出消失** → 暂停，并记一笔「这次是被断开才停的」；
- **同一副蓝牙回来** → 只有记过这笔才自动继续，其它情况绝不主动出声；
- 你自己手动按过播放/暂停，标记就清掉，下次连上不会突然冒出声音。

判断「是不是真的在走蓝牙」用的是 `getAudioDevicesForAttributes`（API 33+ 按媒体用法查实际路由），
低版本退化成 `isBluetoothA2dpOn`。不能用 `getDevices(GET_DEVICES_OUTPUTS)`——
那是「所有已连接的设备」，手表、车机只要连着就一直在列表里，哪怕声音走的是手机扬声器。

### 4. 开关（设置 → 播放）

- **耳机按键控制**：默认开。关掉就交回系统默认（只有单击，没有三击）。
- **蓝牙断开自动暂停**：默认开。
- **蓝牙重连后自动继续**：默认开，但只在「上次是被断开才停的」情况下生效。

### 5. 自检

设置 → 歌词 → 歌词状态，现在多一段：

```
--- 耳机与蓝牙 ---
最近按键：双击 → 下一首（累计收到 7 次），接管开
最近：设备断开：蓝牙输出消失，已暂停，当前蓝牙未用，断开暂停开，重连继续开
蓝牙未用，有线耳机未插
```

「累计收到 0 次」说明按键事件根本没进到 App（被别的播放器抢了，或者 ROM 拦截了）；
有次数但动作不对，就是映射问题。这两种情况一看就分得清。

## 1.8.5：混音衔接重做成 Apple Music 那种「渐」过去

前一版解决的是「交接瞬间的顿」，但整体听感还是不像 Apple Music。查下来是**曲线本身**的问题，
不是参数没调好。另外补了三件让接缝彻底消失的事。

### 1. 曲线：只在 cos/sin 上动手是不够的

先看业界实测（Spotify 用线性、Apple Music 用等功率）：

| 曲线 | 中点 | 端点行为 | 听感 |
| --- | --- | --- | --- |
| 线性 `1−t / t` | 各 −3dB | 有折角 | 中间塌一块 |
| 等功率 `cos/sin` | 各 −3dB，功率恒定 | `sin` 在起点斜率最大 | 下一首「忽然插进来」 |
| S 曲线（smoothstep） | 平缓 | 一阶导为 0 | 像呼吸 |

前几版用的是第二个。功率是恒定了，但**端点没处理**：`sin(θ)` 在 θ=0 处斜率是 1（最大），
所以交叉一开始下一首就往上冲。3 秒的交叉里，下一首在头 0.3 秒就窜到 −16dB，听感就是「插进来」。

这一版先把时间轴过一次 smoothstep：

```kotlin
q  = p²(3−2p)              // 两端导数为 0，中间最快
gOut = cos(q·π/2)^1.6      // 淡出方多给 1.6 次幂：先退到背景
gIn  = sin(q·π/2)          // 等功率，合成功率恒定
```

效果（3 秒交叉）：

| 进度 | 上一首 | 下一首 |
| --- | --- | --- |
| 10%（0.3s） | −0.01dB | **−27dB**（几乎听不见） |
| 30%（0.9s） | −0.6dB | −10dB（开始浮起来） |
| 50%（1.5s） | −6dB | −3dB |
| 70%（2.1s） | −19dB | −0.5dB |
| 90%（2.7s） | −27dB | −0.01dB |

两端都是「慢慢起、慢慢落」，中间 60% 才真正交替——这就是「呼吸」和「插进来」的区别。

`1.6` 次幂是给淡出方的额外压制：让上一首**先退到背景**，把中频位置让给下一首。
两首同时都在「主唱位置」的时间越短，越不像两个人抢麦。

### 2. 进度驱动，不是墙钟驱动

以前按 `elapsedRealtime` 推进曲线。主播放器缓冲卡一下，音量照降不误，结果就是
「音量已经到 0 了、歌还在响」，然后被硬切断。现在曲线由**真实播放位置**驱动：

```kotlin
p = (main.currentPosition − fadeStartPos) / total
```

音乐停，曲线就停；从车机往回拖进度，曲线跟着退回去（并直接取消本次衔接，免得剩下的歌一直小声）。

### 3. 下一首提前 4 秒预加载

以前到交叉点才 `setMediaItem + prepare`，解码器冷启动可能 200~800ms。
这段时间主已经在淡出、次级还没出声，实际重叠就只有 2 秒多，听着当然「急」。

现在到歌尾前 `衔接时长 + 4 秒` 就把下一首在次级上 `prepare` 好，
并且先 `play(volume=0)` 把解码器和 AudioTrack 拉起来，再停回 0 秒。
交叉开始时 `play()` 只是启动时钟，立刻能出声。

### 4. 音色对齐（这个最容易被耳朵抓到）

主播放器挂着均衡器 / 低音增强 / 环绕 / 响度增强（车机预设默认是开的），
次级以前是**干声**。于是淡入那几秒音色和后面几秒不一样——比音量突变更明显。

现在次级也挂一套同参数的 `AudioEffectEngine`（参数从主播放器实时同步）。
如果设备不允许第二套效果，静默降级，不影响播放。

### 5. 同一张专辑不交叉（Apple Music 的隐藏行为）

Apple 官方说明写着：连续播放同一张专辑的曲目时，crossfade 会**自动关闭**。
因为专辑是完整作品，曲目接缝是作者排好的（古典、现场、概念专辑尤其明显）。

现在照做：专辑名 + 专辑艺人相同就跳过混音，交给 gapless 无缝接。
设置 → 播放 → 歌曲衔接 → 「整张专辑不交叉」，默认开。

### 6. 时长建议

3 秒偏紧，4~6 秒最像 Apple Music（曲风越慢、编曲越满，越该长一点）。
12 秒适合环境音乐、后摇这类长尾段落。

自检里「歌曲衔接」一行现在会显示：
`方式 混音衔接，时长 5s，曲线 S 形等功率，引擎已启动，次级已就绪，预加载就绪，同专辑不交叉开，已混音衔接 → 歌名`

## 1.8.4：三种衔接方式可自由切换 + 修掉混音交接那一下「顿」

### 1. 现在有三种方式（设置 → 播放 → 歌曲衔接）

| 方式 | 做法 | 听感 |
| --- | --- | --- |
| 直接切换 | 交给 ExoPlayer 的 gapless | 上一首播完立刻接，无损文件本身无缝 |
| 淡出淡入 | **单**播放器：自己把音量压到 0，下一首从头升上来 | 中间有一小段安静，像电台换歌 |
| 混音衔接 | **双**播放器：上一首尾巴与下一首开头真正叠在一起 | DJ 混音那种「接着走」的过渡 |

时长 1~12 秒可调（默认 3 秒）。换方式时会先撤掉正在进行的过渡，不会留下一个还在出声的次级播放器。
「淡出淡入」只动音量、不碰曲目，所以它天然不会有接缝问题——嫌混音挑机器就切到它。

### 2. 「顿一下」的四个真实原因

上一版交接用的是**等功率曲线**（淡出 cos、淡入 sin）。这条曲线适合**两首不同的歌**
（不相关信号），但交接那一刻两路放的是**同一首歌同一段**（相关信号）：

```kotlin
// 相关信号：等功率在中点和成 1.41 倍 → 顶上 3dB
main = cos(θ), sec = sin(θ)     // cos²+sin² = 1（功率恒定）
// 相关信号应当用等幅（线性）：a + (1-a) ≡ 1（幅度恒定）
main = p, sec = 1 - p
```

配套改了另外三处，都是会听出「抽一下」的地方：

1. **`isPlaying == true` 不等于已经出声**：主播放器 seek 进下一首后要重新灌缓冲，
   这时就开始撤次级，会听到一抽。现在要等「缓冲够（`!isLoading`）+ 位置在走 + 40ms 稳定期」。
2. **位置漂移容忍度 75ms → 12ms**：两路差几十毫秒正好落在人耳最敏感的梳状滤波区间，
   听起来像回声。纠正时主音量为 0，这次 seek 是听不见的，不纠白不纠。
3. **交接前后不写元数据**：歌词每换一句都会 `replaceMediaItem`，正好撞上 seek 的话接缝更明显。
   现在过渡中与交接后 1.2 秒内，歌词先憋着，等消停了再补写（ViewModel 每 200ms 会再来一次，不会丢）。

换手窗口也从 96ms 缩到 60ms —— 两路是同一段音频，重叠越短越不容易听出重影。

## 1.8.3：歌曲之间的「衔接」——真正的交叉淡入淡出（不是动画）

上一版做的是**界面**过渡（封面/背景/标题换一下），声音还是硬切。这一版改的是**音频**：
上一首的最后 N 秒淡出，下一首同时从 0 淡入，两首歌真的叠在一起，像 Apple Music 的 Crossfade。

### 为什么必须两个播放器

一个 ExoPlayer 同一时刻只有一条音频输出，两首歌要同时出声只能是两个实例；
Media3 1.5.1 也没有内置 crossfade（只有 gapless）。所以：

- **主播放器**永远是唯一的「正主」：MediaSession、通知栏、锁屏、车机 AVRCP、歌词、进度条
  都挂在它身上，**绝不替换**——一替换，1.8.2 刚修好的那些全会断。
- **次级播放器**只负责把下一首从 0 播出来，不抢音频焦点、不挂音效，交接完就静音清空。

```
主：[======== A ========| 淡出 ↘          ]
次：                    [ 淡入 ↗ |==== B ====]
                                 ↑ 交接：主 seek 到 B 的同一位置，96ms 等功率换手
```

### 几个关键细节（都是踩过坑的点）

1. **等功率曲线**：淡出 `cos`、淡入 `sin`（cos²+sin²=1），总功率恒定。
   线性音量在中点只剩约一半功率，会被听成「中间掉了一下音量」。
2. **交接不能从 0 开始**：淡出结束时下一首在次级上已经跑了 N 秒，主若直接 `seekToNext()`
   会从 0 开始 → 两路差 N 秒 → 明显回音。所以是 `seekTo(下一首, 次级当前进度)`，
   期间主音量压到 0（次级继续可听，听不到空档），等主真的出声后再 96ms 等功率换手。
3. **漂移 ≤75ms 不纠正**：本地文件两路本来就同步，每次无谓 seek 反而容易出爆音。
4. **次级必须先出声再压主的音量**：否则次级解不出来时，主的淡出就变成「静音 3 秒 + 下一首从头开始」。
   等不到就整次放弃，退回直切。等它花掉的时间会从淡出时长里扣掉，保证淡出走完刚好接上。
5. **用户操作优先**：切歌 / 上一首 / 暂停 / 拖进度 / 换队列都会先撤掉正在进行的衔接；
   从通知栏、车机、锁屏按的键也会被 24ms 内的轮询发现并撤掉。
6. **引擎挂在播放服务上**，不是 ViewModel：App 退到后台、任务被划掉、锁屏时照样衔接。
7. 只有一首歌、单曲循环、时长不足 `衔接×2` 的短音频不接（别为 3 秒的提示音开两个解码器）。

### 设置

设置 → 播放 → **歌曲衔接**，滑块 0~12 秒，默认 3 秒；拖到 0 就是关闭（退回无损无缝直切）。
自检里的「歌曲衔接」一行会显示开关、引擎状态、次级播放器是否已就绪，以及最近一次交接的结论
（`已衔接 → 歌名，漂移 xx ms`）。

## 1.8.2：通知/锁屏/车机歌词「全都没了」的真因 + 恢复上次播放 + 切歌过渡

### 1. 为什么三条通道会一起消失（查 media3 1.5.1 源码得到，不是猜）

`MediaSessionService` 通知链的所有判断都挂在一个「内部 MediaController」上。
`addSession()` 时 media3 会自己建一条 controller（`MediaNotificationManager.addSession` →
`MediaController.Builder(...).buildAsync()`），然后：

```java
// MediaNotificationManager.onNotificationUpdated / updateNotification
if (!isSessionAdded(session) || !shouldShowNotification(session)) {
    maybeStopForegroundService(removeNotifications = true);   // 直接 cancel 通知
    return;
}
// shouldShowNotification 要求 controller != null 且 state != IDLE
```

而 `MediaControllerListener.onDisconnected()` 里明确写着：

```java
if (mediaSessionService.isSessionAdded(session)) mediaSessionService.removeSession(session);
mediaSessionService.onUpdateNotificationInternal(session, false);
```

结论：**这条内部 controller 只要断一次（澎湃 OS 抢占多媒体会话、binder 回收、系统清理），
会话就被移出服务，之后每次刷新通知都走「cancel 通知 + 退出前台」分支——
通知栏、锁屏播放条、车机 AVRCP 元数据一起消失，而播放本身照常。**
老代码只在 `onCreate` 里 `addSession` 一次，被摘掉之后永远回不来。
1.8.1 的守护还在 3 秒一次地 `release()` 旧会话重建，反而让旧会话的 controller 走 onDisconnected，
把新会话的通知一起 cancel 掉。

修复（`PlaybackService.guardOnce`，2 秒一次，顺序固定）：

1. `!isSessionAdded(session)` → `addSession(session)` 重新登记 + `onUpdateNotification(session,false)` 立刻重画；
2. 前台服务被 detach（`isPlaybackOngoing()==false`）→ 自己 `startForeground` 补，10 秒退避；
3. 通知不在 `activeNotifications` 里 → 同 id 补发。
   会话对象不再随便重建，只有真的 release 过才重建。

配套：
- 通知 `setOngoing(true)` + `setForegroundServiceBehavior(IMMEDIATE)`：暂停态也不会被误划掉，
  且 Android 12+ 不会把前台通知延后 10 秒。
- App 回到前台（`MainActivity.onStart`）与服务内 5 秒巡检都会 `ensureRunning()`：
  服务被回收过就重新拉起，会话与通知立刻恢复。

### 2. 蓝牙歌词判定修正

`getDevices(GET_DEVICES_OUTPUTS)` 返回的是「所有已连接的输出设备」，
手表/车机只要连着就一直躺在列表里，哪怕音频走的是手机扬声器。
结果 `carPriorityMode` 长期为 true，锁屏歌词（写 artist 那条路）被永久让出去。
改成问系统「按当前音频属性实际走哪个设备」：API 33+ 用 `getAudioDevicesForAttributes`，
低版本退化成 `isBluetoothA2dpOn/isBluetoothScoOn`，3 秒缓存。

### 3. 退出后重开，回到上次那首歌

- 每次切歌 / 暂停 / 每 5 秒 / 服务销毁 / 任务被划掉，都会把「队列 id + 当前第几首 + 进度」写进 SharedPreferences；
- 重新打开 App、曲库加载完后按 id 还原队列并 `prepare()` 成**暂停态**，停在原位置，不自己出声；
- 系统侧（蓝牙耳机按播放、系统媒体恢复卡片）走 `MediaSession.Callback.onPlaybackResumption`，
  清单里加了 `androidx.media3.session.MediaButtonReceiver` 来接收。
- 设置 → 播放 → 「启动时恢复上次播放」可关。

### 4. Apple Music 式切歌过渡

- 旧封面淡出并缩到 0.94，新封面 60ms 后淡入 + 从 1.06 缩到 1（560ms，FastOutSlowIn）；
- 背景高斯模糊层交叉淡入 700ms，整块背景「换色」而不是硬切；
- 标题 / 歌手行淡入 + 上移 1/5 行高，旧行反向上移淡出。

### 5. 自检变强了

设置 → 歌词 → 「歌词状态」现在会多打一段「系统播放界面」快照：
当前歌词行、三个开关、蓝牙是否真的在用、车机优先模式、媒体会话在不在、会话里的标题/歌手/专辑。
下次再出问题，把这段发出来就能直接定位是哪一环。

## 1.8.1 修复（澎湃OS 4 / Android 17）

这次是先查清系统侧规则再动手，三条结论都有出处。

**1. 通知栏 / 锁屏的播放条会「突然消失」→ 加守护进程**

澎湃OS 4 有「多媒体会话被抢占、莫名释放」的已知问题（小米在 4.0.5.0 的更新说明里提到
修复了一批会话抢占/释放异常）；Android 17 又收紧了后台音频：在后台与音频交互必须由
带 **WIU（仅在使用时允许）** 的前台服务承载，否则音频会被拦、连带着通知一起没了。

现在 `PlaybackService` 每 3 秒自检一次：

- 会话还能用吗（`session.player` 是否还是同一个播放器）→ 不能就重建会话并重新登记；
- 播放通知还在系统里吗（`NotificationManager.activeNotifications`）→ 不在就补发。

每次消失/重建都会带时间戳写进 **设置 → 通知自检 → 通知/会话守护记录**，
以后再出问题可以直接看出是「会话被抢」还是「通知被系统吞」。

同时把歌词触发的通知刷新改成带节流（≥400ms），不再每换一句都强行 `startForeground`。

**2. 车机歌词不刷新 → 撞上了 AOSP 的 AVRCP 一致性检查**

`MediaPlayerWrapper.isMetadataSynced()` 的规则是：队列当前项的 title / artist 必须和会话元数据
完全一致才放行元数据更新，不一致就只挂一个 2 秒兜底超时；而播放中每 250ms 一次的进度刷新
会不断重置这个超时，于是**车机永远收不到新歌词**（暂停两秒才偶尔收到一次）。

我们上一版把歌词同时写进了 `artist`，正好踩在这条规则上。现在：

- 检测到蓝牙音频（A2DP / SCO / 助听器）在使用时，自动进入「车机优先」；
- 此时只写 `albumTitle`（车机屏幕的专辑行），**歌手字段保持原样**，一致性检查通过；
- 断开蓝牙后恢复锁屏歌词（写 `artist`）。

**3. 锁屏**

Android 13+ 的锁屏播放器由 SystemUI 渲染，只读 `title` / `artist`，没有歌词字段；
澎湃OS 4 更进一步，锁屏音乐换成了系统自己的「音乐锁屏岛」。所以锁屏能否显示歌词，
取决于系统给不给这一行——我们的做法就是把歌词喂进 `artist`，能显示就显示。

## 1.8.0 新功能：歌词显示到通知栏 / 锁屏 / 车机

系统的播放界面只有「标题 / 歌手 / 专辑」三个文字位，**没有专门的歌词字段**，
所以歌词只能借位显示。三个开关各管一处（设置 → 歌词 → 显示到通知栏 / 锁屏 / 车机）：

| 位置 | 借哪个字段 | 说明 |
|---|---|---|
| 通知栏 | 通知正文第二行 | 我们自己的通知，完全可控。小米手环等镜像通知的设备也会跟着显示 |
| 锁屏 | `artist`（歌手行） | Android 13+ 锁屏由 SystemUI 只画标题 + 歌手两行，不占这一行就看不到歌词 |
| 车机 / 蓝牙 | `albumTitle`（专辑行） | AVRCP 只传 title / artist / album，车机屏幕那行专辑名会变成歌词 |

实现上用 `Player.replaceMediaItem()` 更新当前媒体项的 `MediaMetadata`：
官方文档与 androidx/media #2468 里维护者实测确认，同一 URI 替换只更新元数据、不中断播放。
原始歌手 / 专辑名备份在 metadata extras 里，关掉开关或切到无歌词的歌时自动还原。

两个已知限制：车机侧有些机型只在切歌时读一次元数据，歌词不会逐句刷新；
歌词每换一句会替换一次媒体项，个别车机可能有一帧的进度跳变。

## 1.7.4 修复

**播放页歌词区太矮、控制按钮被顶到屏幕中间**

根因是一个 Compose 布局错误：`Column` 里同时有两个 `Modifier.weight(1f)`——歌词区一个、
控制按钮下方的 `Spacer` 一个，两者会**平分**剩余高度。于是切到歌词模式后，歌词只拿到一半空间，
播放/暂停/上一首/下一首整排被顶到屏幕中部。现在歌词模式下那个 `Spacer` 改成固定 8dp，
歌词区独占全部剩余高度。

**通知仍未出现 → 让 App 自己说出原因**

播放 2.5 秒后检查 `NotificationManager.activeNotifications` 里到底有没有这条通知。
如果没有，直接 Toast 说明是哪一种：

- 通知权限没给
- 系统里本应用通知总开关关了
- 播放通知渠道被关闭（importance = NONE）
- 前台服务没起来（播放服务被系统拦了）
- 通知已提交但系统不展示（ROM 拦了媒体通知）

同时会退一步发一条**不依赖 MediaStyle 的朴素通知**（带上一首/暂停/下一首），保证至少可控。
结论也会写进「设置 → 通知自检 → 通知链路异常记录」。

另外把 `focusNotification` 的存储 key 换成 `focusNotificationV2`：老版本默认 true 时可能已经把
true 写进 SP，升级后仍会往通知里塞 `miui.focus.param`——没有焦点通知权限时，部分 HyperOS
会连整条通知一起吞掉。换 key 让所有老用户回到 false。

## 1.7.3 修复（通知不显示的真因）

前两版一直在通知权限、渠道、图标、service 启动方式上找原因，方向都是错的。查了 media3 1.5.1 源码后确认：

**`MediaSessionService` 的通知管理器只认「被登记进服务的 MediaSession」**：

```java
// MediaSessionService.java
public final void addSession(MediaSession session) {
    notificationManager.addSession(session);
    session.setListener(new MediaSessionListener());   // ← 通知刷新全靠这个 listener
}
```

会话只有两条登记途径：

1. 有 `MediaController` / `MediaBrowser` 连上来 → `onGetSession()` 返回它 → 自动 `addSession`；
2. 应用自己调 `addSession(session)`。

本 App 的 UI 是同进程直接持有 ExoPlayer（为了把音效挂到 audioSessionId 上），**从来没有 controller 连过服务**，
所以会话从未被登记 → `onNotificationRefreshRequired` 一辈子不触发 → `onUpdateNotification` / `startForeground`
一次都不会发生。**通知栏和锁屏全空，但歌照放——症状完全吻合。**

修复就是一行：`onCreate` 里建完 session 立刻 `addSession(session)`。

顺带补了两件事：
- `setListener { onForegroundServiceStartNotAllowedException() }`——Android 12+ 系统拒绝前台提升时
  media3 只会回调这里，不抛给调用方，之前完全不可见；现在会写进通知自检。
- 自己 `startForeground` + `notify` 的兜底保留，但只在 `isPlaybackOngoing` 为 false（media3 没进前台）时才提升。

> 参考：androidx/media issue #197（维护者明确说"不用 MediaController 的话 connect() 不会被调用"）、
> media3 1.5.1 `MediaSessionService.java` / `MediaNotificationManager.java`。

## 1.7.2 修复

通知栏 / 锁屏彻底重做，另外把歌词对轴收成一个按钮。

**通知为什么之前一直不出现**（三个原因叠加）：

1. 服务是用 `startService` 起的，Android 12+ 后台调用会抛异常，而调用点包在 `runCatching` 里 ——
   失败静默，服务根本没起来，MediaSession 也不存在，自然没有播放条。改为 `startForegroundService`，
   并把异常写进诊断。
2. 通知完全依赖 `MediaSessionService` 内部「要不要进前台」的判断。这个判断在纯本机播放、
   没有外部 controller 连接时不保证成立。现在改为播放时由服务主动 `startForeground()` + `notify()`，
   不依赖 media3 的时机判断。
3. 通知权限被拒之后，`requestPermissions` 不会再弹窗，回调直接返回 false，App 里也没有任何提示。
   现在按「没问过 / 还能问 / 彻底拒绝」三种状态处理，彻底拒绝直接跳系统通知设置；
   音乐库顶部还有一条常驻横幅，点一下就能去开。

另外把小米 `miui.focus.param` **默认关掉**：侧载包拿不到焦点通知权限时，带上这个参数
在部分 HyperOS 版本上会让系统把整条通知吞掉 —— 想试超级岛的人到设置里手动打开。

**歌词对轴**：原来的整条按钮栏把歌词挤掉一行，现在收成歌词右上角一个小胶囊
（显示「对轴」或当前偏移，如 `+0.3s`），点开才是调整面板。

## 1.7.1 修复

1. **歌词「跟不上」的真正原因**：行级 LRC 的填色时长以前写死 8 秒，一句只唱 3 秒时，
   填色还在慢慢爬，等下一句开始才「啪」地跳过去 —— 看起来就是跟不上。
   现在用「下一句的时间戳」当本句结束时间，填色速度和实际演唱长度对齐。
   时钟也改成「以播放器进度为锚点 + 帧间最多外推 200ms」，不再长期外推漂移。
2. **通知栏 / 锁屏仍然不显示**：换成自绘媒体通知 ——
   - 新建渠道 `mucar_playback_v2`、importance 用 DEFAULT（LOW 会被 ROM 折叠进静默通知）；
   - 带封面 largeIcon、`VISIBILITY_PUBLIC`、`CATEGORY_TRANSPORT`，锁屏才会当媒体卡片；
   - 播放后 1.5s / 4.5s 自检：如果媒体卡片一条都没出现，自动发一条兜底播放通知
     （上一首 / 暂停 / 下一首，按钮走广播，不依赖 MediaSession）；
   - 启动即申请通知权限；设置页新增「通知自检」+「发一条测试通知」+「打开系统通知设置」。
3. **小米超级岛 / 焦点通知**：媒体通知 extras 里加了 `miui.focus.param`
   （ticker、aodTitle、updatable），系统侧会把带 MediaSession 的媒体通知识别成「播放器岛」。
   设置页可查看焦点通知协议版本、是否支持超级岛、是否拿到焦点通知权限。
   注意：超级岛对第三方应用有白名单，侧载包可能拿不到权限，没有权限不影响通知本身。
4. 歌词微调条加了「全部」：把当前这首歌的偏移设为所有歌曲的默认值。

## 1.7.0 更新

1. **通知栏 / 状态栏 / 锁屏显示正在播放**：显式配置媒体通知（自绘小图标、独立渠道名），
   并把专辑封面写进 MediaMetadata，锁屏和通知卡片都能看到封面、进度条与上一首/下一首。
2. **歌词能读到了**：Android 13+ 分区存储下直接读同目录 .lrc 会被拦，之前「放了歌词却不显示」
   就是这个原因。当时改成三级兜底：文件 → 媒体库 → 音频内嵌标签（1.8.7 起再加一级在线补全）；设置里有一键开启
   「所有文件访问」的入口，也有「歌词状态」自检（显示来源、行数、是否带时间轴）。
3. **歌词不再跟不上**：进度刷新从 500ms 提到 100ms，时间轴改用单调时钟 + 倍速插值；
   当前行改成居中滚动（以前是滚到顶部，视觉上永远慢一行）；解析支持 LRC 的 `[offset:]` 标签
   与 GBK 编码；漏掉的时间轴可以用 ±0.1s / ±0.5s 手动对。
4. 歌词纯文本（无时间轴）也能显示，按行铺开。

## 目录

```
app/src/main/java/com/mucar/player/
├── MainActivity.kt        入口，edge-to-edge
├── MainViewModel.kt       播放状态、曲库、音效的单一数据源
├── audio/
│   ├── CarPreset.kt       车载预设（数值 = 50 基准，0~100 映射 -12~+12dB）
│   └── AudioEffectEngine.kt  把系统 AudioEffect 挂到 audioSessionId
├── data/
│   ├── Song.kt
│   ├── MusicRepository.kt MediaStore 查询
│   └── AlbumArtStore.kt   封面加载与缓存
├── player/
│   ├── PlayerHolder.kt    全局唯一 ExoPlayer
│   └── PlaybackService.kt MediaSessionService（通知栏/后台）
└── ui/                    各页面与组件
```

## 构建

已在本机（飞牛 NAS，无图形界面）跑通完整构建，产物：

- `MuCar-1.7.2.apk`（工作区根目录，13MB，v2 签名，可直接装）
- `app/build/outputs/apk/release/app-release.apk`（同上）
- `app/build/outputs/apk/debug/app-debug.apk`（19MB，debug 签名，仅供调试）

本机环境（已装好，重装系统后按此复现）：

```bash
export ANDROID_HOME=$HOME/android-sdk          # cmdline-tools + platform-35 + build-tools 35.0.0
export GRADLE_USER_HOME=$HOME/.gradle
$HOME/gradle-dist/gradle-8.9/bin/gradle :app:assembleRelease
```

网络受限时的处理（这台机器直连 dl.google.com 会超时）：

- SDK 包从腾讯镜像装：`SDK_TEST_BASE_URL=https://mirrors.cloud.tencent.com/AndroidSDK/`
- Gradle 发行版从腾讯镜像下：`https://mirrors.cloud.tencent.com/gradle/gradle-8.9-bin.zip`
- Maven 依赖走阿里云镜像（已写进 `settings.gradle.kts`）
- `gradle.properties` 里 `android.builder.sdkDownload=false`，否则每次构建都要等 dl.google.com 超时

若换到自己的电脑用 Android Studio 构建：直接打开 `MuCar` 目录，JDK 17+、SDK 35，
把 `local.properties` 里的 `sdk.dir` 改成你自己的 SDK 路径即可。

## 装机（小米 15）

1. 把 `MuCar-1.0.apk` 传到手机（微信文件传输助手 / 数据线 / 网盘都行）
2. 点击安装，HyperOS 会提示「未知来源应用」，选「允许本次安装」；若被「安全守护」拦截，
   在弹窗里选「继续安装」或临时关闭纯净模式
3. 打开 App → 授予「音乐和音频」权限 → 允许通知
4. 设置 → 应用设置 → 车载音乐：省电策略「无限制」+ 允许自启动，最近任务下拉锁定

签名说明：`mucar-release.jks`（密码 `<签名密码>`）是自签的，留在项目里方便后续版本覆盖升级。
丢了这把 key，新包就只能卸载重装。


## 关于「酷狗汽车音效」

酷狗那套是闭源 DSP 算法，没法照搬。这里做的是同类思路的等效实现——用系统自带的四个效果器
拼出车厢调音曲线：

| 预设 | 思路 |
| --- | --- |
| 原车音响 | 低频 +2.9dB 补偿，高频微抬，轻度响度补偿 |
| 重低音炮 | 低频 +8dB，BassBoost 拉满，中频让位 |
| 车厢环绕 | Virtualizer 强度 88%，拉开声场，人声居中 |
| 人声清晰 | 中频 +4.3dB、高频 +5.3dB，环绕几乎关闭 |
| 电音现场 | 高低两头抬升，中间下压，模拟现场感 |
| 高速摇滚 | 整体抬升对抗路噪，兼顾人声与鼓点 |

已知限制（真话）：

- **192kHz / 24bit FLAC 仍可能卡在缓冲**：1.6.5 的 AudioProbe 已定位到 MediaCodec 的 FLAC 解码器
  （降采样器 configure=0，数据没走到 AudioSink），下一步要么接软解，要么做 MediaPlayer 回退，尚未动手
- 读同目录 `.lrc` 需要「所有文件访问」权限（Android 11+ 分区存储限制），没开时只能用内嵌歌词；
  设置 → 歌词 → 允许读取同目录 .lrc
- 通知栏 / 锁屏卡片依赖通知权限；被 ROM 拦了就在系统设置里给「本地音乐播放器」开通知
- `Virtualizer` 在很多机型上厂商没实现，可能出现「滑杆有效但听不出环绕」，正常现象
- 音效作用在手机侧 DSP，再经蓝牙送到车机；车机自带 EQ 会叠加，所以车机建议设「平直」
- 喇叭外放时环绕效果很弱，插耳机或连车机才明显

## 还没做

- 192kHz FLAC 的兼容兜底（软解或 MediaPlayer 回退）
- 均衡器频点手动编辑、自定义音效曲线导入导出
- 在线歌词已做（1.8.7，LRCLIB 同步歌词 + iTunes 封面/详情，带缓存与开关；1.8.8 修好真机上的店面回退）
- 睡眠定时、倍速、歌单、悬浮歌词、桌面小组件已做，不用再问
