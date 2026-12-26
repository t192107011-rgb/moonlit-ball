# 月下舞会 · Moonlit Ball

原生 Android 双人节奏舞蹈游戏。玩法方向参考《哈利波特：魔法觉醒》的舞会体验，使用原创名称、界面与素材。

## 当前实现
- Kotlin + Jetpack Compose 原生 Android 项目，手机竖屏布局。
- 从系统文件选择器导入本地音乐，保留文件读取权限。
- Media3 ExoPlayer 播放本地音频。
- 舞会主界面、双人舞伴占位展示、四方向舞步输入。
- 节奏判定基于播放器媒体时间轴：PERFECT / GREAT / GOOD / MISS。
- 统计分数、连击、最高连击、准确率，并自动结算漏按。
- 本地音频节拍分析：通过 Android MediaExtractor / MediaCodec 解码 PCM，提取短时 RMS 能量包络，估计 BPM 与节拍网格。
- 分析谱可直接用于舞会；分析失败时仍可选择演示谱。
- GitHub Actions 自动执行单元测试并构建 Debug APK。

## 当前限制
- BPM 估计基于能量起音与自相关，适合稳定节拍；复杂切分、变速、弱鼓点和前奏可能需要人工校准。
- 当前自动谱面是按检测到的节拍生成四方向舞步，不是完整的音乐结构/舞蹈编排。
- 舞伴仍为占位图形，尚未接入真实舞蹈骨骼动画。
- 尚无谱面编辑器、音画偏移校准、成绩持久化和背景视频。
- 音频解码依赖设备支持的 Android 平台解码器；不同格式与设备仍需真机验证。
- CI 构建结果以 Actions 页面实际状态为准；尚未宣称通过真机测试。

## 构建
使用 Android Studio 打开仓库根目录，安装 JDK 17 与 Android SDK 35。也可在安装 Gradle 8.10.2 的环境执行：

```bash
gradle testDebugUnitTest assembleDebug
```

## 下一阶段
1. 加入可编辑 BPM、拍点偏移和谱面编辑器。
2. 增加判定偏移校准与节奏轨道动画。
3. 实现舞伴动作、舞会场景和成绩记录。
4. 在多种 Android 设备上验证 FLAC、WAV、MP3、AAC、OGG 的导入、解码与播放。
