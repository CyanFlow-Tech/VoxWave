---
license: apache-2.0
tags:
  - voxwave
  - text-to-speech
  - Qwen3-TTS
  - GGUF
  - ONNX
  - Android
---

# 语澜（voxwave）｜英文讲稿跟读模型

语澜是一款在手机上练习英文演讲的应用。输入自己的讲稿，选一个音色，手机会生成朗读录音，再把单词与声音逐一对齐。练习时可以点一个词接着听，观察停顿长短与音高变化，或选中一个意群反复跟读。

这里存放的是**应用使用的模型文件**，不含 Android 安装包。模型下载完成后，朗读、对齐和制谱均在手机上进行。当前适配目标为小米 14（骁龙 8 Gen 3，Hexagon V75），其他机型尚未验证。

## 第一次使用，下载哪些文件？

在语澜的「设置」中选择 **0.6B Q8**，点击「下载模型」即可。应用会自动下载所需的三个文件并校验 SHA-256。无需手动克隆整个仓库。

| 用途 | 仓库内路径 | 大小 |
| --- | --- | ---: |
| 0.6B Q8 主模型，建议先用这一档 | `models/06-q8.gguf` | 1,325,191,040 字节 |
| 1.7B Q8 主模型，可选，支持朗读风格提示词 | `models/17-q8.gguf` | 2,434,826,336 字节 |
| 两档共用，将语音码还原成 24 kHz 波形 | `models/qwen3-tts-tokenizer-f16-f16.gguf` | 374,709,408 字节 |
| 两档共用，将英文单词与录音对齐 | `align.onnx` | 95,286,046 字节 |

两档主模型任选其一。含共享组件，0.6B 约需下载 **1.80 GB**，1.7B 约 **2.90 GB**。同时保留两档约 **4.23 GB**。以上是十进制文件大小，不是运行内存需求。请另留出录音和缓存空间。

## 试读一段自己的讲稿

可以先选 Ryan 或 Vivian，生成下面这段开场白的朗读谱。

> Before we begin, let me show you how a small change can make a big difference.

> 在开始之前，我想向大家展示一个小小的改变能带来多大的不同。

到「练习」中点一下 *begin*，听听朗读者停了多久才接着念 *let*。停顿和音高取自合成录音，重弱读与连读标记仅供练习参考。逐词对齐可能出现偏差，尤其是专有名词、数字和缩写，请以实际录音为准。

## 开发者说明

主模型使用 Qwen3-TTS CustomVoice 的 GGUF 转换版本。语澜使用 CPU 生成语音码，借助 GGML 的 Hexagon 后端分块解码；满足条件的相邻短句可合批处理。这里的 GGUF 文件配合语澜的语音推理引擎使用，不能当作普通对话模型直接加载。对齐模型使用 ONNX Runtime，输入为 16 kHz 单声道音频。

手动下载时请保留上表中的文件名和目录结构，并对照仓库根目录的 `models.sha256` 校验文件。自建镜像时只替换下载地址，不要重新量化或修改文件内容，否则应用的完整性校验会失败。

## 模型来源与许可

- 语音合成：[Qwen3-TTS 0.6B CustomVoice](https://huggingface.co/Qwen/Qwen3-TTS-12Hz-0.6B-CustomVoice)、[1.7B CustomVoice](https://huggingface.co/Qwen/Qwen3-TTS-12Hz-1.7B-CustomVoice) 及 [Qwen3-TTS Tokenizer](https://huggingface.co/Qwen/Qwen3-TTS-Tokenizer-12Hz)，上游标注 [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0)。本仓库提供转换后的 GGUF 文件，主模型为 Q8，共享解码器为 F16。
- 逐词对齐：[facebook/wav2vec2-base-960h](https://huggingface.co/facebook/wav2vec2-base-960h) 的上游许可为 Apache-2.0。`align.onnx` 与 [Xenova 量化 ONNX 版本](https://huggingface.co/Xenova/wav2vec2-base-960h/tree/a19f851b3d42865797e410752b4c570c871e4825/onnx) 中的 `model_quantized.onnx` 字节一致。转换仓库未单独标注许可。

语澜原创代码使用 MIT 许可证。模型权重不随应用代码重新授权，使用或再分发时请遵循各自的上游许可与署名要求。
