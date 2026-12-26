# Baseline Profile

现状（1.4.45）：已接入 `androidx.profileinstaller` 运行时，Compose / Media3 等库
自带的 baseline profile 在 Android 13 以下也能安装生效，覆盖大部分启动路径。

本项目自己的 profile 尚未生成：生成需要真机或模拟器跑一遍冷启动采集，
本地无设备时做不了。生成步骤（有设备时执行）：

1. 新增 `:baselineprofile` 模块（`com.android.test` + `androidx.baselineprofile`
   插件，`targetProjectPath = ":app"`），`:app` 侧加
   `baselineProfile(project(":baselineprofile"))` 与插件配置。
2. 写 `BaselineProfileRule` 用例：冷启动到首页、滚动首页、打开播放页。
3. `./gradlew :app:generateReleaseBaselineProfile`（真机或 CI 模拟器）。
4. 生成的 `baseline-prof.txt` 随仓库提交，之后每次发版自动打包；
   profile 过期只会让加速打折，不会崩。

注意：生成模块的插件版本需与 AGP 9.1.1 对齐，接入时先在 CI 验证配置，
不要与功能改动混批。
