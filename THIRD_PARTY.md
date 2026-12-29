# 第三方来源与发布边界

| 组件 | 固定版本、来源与说明 |
| --- | --- |
| qwen3-tts.cpp | [Markon101 / 723f077f](https://github.com/Markon101/qwen3-tts.cpp/tree/723f077f4b5162ffa278aecb6d2a4aeea67e93d4)，[随附声明](notices/qwen3-tts.cpp.txt)。此处仅保留应用使用的有状态解码、跨块缓存和音色相关补丁。 |
| GGML | [Markon101 / 717597a2](https://github.com/Markon101/ggml/tree/717597a2aa208a78b773a146544f4d28825ff08b)，[MIT](notices/ggml.txt)。 |
| ONNX Runtime Android | [Microsoft 1.22.0](https://github.com/microsoft/onnxruntime/tree/v1.22.0)，[MIT](https://github.com/microsoft/onnxruntime/blob/v1.22.0/LICENSE) 及其[依赖声明](https://github.com/microsoft/onnxruntime/blob/v1.22.0/ThirdPartyNotices.txt)。从 Maven Central 获取 AAR。 |
| Lucide | `lucide-static` 0.468.0，图标子集和原声明见 [lucide.css](app/assets/lucide.css)。 |
| Qwen3-TTS | [0.6B CustomVoice](https://huggingface.co/Qwen/Qwen3-TTS-12Hz-0.6B-CustomVoice)、[1.7B CustomVoice](https://huggingface.co/Qwen/Qwen3-TTS-12Hz-1.7B-CustomVoice) 和 [Tokenizer](https://huggingface.co/Qwen/Qwen3-TTS-Tokenizer-12Hz)。转换权重与对齐模型从 ModelScope 独立下载。 |
| 构建工具 | Android SDK / NDK、R8 8.7.18、Hexagon SDK 6.4.0.2 等由构建者另行取得，不随源码提供。 |
| 逐词对齐 | [Xenova/wav2vec2-base-960h 的量化 ONNX](https://huggingface.co/Xenova/wav2vec2-base-960h/tree/a19f851b3d42865797e410752b4c570c871e4825/onnx)，`align.onnx` 与该版本的 `model_quantized.onnx`、`model_uint8.onnx` 的 SHA-256 一致。原始 [facebook/wav2vec2-base-960h](https://huggingface.co/facebook/wav2vec2-base-960h) 标注 Apache-2.0。 |

## 公开分发前

- [MIT](LICENSE) 仅覆盖语澜的原创代码，不改变下列第三方组件的授权。
- 固定的 qwen3-tts.cpp 分支标注 MIT，但其随附声明第 1 项注明更早的上游当时未指定许可。发布前需核清相关代码的授权范围。
- 对齐模型的 ONNX 转换仓库未单独标注许可。分发前请核对转换产物的授权及上游署名要求，不以合集标签代替各文件的许可。
- 公开 APK 前，应核对 Hexagon DSP 产物和 NDK 运行库的再分发条款，并按实际打包内容附上第三方版权与许可文本。不要公开构建缓存、SDK 头文件包和签名材料。
