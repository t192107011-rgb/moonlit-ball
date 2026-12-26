# 月下舞会 · Moonlit Ball

原生 Android 双人节奏舞蹈游戏原型。玩法方向参考《哈利波特：魔法觉醒》的舞会体验，使用原创名称、界面与素材。

## 当前基础版本
- Kotlin + Jetpack Compose 原生 Android 项目。
- 本地音乐导入与试听。
- Media3 ExoPlayer 播放，并加入 FLAC 解码扩展。
- 舞会主界面、双人舞伴展示、基础节奏输入、分数与连击状态。
- 手机竖屏布局。

## 构建
使用 Android Studio 打开仓库根目录，安装 JDK 17 与 Android SDK 35，然后运行 Gradle Sync 并构建 app。

## 后续开发
1. 基于音频时间轴实现可编辑谱面与 PERFECT / GREAT / GOOD / MISS 判定。
2. 实现舞步轨道、节拍预览、BPM 分析和音画校准。
3. 增加 AI 舞伴动作、舞蹈动画、歌曲库与成绩保存。
4. 在多种 Android 设备上验证 FLAC、WAV、MP3、AAC、OGG 的导入和播放。
