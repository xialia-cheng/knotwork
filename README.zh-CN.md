<p align="center">
  <img src="brand/review/launcher-rounded.png" width="144" height="144" alt="织问应用图标">
</p>

<h1 align="center">织问 · Zhiwen</h1>

<p align="center"><a href="README.md">English</a> · <strong>简体中文</strong></p>

<p align="center">
  面向 Android 的开源 AI 助手与可视化流程工具。<br>
  在手机上运行本地模型，把对话、工具和判断步骤连成可复用的流程。
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-4d669a" alt="Apache 2.0 开源许可证"></a>
  <a href="#源码构建"><img src="https://img.shields.io/badge/version-0.14.0-4d669a.svg?label=%E6%BA%90%E7%A0%81" alt="源码版本 0.14.0"></a>
  <a href="#下载与更新"><img src="https://img.shields.io/badge/Android-14%2B-38765e?logo=android&amp;logoColor=white" alt="支持 Android 14 及以上版本"></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Kotlin-7652a4?logo=kotlin&amp;logoColor=white" alt="Kotlin">
  <img src="https://img.shields.io/badge/Jetpack%20Compose-4d669a?logo=jetpackcompose&amp;logoColor=white" alt="Jetpack Compose">
  <a href="https://github.com/xialia-cheng/knotwork/releases"><img src="https://img.shields.io/github/downloads/xialia-cheng/knotwork/total?label=%E4%B8%8B%E8%BD%BD%E9%87%8F&amp;color=4d669a" alt="GitHub 累计下载量"></a>
</p>

<p align="center">
  <a href="#下载与更新"><strong>下载 APK</strong></a> ·
  <a href="#主要功能">主要功能</a> ·
  <a href="#隐私与联网">隐私与联网</a> ·
  <a href="#源码构建">源码构建</a>
</p>

<p align="center">
  <strong>上游致谢</strong><br>
  织问基于 <a href="https://github.com/alexeyw/knotwork">Knotwork</a> 独立维护。
  感谢原作者 <a href="https://github.com/alexeyw">Aleksei Volodin</a> 和 Knotwork 的贡献者开放源码。
  <a href="NOTICE">版权与第三方声明</a>
</p>

---

## 下载与更新

织问支持 **Android 14 及以上版本**。GitHub 上目前可下载的是历史预览版
[`zh-latest`](https://github.com/xialia-cheng/knotwork/releases/tag/zh-latest)。体验当前主线请参见[源码构建](#源码构建)。

历史预览使用 `app.knotwork.android`，当前织问的正式包名是 `me.lcfuns.zhiwen`，调试包名是
`me.lcfuns.zhiwen.debug`。迁移聊天、流程和设置时，可以先在旧应用导出加密备份，再在织问恢复。
核对数据后再决定是否移除旧应用。 [备份与恢复](docs/user-guide.md#backup--restore)

## 主要功能

- **本地聊天**。下载兼容模型后，通过 LiteRT-LM 在手机上运行推理。也可以按需配置云端模型或自建服务。
- **可视化流程**。把输入、模型、工具、分支和输出连成流程。在手机上编辑，或把独立的 HTML 编辑器下载后在浏览器里打开。 [浏览器流程编辑器](pipeline-editor.html)
- **一句话起草流程**。配置 DeepSeek 后，可以用一句话描述需求，检查生成的流程草案，再确认保存。
- **工具与审批**。使用应用内的文件、维基百科查询等工具，也能连接自己的 MCP 服务。默认情况下，敏感或破坏性操作会显示待执行的内容，并等你确认。
- **备份与迁移**。聊天、流程、设置和工作区文件可以通过加密备份转移。 [完整功能指南（英文）](docs/user-guide.md) · [上游分享流程演示](README.md#see-it-work)

## 隐私与联网

本地模型在设备上处理推理。云端模型、外部 MCP 服务、联网工具、模型下载和更新检查会走各自的网络路径。
配置或运行相关功能前，可查看它们的联网范围。聊天数据库和凭据在本地加密存储。 [完整隐私说明（英文）](PRIVACY.md)

## 源码构建

准备 JDK 21 和 Android SDK，按项目贡献指南配置 SDK 路径后构建 FOSS 调试包。 [构建环境与测试说明（英文）](CONTRIBUTING.md#dev-setup)

```bash
git clone https://github.com/xialia-cheng/knotwork.git
cd knotwork
./gradlew :app:assembleFossDebug
```

安装包位于 `app/build/outputs/apk/foss/debug/app-foss-debug.apk`。使用过程中遇到的问题或建议可以发到 [GitHub Discussions](https://github.com/xialia-cheng/knotwork/discussions)。
