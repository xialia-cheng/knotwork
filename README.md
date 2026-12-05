<p align="center">
  <img src="brand/review/launcher-rounded.png" width="144" height="144" alt="Zhiwen app icon">
</p>

<h1 align="center">织问 · Zhiwen</h1>

<p align="center"><strong>English</strong> · <a href="README.zh-CN.md">简体中文</a></p>

<p align="center">
  An open-source Android app for local AI chat and visual workflows.<br>
  Connect models, tools, and decisions into pipelines you can inspect and reuse.
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-4d669a" alt="Apache 2.0 license"></a>
  <a href="#release-and-compatibility"><img src="https://img.shields.io/badge/version-1.1.9-4d669a.svg?label=Source" alt="Source version 1.1.9"></a>
  <a href="#requirements"><img src="https://img.shields.io/badge/Android-14%2B-38765e?logo=android&amp;logoColor=white" alt="Android 14 or newer"></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Kotlin-7652a4?logo=kotlin&amp;logoColor=white" alt="Kotlin">
  <img src="https://img.shields.io/badge/Jetpack%20Compose-4d669a?logo=jetpackcompose&amp;logoColor=white" alt="Jetpack Compose">
  <a href="https://github.com/xialia-cheng/zhiwen/releases"><img src="https://img.shields.io/github/downloads/xialia-cheng/zhiwen/total?label=Downloads&amp;color=4d669a" alt="GitHub release downloads"></a>
</p>

<p align="center">
  <a href="#downloads-and-updates"><strong>Download APK</strong></a> ·
  <a href="#see-it-work">Features &amp; demo</a> ·
  <a href="#privacy">Privacy &amp; networking</a> ·
  <a href="#build-from-source">Build from source</a>
</p>

<p align="center">
  <strong>Upstream credits</strong><br>
  Zhiwen is an independent fork of <a href="https://github.com/alexeyw/knotwork">Knotwork</a>.
  Thanks to <a href="https://github.com/alexeyw">Aleksei Volodin</a> and the contributors.
  <a href="NOTICE">Notices</a>
</p>

---

## Downloads and updates

