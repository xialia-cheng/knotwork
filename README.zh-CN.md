<p align="center">
  <img src="brand/review/launcher-rounded.png" width="144" height="144" alt="织问应用图标">
</p>

<h1 align="center">织问 · Zhiwen</h1>

<p align="center"><a href="README.md">English</a> · <strong>简体中文</strong></p>

<p align="center">
  面向 Android 的开源本地 AI 聊天与可视化流程工具。<br>
  在手机上运行兼容模型，把模型、工具和判断步骤连成可查看、可复用的流程。
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-4d669a" alt="Apache 2.0 开源许可证"></a>
  <a href="#版本与兼容性"><img src="https://img.shields.io/badge/version-1.1.8-4d669a.svg?label=%E6%BA%90%E7%A0%81" alt="源码版本 1.1.8"></a>
  <a href="#系统要求"><img src="https://img.shields.io/badge/Android-14%2B-38765e?logo=android&amp;logoColor=white" alt="支持 Android 14 及以上版本"></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Kotlin-7652a4?logo=kotlin&amp;logoColor=white" alt="Kotlin">
  <img src="https://img.shields.io/badge/Jetpack%20Compose-4d669a?logo=jetpackcompose&amp;logoColor=white" alt="Jetpack Compose">
  <a href="https://github.com/xialia-cheng/zhiwen/releases"><img src="https://img.shields.io/github/downloads/xialia-cheng/zhiwen/total?label=%E4%B8%8B%E8%BD%BD%E9%87%8F&amp;color=4d669a" alt="GitHub 累计下载量"></a>
</p>

<p align="center">
  <a href="#下载与更新"><strong>下载 APK</strong></a> ·
  <a href="#功能与演示">功能与演示</a> ·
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

