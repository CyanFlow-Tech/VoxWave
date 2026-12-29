# 语澜（voxwave）

语澜是一款用于练习英语语音语调的 Android 跟读工具。你可以粘贴一段自己想读的英文，让语澜读给你听，也可以从视频里截取几句话，跟着原声练习。跟读时，语澜会在原文上标出停顿的长短和音高的起伏，方便你对照着模仿。遇到跟不上的地方，点一下相应的单词，就能从那里开始反复跟读。

**语澜需要 Android 9 及以上版本和 64 位 ARM 系统。即使手机没有 NPU，也能用 CPU 合成语音。** 目前只在小米 14（骁龙 8 Gen 3）上做过真机测试，其他机型的兼容性和合成速度还有待验证。

## 主要功能

| 功能 | 用法 |
| --- | --- |
| 英文朗读 | 粘贴英文，任选 9 种音色之一生成示范朗读。使用 1.7B 模型时，还能用提示词调整语速、语气和停顿，收藏常用风格并设为默认模板。 |
| 视频原声 | 通过悬浮气泡截取手机正在播放的视频和内部声音，单段最长 5 分钟。自动转写英文，保留原声和画面，识别有误时可长按单词修改。 |
| 朗读谱 | 单词与声音逐一对齐，标出停顿秒数、音高曲线和尾调走向。可显示或隐藏重读、弱读音标和连读提示。 |
| 定位与跟读 | 点单词从该词听起，点音高曲线定位到词内。可在相邻意群间切换、循环本组，或用 0.65×、0.8×、1×、1.2× 四档速度播放。 |
| 原声回放 | 跟读时同步看视频，也可以收起画面，只看朗读谱，或全屏回看原片段。 |
| 保存与导出 | 打印朗读谱或保存为 PDF。用英文稿件合成的录音还可以导出为 WAV。 |

朗读谱上的停顿时长和音高曲线都来自实际录音，而重读、弱读和连读标记仅供跟读时参考。语澜不对发音打分。

## 快速上手

