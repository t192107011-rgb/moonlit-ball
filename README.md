# 月下舞会 · Moonlit Ball

原生 Android 双人节奏舞蹈游戏。玩法方向参考《哈利波特：魔法觉醒》的舞会体验，使用原创名称、界面与素材。

## 当前实现
- Kotlin + Jetpack Compose 原生 Android 项目，手机竖屏布局。
- 从系统文件选择器导入本地音乐，保留文件读取权限。
- Media3 ExoPlayer 播放，加入 FLAC 解码扩展。
- 舞会主界面、双人舞伴占位展示、四方向舞步输入。
- 独立节奏判定引擎：使用播放器媒体时间轴，而不是系统墙钟。
- PERFECT / GREAT / GOOD / MISS 四档判定，连击、最高连击、分数与准确率统计。
- 演示谱面按 100 BPM 生成；判定窗口为 ±55 ms / ±110 ms / ±180 ms。
- GitHub Actions 自动执行单元测试并构建 Debug APK。

## 当前限制
- 当前谱面是固定 BPM 的演示谱，不是对导入歌曲进行自动分析的结果。
- 舞伴仍为占位图形，尚未接入真实舞蹈骨骼动画。
- 尚无谱面编辑器、自动 BPM/节拍分析、音画偏移校准、成绩持久化和背景视频。
- FLAC 解码已加入依赖，但仍需在实体设备上覆盖不同 Android 版本验证。
- CI 构建结果以 Actions 页面实际状态为准；尚未宣称通过真机测试。

## 构建
使用 Android Studio 打开仓库根目录，安装 JDK 17 与 Android SDK 35。也可在安装 Gradle 8.10.2 的环境执行：

```bash
gradle testDebugUnitTest assembleDebug
```

## 下一阶段
1. 自动分析导入歌曲的 BPM、节拍与段落，生成可编辑谱面。
2. 增加判定偏移校准与节奏轨道动画。
3. 实现舞伴动作、舞会场景和成绩记录。
4. 在多种 Android 设备上验证 FLAC、WAV、MP3、AAC、OGG 的导入和播放。