Open the [latest stable release](https://github.com/xialia-cheng/zhiwen/releases/latest) and download the signed
`zhiwen-<version>-foss-release.apk` under **Assets**. The release also has the
SHA-256 checksum and license files. The APK requires Android 14 or newer on arm64.

Download updates in a browser and confirm installation in Android. In the app,
open **More → About → Software updates** for the GitHub download page. A build with a
configured mirror offers a second browser link.
[Installation and migration](#from-a-release-build) · [Discussions](https://github.com/xialia-cheng/zhiwen/discussions)

## What it is

A **pipeline** is a workflow made of steps that receive input, run a model or a
tool, make routing decisions, and return a result. Build pipelines in the Android
app or edit them in the standalone [browser editor](pipeline-editor.html).
Use a sentence to draft a pipeline with your active on-device model or a
configured cloud model, then review and confirm it before saving. Research
templates can use SerpApi MCP with approval for each query, or produce a search
plan without running a search.

Run a compatible model on your device with [LiteRT-LM](https://ai.google.dev/edge).
You can also configure a cloud model or connect a Model Context Protocol (MCP)
server. Steps that use those services can send data to them. By default, Zhiwen
shows you sensitive or destructive tool calls and waits for your approval
before running them.
[Privacy policy](PRIVACY.md)

## Who it's for

Zhiwen is for people who want to turn repeatable tasks into workflows, from
organizing notes to processing articles shared from other apps. The app supports
Simplified Chinese, English, Spanish, and Russian.

## Known limitations

See [Known limitations in the FAQ](docs/faq.md#known-limitations) for device,
model, and integration constraints.

## See it work

The **Share Handler** demo from upstream Knotwork turns a shared article into
a structured note with an on-device model, then asks before saving it to the
workspace.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/hero-share-handler-dark.gif">
    <img alt="Share Handler demo from upstream Knotwork that creates a note on the device" src="docs/images/hero-share-handler.gif" width="300">
  </picture>
</p>

[Watch the upstream Knotwork demo video](https://github.com/user-attachments/assets/2ea06de5-6832-4e0c-ad48-430f375d8b72)

## Highlights

- **Local and cloud models.** LiteRT-LM runs compatible models on the device
  using CPU or supported GPUs. Optional cloud providers include OpenAI,
  Anthropic, Google Gemini, DeepSeek, OpenRouter, and Groq. Version 1.1.0 adds
  GLM (Zhipu), Qwen, and Kimi. You can also use a self-hosted Ollama or
  OpenAI-compatible endpoint, such as vLLM, LM Studio, or llama.cpp. **Test
  connection** checks model providers or MCP servers without sending a prompt. Hosted providers require the relevant account credentials.
- A pipeline editor with 14 node types, a searchable list for adding them,
  auto-layout and inline validation — in the app, and as a
  [browser editor](pipeline-editor.html) in one HTML file that opens from disk
  with no network. Prompt variables such as `$DATE`, `$TOOLS` or
  `$MEMORY_SUMMARY` are filled in fresh on every run. Prompts import and export
  as Markdown files; a prompt file brings wording only and cannot add tools or
  steps.
- Built-in tools, such as Wikipedia search, files in the app's own workspace,
  scheduling and HTTP requests to hosts you allow, and tools from Model Context
  Protocol (MCP) servers you connect, plus reusable **skills** (an instruction
  with a tool allowlist). By default a sensitive or destructive call stops for
  your confirmation, and the card shows what you asked next to what the agent
  wants to run. The allowlist is enforced where the tool runs.
- A share target, launcher shortcuts and a Quick Settings tile run the pipeline
  you choose. **Triggers** (time, charging, Wi-Fi, network) start a pipeline on
  their own and report back with a notification. None of these does anything
  until you bind a pipeline to it.
- Tasker, MacroDroid or a script over `adb` can ask the agent to run one
  pipeline you nominate. It is off by default and behind a consent dialog, and a
  request naming any other pipeline is refused. Every request, accepted or
  refused, lands in a journal you can export.
- **Documents and web search in 1.1.0.** The `read_file` tool extracts text
  offline from imported Word, Excel, and PowerPoint files (`.docx`, `.xlsx`,
  `.pptx`). The optional SerpApi workflow requires a configured MCP connection
  and approval before sending the query. Results include links to the sources.
  [Document tools](docs/mcp-documents-and-media.md) · [SerpApi example](docs/examples/serpapi-web-search.md)
- **Data and attachments.** The database is encrypted with SQLCipher. API keys
  are sealed with AES-GCM using Android Keystore. The app handles usage
  statistics and exports locally. Images can go to compatible on-device
  models, and voice input is transcribed on the device. The FOSS APK ships
  without Firebase Crashlytics.
- Structured steps check the model's output and ask it to fix a malformed
  answer, and cloud calls retry transient failures. For eligible interrupted
  runs, **Resume** continues from the saved checkpoint. Background runs stop
  at the shared step and token limits and report the reason.
- Every run records its seed, sampler, versions and the SHA-256 of each model
  file it used. From the console you can **verify** a finished run — its
  on-device calls are repeated from their recorded prompts and compared byte for
  byte, and tools never run again — **run it again with the same seed**, or
  **export its trace** as one JSON file. Promised on CPU, and on GPU at the same
  context window, on the same device; not on another phone, and nothing is
  signed.
- Long-term memory: facts extracted from conversations or saved by hand, found
  by meaning when a step reads memory, with a manager for search, provenance,
  compaction and JSON export and import. Memory search works in English — see
  [Known limitations](docs/faq.md#known-limitations).
- A chat exports as one JSON file, to the share sheet or saved straight to a
  folder you pick, and imports back as a new chat. Archiving a chat takes it out
  of the drawer without deleting it. It stays readable and exportable on its own
  screen until you restore it.
- **Back up and restore** what you made — chats, memory, pipelines, run history,
  triggers, settings and files — as one file locked with a password you choose,
  saved wherever you pick; restore it on this phone or a new one. API keys go in
  only if you tick the box; model files stay out, and the restored app offers to
  download them again. The [format](docs/backup-format.md) is public.
- Settings with a number, a borrowed term or a side effect explain themselves in
  one sentence behind the **ⓘ** next to the label. The reference table in the
  user guide is generated from the same strings.
- **More → Help** lists the user guide, FAQ, cookbook, troubleshooting page and
  automation contract. The FAQ and the troubleshooting page ship inside the app
  and read offline; the rest open in a browser at the tag of the version you
  installed. The build fails if a link points at a heading that no longer
  exists.
- **Language and fonts.** The interface, bundled pipelines, and in-app help
  support Simplified Chinese, English, Spanish, and Russian. Choose the
  language under **Settings → About → Language** or follow Android. The
  interface uses system fonts by default. Choose **Settings → Appearance →
  Interface font → Original fonts** to use Inter and JetBrains Mono.

The full feature tour lives in the [user guide](docs/user-guide.md).

## Screenshots

These Zhiwen screenshots show the Simplified Chinese interface on an Android 16
emulator. Your browser selects the light or dark images.
[Source used for the screenshots](https://github.com/xialia-cheng/zhiwen/commit/7688b22234bda5a3c954b794dcd3980af3ab60c4)

<table>
  <tr>
    <td align="center">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/images/zh-readme/pipeline-editor-dark.png">
        <img alt="On-device Q&A pipeline with input, local model, and reply nodes" src="docs/images/zh-readme/pipeline-editor-light.png" width="270">
      </picture>
      <br><sub><b>Pipeline editor</b> · Input, local model, and reply nodes</sub>
    </td>
    <td align="center">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/images/zh-readme/pipeline-library-dark.png">
        <img alt="Zhiwen pipeline library in Simplified Chinese" src="docs/images/zh-readme/pipeline-library-light.png" width="270">
      </picture>
      <br><sub><b>Pipeline library</b> · Saved pipelines and the default pipeline</sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/images/zh-readme/tools-dark.png">
        <img alt="Zhiwen Tools screen in Simplified Chinese" src="docs/images/zh-readme/tools-light.png" width="270">
      </picture>
      <br><sub><b>Tools</b> · Built-in tools and MCP servers</sub>
    </td>
    <td align="center">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/images/zh-readme/settings-dark.png">
        <img alt="Zhiwen Settings screen in Simplified Chinese" src="docs/images/zh-readme/settings-light.png" width="270">
      </picture>
      <br><sub><b>Settings</b> · Search, common options, and categories</sub>
    </td>
  </tr>
</table>

## Requirements

- **Android 14 or newer** (API 34+) on arm64 for the signed APK. Android 16
  adds stricter intent matching to the external automation entry point. Calling
  AppFunctions published by other apps requires an Android privileged permission.
- Allow roughly **2 GB of free RAM** for a small local model. Actual memory
  use varies by model and context window. CPU inference is available, and
  supported devices can use GPU acceleration.
- Android requests location permission when a Wi-Fi trigger is scoped to a
  network name. The name stays on the device.
- Building from source requires **JDK 21** and the Android SDK.
  [Development setup](CONTRIBUTING.md#dev-setup)

## Install

### From a release build

Install the signed FOSS APK from [GitHub Releases](https://github.com/xialia-cheng/zhiwen/releases)
on an Android 14 or newer arm64 device. The historical `zh-latest` preview
used the package ID `app.knotwork.android`.

Current Zhiwen builds use `me.lcfuns.zhiwen` for release and
`me.lcfuns.zhiwen.debug` for debug. Both can coexist with upstream Knotwork.
To move chats, pipelines, and settings, export an encrypted backup from the
old app and restore it in Zhiwen. Verify the restored data before removing the
old installation. [Backup and restore](docs/user-guide.md#backup--restore)

Zhiwen's release workflow packages the `foss` APK for GitHub. The `full`
flavour remains available for development and includes opt-in Firebase
Crashlytics. [Build and signing details](docs/release.md#signing-identities-by-channel)

### Build from source

[![Check](https://github.com/xialia-cheng/zhiwen/actions/workflows/check.yml/badge.svg)](https://github.com/xialia-cheng/zhiwen/actions/workflows/check.yml)
[![Instrumented](https://github.com/xialia-cheng/zhiwen/actions/workflows/instrumented.yml/badge.svg?branch=main)](https://github.com/xialia-cheng/zhiwen/actions/workflows/instrumented.yml)

```bash
git clone https://github.com/xialia-cheng/zhiwen.git
cd zhiwen
./gradlew :app:assembleFossDebug
adb install app/build/outputs/apk/foss/debug/app-foss-debug.apk
```

### First run

Choose a scenario to set up its pipeline and follow the prompts to download a
compatible model. You can also skip setup and use **Models** later to download
or import a LiteRT-LM model. Once the model loads, try a chat.
[First-run help and FAQ](docs/faq.md)

## Tech stack

| Layer            | Technology                                              |
|------------------|---------------------------------------------------------|
| Language         | Kotlin                                                  |
| UI               | Jetpack Compose + Material Design 3                     |
| Design system    | Zhiwen / `KnotworkTheme` (in-tree `:catalog` library)   |
| Fonts            | Android system fonts by default. Optional Inter + JetBrains Mono (SIL OFL 1.1) |
| LLM engine       | LiteRT-LM (Google Edge AI / ex-TensorFlow Lite)         |
| Tool calling     | AppFunctions Jetpack                                    |
| MCP & cloud LLM  | Koog (MCP transport + cloud-LLM client only)            |
| Architecture     | Clean Architecture + MVVM                               |
| DI               | Hilt                                                    |
| Async            | Coroutines / Flow                                       |
| Serialization    | kotlinx.serialization (structured-output validation)    |
| Network          | OkHttp + Ktor (via Koog)                                |
| Image loading    | Coil 3 (attachment thumbnails / viewer)                 |
| Local storage    | Room + DataStore                                        |
| Backup archive   | Argon2id (Bouncy Castle, MIT) + AES-256-GCM; [format](docs/backup-format.md) |
| Crash reporting  | Firebase Crashlytics (`full` flavour) / none (`foss`)   |
| Distribution     | GitHub Releases for Zhiwen FOSS APKs                    |
| Testing          | JUnit + MockK; instrumented suite on an emulator matrix in CI |
| Architecture tests | Konsist (Clean-Architecture layer guard, in `check`)  |

## Privacy

Zhiwen requires no account. Local inference runs on the device. Tools and
optional services have their own network behavior.

- **Network access.** Cloud models and embeddings, task delegation, MCP,
  allowed HTTP destinations, model downloads, and optional crash reporting
  can make network requests. The built-in Wikipedia lookup is enabled by
  default and can send a model-generated search term. Turn it off in **Tools**
  or use **Block network from local model** to restrict its use. The optional
  SerpApi workflow in 1.1.0 asks for approval before sending the query.
  [What can leave the device](PRIVACY.md#3-what-can-leave-your-device)
- **Usage statistics are local-only.** The in-app statistics are computed and
  stored on the device and are never transmitted; a build-time architecture
  guard fails the build if any network dependency reaches that code. Exporting
  them is a manual action you take.
- **Crash reporting is opt-in and off by default.** In the `full` flavour you
  can enable anonymous crash reports (stack traces, device model, Android and
  app version, the active pipeline and model identifiers). Message content,
  prompts, memory, and API keys are never included. The `foss` flavour has no
  crash-reporting dependency at all and hides the setting.
- **Sensitive data is encrypted at rest.** The local database — chats, long-term
  memory, run traces — is SQLCipher-encrypted, and API keys, the Hugging Face
  token, and MCP credentials are sealed with AES-GCM under a dedicated Android
  Keystore key.
- **Downloaded models are checked.** When Hugging Face names a model file's
  SHA-256 in its answer to the download, the file must match it or it is
  deleted. A file with no hash named — from another host, for instance — is
  installed but marked *Not verified*.
- **The agent asks before it acts.** By default, destructive and sensitive tool
  calls stop at a confirmation, including when a pipeline runs in the background
  from a trigger. A destructive call asks under every setting.

What the agent can reach on the phone, and how to check its traffic yourself,
is in [SECURITY.md](SECURITY.md#what-the-agent-can-reach-and-how-to-check).

The policy in full — what is stored on the device, every path that can send
data off it, and how to switch each one off — is [PRIVACY.md](PRIVACY.md). The
threat model behind it, including what is explicitly *out* of scope, is in
[SECURITY.md](SECURITY.md); the per-feature behaviour is in the
[user guide](docs/user-guide.md).

## Documentation

The FAQ and the troubleshooting guide also ship **inside the app** and read with
no network: open **More → Help**. The other documents are listed there too and
open in a browser.

- Architecture overview — [docs/architecture.md](docs/architecture.md).
- User guide — [docs/user-guide.md](docs/user-guide.md).
- Pipeline cookbook — what every node type does, which of its settings
  actually change a run, and importable recipes —
  [docs/cookbook.md](docs/cookbook.md).
- Document, presentation & media workflows — offline OOXML reading and
  self-hosted MCP recipes —
  [docs/mcp-documents-and-media.md](docs/mcp-documents-and-media.md).
- Frequently asked questions, and the standing list of what the app
  deliberately does not do — [docs/faq.md](docs/faq.md).
- Troubleshooting — [docs/troubleshooting.md](docs/troubleshooting.md).
- External-automation contract (calling the agent from Tasker, MacroDroid or
  `adb`) — [docs/external-automation.md](docs/external-automation.md).
- Extending the agent (new node types, tools, providers, prompt
  variables) — [docs/extending.md](docs/extending.md).
- Code style — [docs/code-style.md](docs/code-style.md).
- Testing strategy and coverage — [docs/testing.md](docs/testing.md).
- API & integration conventions — [docs/api-conventions.md](docs/api-conventions.md).
- Release-build playbook (R8, signing, AAB, APK size) — [docs/release.md](docs/release.md).
- Decisions that constrain contributions — [docs/decisions/](docs/decisions/README.md).
- Roadmap — [docs/roadmap.md](docs/roadmap.md).
- Contributing guide — [CONTRIBUTING.md](CONTRIBUTING.md).
- Code of Conduct — [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md).
- Privacy policy — [PRIVACY.md](PRIVACY.md).
- Security policy and threat model — [SECURITY.md](SECURITY.md).
- Release notes and version history — [CHANGELOG.md](CHANGELOG.md).

## Release and compatibility

The source on `main` is currently at **version 1.1.9**. The source badge tracks
this version. For the latest published signed FOSS APK, use
[GitHub Releases](https://github.com/xialia-cheng/zhiwen/releases/latest).

- **Pipeline files.** Keep the original JSON. Exports use `schemaVersion: 1`
  or `bundleVersion: 1`. Imports warn about version mismatches and identify
  settings they could not read. Future breaking changes to the stable
  pipeline format will use a new schema version and an import migration.
- **Local data.** Room migrations preserve local data on in-place upgrades.
  Before moving from a preview or Debug package, use encrypted backup and
  restore. Export a backup before downgrading because older builds may
  recreate the database.

This README describes `main`. Check the notes on the release you download to
confirm which features are in that APK. [Version history](CHANGELOG.md)

## License

Released under the Apache License 2.0. See [LICENSE](LICENSE) for the full
text.