[下载 Android 安装包](https://github.com/CyanFlow-Tech/VoxWave/releases/latest)并安装语澜后，打开应用的「设置」。初次使用建议选择 **0.6B Q8**，合成引擎保持默认的「自动」模式，再点「下载模型」。首次下载约 1.80 GB，支持断点续传。

模型下载完成后，朗读、转写和制谱都在手机上完成。接下来，打开「稿件」页，选择想跟读的材料。

- **英文稿件**：点「示例」或粘贴一段英文，选好音色，点「生成朗读谱」。
- **原声片段**：点「开启悬浮气泡」并按系统提示授权。切到视频播放应用，轻点气泡开始录制，再点一次保存。回到语澜选中片段，生成朗读谱。录音权限只用于采集设备内部声音，部分应用不允许录制。

生成朗读谱后，在「练习」页点一个想模仿的词，听清它前后的轻重和停顿，再点「循环本组」反复跟读。

## 合成引擎

如果想切换合成方式，可以打开「设置 → 合成引擎」。两种模式共用同一套模型，切换时无须重新下载。

- **自动**（默认）：在识别出的骁龙 8 Gen 3（SM8650）设备上，优先由 CPU 生成语音码、Hexagon V75 解码波形。其他设备直接用 CPU。加速引擎启动失败时，应用会尝试可用的 CPU 版本。
- **仅 CPU**：不调用 NPU。应用根据处理器支持的指令选择加速版或通用版。如果自动模式下合成不稳定，可以切到这一项再试。

要确认手机实际使用了哪种引擎，点「预加载模型」，加载成功后就能在设置页看到结果。如果想比较两种模式的合成速度，请为每种模式选一段尚未合成的英文，否则应用可能会直接播放缓存的录音。

## 模型与存储

源码和 APK 都不包含模型权重，首次使用时需要从 [ModelScope](https://modelscope.cn/models/mrqingchuan/ReadBeats-Models/files) 单独下载。下载地址中的 `ReadBeats-Models` 沿用了上传模型时的仓库名。

各文件的下载路径、精确字节数和 SHA-256 以 [ModelFile.java](app/ModelFile.java) 中的清单为准。你也可以在设置中更换 HTTPS 下载源，但下载的文件内容必须与清单匹配。

| 选择 | 主模型 | 含共享组件的下载量 |
| --- | --- | ---: |
| 0.6B Q8 | `models/06-q8.gguf` | 约 1.80 GB |
| 1.7B Q8 | `models/17-q8.gguf` | 约 2.90 GB |

两个模型共用 `models/qwen3-tts-tokenizer-f16-f16.gguf` 和 `align.onnx`。上表中的下载量都包含这两个文件，按十进制计算，不含录音、缓存和 APK。若只想检查远端文件的元数据，可运行 `python -X utf8 check.py --models`，无须下载权重。

## 从源码构建

本项目不使用 Gradle，构建时直接调用 PowerShell、CMake 和 Android SDK 工具，另外还需要 Python 3.9+、Git 和 tar。首次运行准备脚本时，脚本会从上游公开仓库下载并校验源码和依赖。

如果**仅构建 ARM64 CPU 版**，可以跳过 Linux 和 Hexagon SDK。按下文的 Windows 环境要求配置好 NDK 和 Ninja 后，依次运行 `python -X utf8 -B prepare.py` 和 `.\build.ps1 -RebuildEngine -CpuOnly`。后续打包时也要保留 `-CpuOnly`。

如果要构建支持 V75 加速的标准包，则需先在 Linux 上生成 V75 依赖，再到 Windows 上编译 Android 包。请为两个平台分别准备干净的项目目录，不要共用整个 `engine/work`。

**1. Linux x86_64 生成 V75 依赖。** 需要 CMake、编译工具和 [Hexagon SDK 6.4.0.2](https://github.com/snapdragon-toolchain/hexagon-sdk/releases/tag/v6.4.0.2)（工具 19.0.04）。在项目根目录运行：

```bash
python3 prepare.py sources
# 将 Linux SDK 解压到 engine/work/6.4.0.2，确保下列文件存在
test -f engine/work/6.4.0.2/build/cmake/hexagon_fun.cmake
bash engine/dsp.sh
```

只将本次生成的 `engine/work/host.tgz` 交给 Windows 端，包含 DSP 库、接口和主机编译需要的头文件。已有同版本、同源码的可信产物可复用。此包包含 SDK 内容，不随源码分发。

**2. Windows 编译 Android 包。** 使用 PowerShell 7.4+、JDK 21、Android SDK Platform 33、Build Tools 33.0.2、NDK r30、CMake 和 Ninja。把 `java`、`javac`、`jar`、`cmake`、`python`、`git`、`tar` 和 `ninja` 加入 PATH；也可将 `NINJA` 指向 `ninja.exe`。设置 `ANDROID_HOME` 和 `ANDROID_NDK_ROOT`，分别指向 SDK 和 NDK 根目录。以下命令在项目根目录执行：

```powershell
python -X utf8 prepare.py
tar -xzf .\host.tgz -C .\engine\work
.\build.ps1 -RebuildEngine
```

第一步的压缩包请放在 Windows 项目根目录。准备脚本锁定上游源码、R8 和 ONNX Runtime 的 SHA-256。编译日志在 `engine/work/config.log` 和 `engine/work/host.log`。只改 Java 或网页资源时可直接执行 `.\build.ps1`。改动引擎必须加 `-RebuildEngine`。升级上游或补丁请从干净目录重建。

**3. 检查与签名。** 默认输出 `out/<构建编号>/voxwave-unsigned.apk`，不能直接安装。使用自己的仓库外密钥签名，按工具提示输入密码。脚本会校验签名，不保存密码。下例的 `$env:VOXWAVE_KEYSTORE` 和 `$env:VOXWAVE_ALIAS` 分别为本机密钥文件路径和别名。

```powershell
.\build.ps1 -KeyStore $env:VOXWAVE_KEYSTORE -KeyAlias $env:VOXWAVE_ALIAS
$apk = Get-ChildItem out/*/voxwave.apk | Sort-Object LastWriteTime -Descending | Select-Object -First 1
python -X utf8 check.py --apk $apk.FullName --models
```

## 读代码和移植

- [Studio.java](app/Studio.java) 和 [assets](app/assets/) 是 Android 与本地网页界面。[Book.java](app/Book.java) 调度段落合成、逐词对齐和朗读谱生成。相邻两段满足单句条件时可以合批。
- [Engine.java](app/Engine.java) 通过 ARM64 硬件能力检测选择 FP16 + DOTPROD 加速版或 NEON 通用版。启动失败或工作进程异常退出时，依次回退到可用的 CPU 版本。切换模式或重启应用可重试。通用版在生成语音码后再解码，加速版并行生成与解码。均按 16 帧分块，每路独立保留 72 帧注意力窗口状态。详见 [worker.cpp](engine/worker.cpp) 和 [解码补丁](engine/streaming.patch)。
- **引擎分块不等于播放器流式起播。** 工作进程交付 WAV 后，应用逐段做对齐和制谱。首块 PCM 的时间不能当成用户开始跟读的时间。
- 移植 V75 以外的 NPU 时仍须核对 DSP 架构和系统 FastRPC 支持，再检查 [DSP 构建](engine/dsp.sh)、[主机编译参数](engine/build.ps1)、[库打包清单](build.ps1) 和引擎参数。CPU 版不需要这些 DSP 组件。最低 SDK 不代表已在所有 ARM64 机型上实测。

## 许可证

语澜的原创代码采用 [MIT 许可证](LICENSE)（[中文对照](LICENSE.zh-CN.md)）。第三方代码、工具与模型权重保留各自的许可，详见 [第三方说明](THIRD_PARTY.md)。
