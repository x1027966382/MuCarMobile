# MuMusic 音效插件（.mueffect.json）

MuMusic 自有音效插件格式：纯数据 JSON，不执行任何代码。每个参数都真正进音频链：
EQ 写入系统 Equalizer（含预增益）、bass 写入 BassBoost、surround 写入 Virtualizer、
reverb 写入 EnvironmentalReverb（不支持时降级 PresetReverb）、loudness 写入 LoudnessEnhancer。

## 导入方式

App 内：音效页 →「导入插件」选文件，或「在线导入」粘贴链接（每行一个）。
也可以直接用本目录文件的 raw 链接在线导入，例如合集包 `luxury-bundle.mueffect.json`
一次导入全部 8 个。导入后自动应用第一个；同名同作者再次导入视为更新，不堆重复。
「我的音效插件」里可点选应用、删除；当前音效可「导出插件」分享。

## 格式

```json
{
  "format": "mumusic-effect",
  "formatVersion": 1,
  "name": "Aventador 风格",
  "author": "MuMusic",
  "version": "1.0.0",
  "description": "V12超跑座舱：低频轰鸣，高频锐利",
  "eq": [7, 7, 5, -2, -2, 1, 3, 5, 5, 4],
  "bass": 90,
  "surround": 85,
  "reverb": 8,
  "loudness": 30,
  "preGainDb": -6.0
}
```

| 字段 | 必填 | 说明 |
|---|---|---|
| format | 是 | 固定 `mumusic-effect` |
| formatVersion | 否 | 当前 1，高于 App 支持版本会被拒绝 |
| name | 是 | 名称，最长 24 字 |
| author | 否 | 作者，最长 32 字；与 name 一起作为更新去重键 |
| version | 否 | 插件版本字符串，如 `1.0.0` |
| description | 否 | 一句话说明 |
| eq | 是 | 10 段增益 dB，频点 31/62/125/250/500/1k/2k/4k/8k/16k Hz，钳制 ±12 |
| bass | 否 | 低音增强 0..100（BassBoost） |
| surround | 否 | 环绕声场 0..100（Virtualizer） |
| reverb | 否 | 混响空间 0..100 |
| loudness | 否 | 响度补偿 0..100（LoudnessEnhancer，最高 +15dB） |
| preGainDb | 否 | 预增益 -12..0 dB，只衰减防削顶；缺省按 EQ 最大提升自动计算 |

别名同样接受：`eqBandsDb`、`bassBoost`、`loudnessCompensation`、`desc`。

合集包：`{"format":"mumusic-effect-bundle","formatVersion":1,"effects":[插件, …]}`，
也接受裸数组 `[插件, …]`。单文件上限 256KB，最多导入 50 个。

## 示例

本目录 8 个示例（Aventador / 柏林之声 / 哈曼卡顿 / Bose / 宝华韦健 /
马克莱文森 / 音乐厅现场 / 纯净人声）均为听感模拟，非品牌授权或原厂调音；
参数差异刻意拉开（低频、环绕、混响、人声频段各有侧重），切换应能听出区别，
实际效果取决于耳机/车机与厂商效果器实现。