打开 [GitHub 最新正式版](https://github.com/xialia-cheng/zhiwen/releases/latest)，在 **Assets** 下载
`zhiwen-<版本>-foss-release.apk`。同页提供 SHA-256 校验文件和许可证。安装包适用于 Android 14 及以上的 arm64 设备。

更新时在浏览器下载安装包，再在 Android 安装页面确认。应用内可从 **更多 → 关于 → 应用更新** 打开 GitHub 下载页。配置了镜像地址的构建也会显示对应的浏览器入口。
[安装与迁移](#从-github-安装) · [使用反馈](https://github.com/xialia-cheng/zhiwen/discussions)

## 织问是什么

**流程**由多个步骤组成。它可以接收输入、调用模型和工具、按条件分流，再返回结果。
你可以在 Android 应用里搭建流程，也可以用独立的[浏览器编辑器](pipeline-editor.html)编辑。
一句话生成可使用当前启用的本地模型或已配置的云模型。生成后可预览并确认保存。
资料检索模板支持逐条确认后调用 SerpApi MCP，也可以仅生成检索计划。

织问通过 [LiteRT-LM](https://ai.google.dev/edge) 在手机上运行兼容模型。
你也可以配置云端模型或连接 **MCP（模型上下文协议）** 服务。使用这类服务的步骤会向对应服务发送所需数据。
默认情况下，敏感或破坏性工具调用会先展示待执行的操作，等你确认。 [隐私政策](PRIVACY.md)

## 适合谁用

织问适合希望把重复任务整理成流程的人。你可以从整理笔记开始，也可以把其他应用分享过来的文章交给自定义流程处理。
应用支持简体中文、英语、西班牙语和俄语。

## 已知限制

设备、模型和外部集成的限制见 [常见问题](docs/faq.md#known-limitations)。

## 功能与演示

下面的 **分享处理** 演示来自上游 Knotwork。把一篇文章分享到应用后，端侧模型会整理出结构化笔记，并在写入工作区前等待确认。

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/hero-share-handler-dark.gif">
    <img alt="上游 Knotwork 分享处理演示，端侧模型整理文章后生成笔记" src="docs/images/hero-share-handler.gif" width="300">
  </picture>
</p>

[观看上游 Knotwork 的演示视频](https://github.com/user-attachments/assets/2ea06de5-6832-4e0c-ad48-430f375d8b72)

## 功能亮点

- **端侧推理与云端模型**。LiteRT-LM 可在手机上用 CPU 或受支持的 GPU 运行兼容模型。云端可选 OpenAI、Anthropic、Google Gemini、DeepSeek、OpenRouter 和 Groq。1.1.0 新增 GLM（智谱）、Qwen 和 Kimi。也可连接自托管 Ollama 或 OpenAI 兼容服务，例如 vLLM、LM Studio 和 llama.cpp。**测试连接**可检查服务商或 MCP 服务，无需发送提示词。托管服务需要相应的账号凭据。
- **可视化流程编辑**。编辑器提供 14 种节点、节点搜索、自动排版和内联校验。[浏览器版](pipeline-editor.html)是可以在本地打开的独立 HTML 文件。流程每次运行时会重新填充 `$DATE`、`$TOOLS`、`$MEMORY_SUMMARY` 等变量。提示词支持以 Markdown 导入和导出，流程节点和工具权限由流程本身管理。
- **工具与审批**。内置工具可以查询维基百科、操作应用工作区的文件、安排任务或向你允许的地址发送 HTTP 请求。连接 MCP 服务可以扩充工具，**技能**可以把指令与允许使用的工具组合起来。敏感或破坏性调用默认等待确认，审批卡同时展示你的请求和拟执行的操作。工具白名单在执行时生效。
- **系统入口与触发器**。通过系统分享、桌面快捷方式或快捷设置磁贴运行已绑定的流程。触发器可以在指定时间、设备充电或网络状态变化时启动绑定的流程，通过通知报告结果。
- **外部自动化**。你可以让 Tasker、MacroDroid 或 `adb` 脚本请求运行一个指定流程。此入口默认关闭，需经同意才能启用。对其他流程的请求会被拒绝，所有请求及结果都可在日志中查看和导出。
- **1.1.0 的文档读取与网页搜索**。内置 `read_file` 可离线提取已导入的 Word、Excel 和 PowerPoint 文件（`.docx`、`.xlsx`、`.pptx`）中的文字。可选的 SerpApi 搜索需要配置 MCP 连接，发送查询前会等待确认，返回结果包含来源链接。 [文档工具](docs/mcp-documents-and-media.md) · [SerpApi 示例](docs/examples/serpapi-web-search.md)
- **本地数据与附件**。数据库由 SQLCipher 加密，API 密钥通过 AES-GCM 和 Android Keystore 保护。使用统计和导出在设备端处理。兼容的端侧模型可以读取聊天图片，语音输入在手机上转写。FOSS 安装包省去 Firebase Crashlytics 依赖。
- **流程校验和运行边界**。结构化步骤会检查模型输出，并要求修正不合格式的结果。云端调用可重试暂时性故障。符合恢复条件的中断流程可通过 **恢复** 从已保存的检查点接续。无人值守时，整个运行树共用步骤和 Token 预算，达到上限时会显示原因。
- **可复核的运行记录**。每次运行记录种子、采样参数、版本和模型文件的 SHA-256。控制台支持使用记录的提示词验证端侧推理、以同一随机种子再跑一次，或把运行轨迹导出为 JSON。验证时不重新执行工具。逐字节比较适用于同一设备上的 CPU 推理，GPU 还需保持相同上下文窗口。 [运行验证说明](docs/user-guide.md#the-run-header-seed-verify-run-again-export)
- **长期记忆**。从对话提取事实，也可以手动保存。流程可按语义检索记忆。记忆管理提供搜索、来源查看、压缩及 JSON 导入导出。语义检索的语言限制见 [常见问题](docs/faq.md#known-limitations)。
- **聊天导入、导出和归档**。单个聊天可导出为 JSON，通过分享面板发送或保存到选定的文件夹，也可以导入成一个新的聊天。归档后可在独立页面阅读、导出或恢复。
- **加密备份与恢复**。聊天、记忆、流程、运行历史、触发器、设置和工作区文件可以保存在同一份密码保护的备份里。API 密钥可选择是否纳入。恢复后可以按需重新下载模型文件。 [备份格式](docs/backup-format.md)
- **设置说明**。影响使用的设置项在 **ⓘ** 中提供简短解释，用户指南的设置参考表也使用同一套说明。
- **内置帮助**。从 **更多 → 帮助** 进入用户指南、常见问题、流程配方、故障排查和外部自动化说明。常见问题和故障排查可离线阅读，其余文档在浏览器中打开。
- **语言与字体**。界面、内置流程和应用内帮助支持简体中文、英语、西班牙语和俄语。可在 **设置 → 关于 → 语言** 中选择，或跟随系统。界面默认使用系统字体，在 **设置 → 外观 → 界面字体 → 原版字体** 可切回 Inter 和 JetBrains Mono。

各项功能的操作步骤见 [用户指南](docs/user-guide.md)。

## 截图

以下截图实拍自 Android 16 模拟器上的织问简体中文界面。浏览器会按浅色或深色偏好显示对应截图。
[截图所用源码](https://github.com/xialia-cheng/zhiwen/commit/7688b22234bda5a3c954b794dcd3980af3ab60c4)

<table>
  <tr>
    <td align="center">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/images/zh-readme/pipeline-editor-dark.png">
        <img alt="本机问答流程的输入、本地模型和回复节点" src="docs/images/zh-readme/pipeline-editor-light.png" width="270">
      </picture>
      <br><sub><b>流程编辑器</b> · 本机问答示例展示输入、本地模型和回复节点</sub>
    </td>
    <td align="center">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/images/zh-readme/pipeline-library-dark.png">
        <img alt="织问简体中文界面的流程库" src="docs/images/zh-readme/pipeline-library-light.png" width="270">
      </picture>
      <br><sub><b>流程库</b> · 查看已保存的流程和默认流程</sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/images/zh-readme/tools-dark.png">
        <img alt="织问简体中文界面的工具页" src="docs/images/zh-readme/tools-light.png" width="270">
      </picture>
      <br><sub><b>工具</b> · 查看内置工具和 MCP 服务入口</sub>
    </td>
    <td align="center">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/images/zh-readme/settings-dark.png">
        <img alt="织问简体中文界面的设置页" src="docs/images/zh-readme/settings-light.png" width="270">
      </picture>
      <br><sub><b>设置</b> · 搜索设置、查看常用选项和分类</sub>
    </td>
  </tr>
</table>

## 系统要求

- 正式 APK 适用于 **Android 14 或更新版本**（API 34+）的 arm64 设备。Android 16 为外部自动化入口提供更严格的 Intent 匹配。调用其他应用发布的 AppFunctions 需要系统特权权限。
- 运行本地模型时，建议为大语言模型留出约 **2 GB 可用内存**。具体需求取决于模型。
- 可选 **GPU 加速**。仅使用 CPU 也可以推理，速度取决于设备和模型。当前 LiteRT-LM 构建使用 CPU 或 GPU 后端。
- 将 Wi-Fi 触发器限定到某个网络名称时，Android 会要求位置权限。网络名称在本地处理。
- 从源码构建需要 **JDK 21 和 Android SDK**。Android Studio 自带的 JBR 可用于构建。 [开发环境配置](CONTRIBUTING.md#dev-setup)

## 安装

### 从 GitHub 安装

织问的安装包通过 [GitHub Releases](https://github.com/xialia-cheng/zhiwen/releases) 分发。
历史预览 `zh-latest` 使用包名 `app.knotwork.android`。正式版请下载发布页中的 FOSS APK。

当前织问的正式包名是 `me.lcfuns.zhiwen`，调试包名是 `me.lcfuns.zhiwen.debug`。它们都可以与原版 Knotwork 并存。
迁移聊天、流程和设置时，先从旧应用导出加密备份，再到织问恢复。核对数据后再决定是否移除旧应用。 [备份与恢复](docs/user-guide.md#backup--restore)

织问的发布流程为 GitHub 打包 `foss` APK。`full` 变体用于开发，可以选择启用 Firebase Crashlytics。 [构建与签名说明](docs/release.md#signing-identities-by-channel)

### 源码构建

[![Check](https://github.com/xialia-cheng/zhiwen/actions/workflows/check.yml/badge.svg)](https://github.com/xialia-cheng/zhiwen/actions/workflows/check.yml)
[![Instrumented](https://github.com/xialia-cheng/zhiwen/actions/workflows/instrumented.yml/badge.svg?branch=main)](https://github.com/xialia-cheng/zhiwen/actions/workflows/instrumented.yml)

```bash
git clone https://github.com/xialia-cheng/zhiwen.git
cd zhiwen
./gradlew :app:assembleFossDebug
adb install app/build/outputs/apk/foss/debug/app-foss-debug.apk
```

### 首次使用

启动织问后，可以从引导中选择一个使用场景。应用会配置对应流程，并引导你下载兼容的本地模型。
也可以跳过引导，稍后从 **模型** 页面下载或导入 LiteRT-LM 模型。模型加载后就可以开始聊天。 [首次使用与常见问题](docs/faq.md)

## 技术栈

| 层 | 使用的技术 |
| --- | --- |
| 语言 | Kotlin |
| 界面 | Jetpack Compose + Material Design 3 |
| 设计系统 | 织问的界面使用 `:catalog` 模块和 `KnotworkTheme` |
| 字体 | 默认使用 Android 系统字体，可选 Inter 和 JetBrains Mono（SIL OFL 1.1） |
| 大语言模型引擎 | LiteRT-LM |
| 工具调用 | Jetpack AppFunctions |
| MCP 与云端模型 | Koog 提供 MCP 传输和云端客户端 |
| 应用架构 | Clean Architecture + MVVM |
| 依赖注入 | Hilt |
| 异步处理 | Coroutines / Flow |
| 序列化 | kotlinx.serialization，用于校验结构化输出 |
| 网络 | OkHttp + Ktor（由 Koog 使用） |
| 图像加载 | Coil 3，用于附件缩略图和查看器 |
| 本地存储 | Room + DataStore |
| 备份归档 | Argon2id（Bouncy Castle，MIT）+ AES-256-GCM。 [备份格式](docs/backup-format.md) |
| 崩溃报告 | `full` 变体可选 Firebase Crashlytics。`foss` 变体省去此依赖 |
| 分发 | 通过 GitHub Releases 分发织问 FOSS APK |
| 测试 | JUnit、MockK 和 CI 中的模拟器仪器测试 |
| 架构测试 | `check` 使用 Konsist 守卫模块边界 |

## 隐私与联网

织问本身无需注册或登录。端侧模型在设备上完成推理。各功能的联网范围和开关见 [隐私政策](PRIVACY.md#3-what-can-leave-your-device)。

- **哪些功能会联网**。云端模型、云端记忆嵌入、任务委派、MCP 服务、允许的 HTTP 请求、模型下载和可选崩溃报告可能联网。默认启用的维基百科查询可能发送模型生成的搜索词。可在 **工具** 中关闭，或用 **阻止本地模型联网** 限制调用。1.1.0 的可选 SerpApi 流程会在发送查询前等待确认。 [联网范围](PRIVACY.md#3-what-can-leave-your-device)
- **使用统计保存在本地**。应用在设备上计算和保存使用统计，统计导出需要你手动操作。构建检查也会核对统计代码的网络依赖。
- **崩溃报告由用户选择**。在 `full` 变体中，匿名报告默认关闭。启用后可包含堆栈、设备型号、Android 和应用版本，以及活动流程和模型的标识。消息内容、提示词、记忆和 API 密钥留在设备上。`foss` 变体省去崩溃报告依赖。
- **敏感数据加密存放**。聊天、长期记忆和运行轨迹保存在 SQLCipher 加密数据库中。API 密钥、Hugging Face 令牌和 MCP 凭据由 Android Keystore 管理的密钥通过 AES-GCM 加密。
- **模型下载校验**。Hugging Face 提供文件 SHA-256 时，织问会比对下载文件的摘要。摘要不一致时会丢弃文件，来源没有提供摘要时则标记为「未验证」。
- **审批工具操作**。敏感和破坏性调用默认等待确认，后台触发的流程也遵循该机制。破坏性操作始终需要确认。

设备上的访问范围和网络核验方式见 [安全策略](SECURITY.md#what-the-agent-can-reach-and-how-to-check)。完整的数据处理说明和功能细节分别见 [隐私政策](PRIVACY.md)和[用户指南](docs/user-guide.md)。

## 项目文档

应用内可从 **更多 → 帮助** 查看常见问题和故障排查，两份文档都支持离线阅读。下方链接打开仓库里的技术文档。

- [架构概览](docs/architecture.md)
- [用户指南](docs/user-guide.md)
- [流程配方](docs/cookbook.md)。查看节点行为、配置和可导入样例。
- [文档、演示文稿与音视频工作流](docs/mcp-documents-and-media.md)。说明内置离线 Office 读取与自托管 MCP 方案。
- [常见问题与已知限制](docs/faq.md)
- [故障排查](docs/troubleshooting.md)
- [外部自动化约定](docs/external-automation.md)。适用于 Tasker、MacroDroid 和 `adb` 调用。
- [扩展织问](docs/extending.md)。涵盖节点、工具、服务商和提示词变量。
- [代码风格](docs/code-style.md)
- [测试策略与覆盖范围](docs/testing.md)
- [API 与集成约定](docs/api-conventions.md)
- [发行与打包工程](docs/release.md)
- [架构决策记录](docs/decisions/README.md)
- [项目路线图](docs/roadmap.md)
- [贡献指南](CONTRIBUTING.md)
- [行为准则](CODE_OF_CONDUCT.md)
- [隐私政策](PRIVACY.md)
- [安全策略与威胁模型](SECURITY.md)
- [更新日志](CHANGELOG.md)

## 版本与兼容性

`main` 分支的源码版本为 **1.1.8**，页首徽章显示的是源码版本。已公开的最新签名 FOSS APK 以 [GitHub 最新正式版](https://github.com/xialia-cheng/zhiwen/releases/latest) 为准。

- **保留流程原件**。导出文件带有 `schemaVersion: 1` 或 `bundleVersion: 1`。导入时会提示版本差异及无法读取的字段。今后的破坏性格式变更将使用新版本号并提供导入迁移。
- **升级与备份**。数据库升级使用显式迁移来保留聊天记录、记忆、流程和运行轨迹。降级到使用旧版数据库格式的构建时，应用会重建空数据库。降级前请先导出加密备份。

本页介绍 `main` 分支。安装包所包含的功能以对应版本的发布说明为准。 [版本历史](CHANGELOG.md)

## 开源许可证

织问按 **Apache License 2.0** 开源。欢迎通过 [GitHub Discussions](https://github.com/xialia-cheng/zhiwen/discussions) 交流使用体验。 [许可证全文](LICENSE) · [版权与第三方声明](NOTICE)
