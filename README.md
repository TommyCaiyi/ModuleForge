# 愿望魔方 · ModuleForge

[English overview](#english-overview) · [工作流](#工作流) · [功能](#功能) · [快速开始](#快速开始) · [安全与隐私](#安全与隐私)

用一句话许愿，让大模型生成一个**单文件 HTML 小应用**，在 Android 本地 WebView 里直接运行；不满意可以继续改需求或直接改源码，也能把模块导出成 JSON 带走。

本项目为「需求即服务」的落地实践，Requirement as a Service，简称 RaaS。需求出现，服务围绕需求即时产生。服务不是提前写死的功能集合，而是为了这一次需求，临时组织出来的能力。
一句话理解：需求是起点。服务按需产生，也随需改变。软件不再先于需求存在，而是因需求而出现。

> 当前版本：`1.3.3`（versionCode 72）· Android 8.0+（minSdk 26）· 个人项目，未上架应用商店，请从Release中下载APK安装包。

## English overview

ModuleForge is an Android-native shell (Kotlin + Jetpack Compose) that turns a plain-language wish into a self-contained HTML/JS module and runs it locally in a sandboxed WebView.

This project is a practical implementation of "Requirement as a Service", abbreviated as RaaS. When a requirement emerges, a service is generated instantly around it. A service is not a predefined set of fixed features, but a dynamically assembled capability built for that specific requirement.
In short: the requirement is the starting point. Services are created on demand and evolve as requirements change. Software no longer exists ahead of requirements; it comes into being because of them.

The host calls an OpenAI-compatible LLM (DashScope by default) to stream a single-file HTML app, stores it in the app's private storage, and serves it through `WebViewAssetLoader` under a secure `https://appassets.androidplatform.net` origin. A semantic matcher first checks whether an existing module already satisfies the wish, so repeated wishes do not generate duplicates. The injected `window.native` bridge exposes key-value storage, LLM calls, file saving, clipboard and toast to the page, while API keys never leave the native side. Everything runs on-device; there is no telemetry.

## 工作流

```
许愿（可附参考图）
   │
   ├─ 语义匹配现有模块 ── 命中 → 直接打开该模块（愿望文本可复制到剪贴板）
   │
   └─ 未命中 → 流式生成单文件 HTML → 写入 App 私有目录 → WebView 本地运行
                                                      │
                                    改需求 / 改源码 / 查看日志 / 刷新
                                                      │
                                            导出单模块或整库 JSON
```

1. 首页输入愿望，最多附 4 张参考图；
2. 先让模型判断现有模块能否满足（可勾选「跳过匹配，直接生成」）；
3. 未命中则流式生成一个自包含的 HTML 文件，生成过程可取消；
4. 模块在 WebView 中离线运行，网络只放行 https 子资源；
5. 通过运行页菜单改需求、编辑源码、看日志、刷新，或导出分享。

## 功能

**生成与匹配**

- 自然语言许愿生成单文件模块，流式输出、可取消、失败给出可读原因；
- 生成前做语义匹配：命中现成模块就提示打开，不重复生成；未命中自动落到生成流程；
- 参考图：最多 4 张图片（JPG / PNG / WebP / GIF），本地压缩后随请求发送，支持多模态模型；
- 改需求：把旧源码与新增要求一起交给模型做最小必要修改，而不是重写整个模块。

**模块内能力（由宿主注入）**

- 键值存储：`window.native.getItem / setItem / removeItem / clear / keys`，按模块 id 隔离；
- 模块内 AI：`window.native.ai(opts)`，Base URL、模型、API Key 全部留在原生侧，支持流式增量与取消；
- 文件保存：`window.native.saveFile(opts)` 与 `<a download>` / `blob:` / `data:` 下载，走系统 SAF；
- 剪贴板：`window.native.clipboard.readText()` / `writeText(text)`，读取仅限 App 前台；
- 相机、麦克风：标准 `getUserMedia`，由原生权限回调授权；
- 定位：标准 `navigator.geolocation`；
- 语音合成：注入 `speechSynthesis` 映射到系统 TTS；
- 音视频：`<audio>` / `<video>` 自动播放、音频焦点与全屏视频；
- 提示：`window.native.toast(message)`。

**模块管理**

- 列表搜索（按名称与说明实时过滤）、拖动排序、改名与图标；
- 按最后使用时间分组清理（90 天以上 / 30–90 天 / 7–30 天 / 从未使用 / 使用记录未知），支持批量删除；
- 源码编辑：直接查看与修改模块 HTML；
- 导入导出：单模块与整库 JSON（含元数据与完整源码），也支持单个 `.html` 导入，导入失败会回滚。

**首页推荐**

- 「猜你想做」根据愿望历史与当前时段给出 1–3 条建议；
- 自动更新按落盘的 `lastAttemptAt` 做 10 分钟节流：不足 10 分钟直接复用上次成功的推荐（进程重启也能从磁盘恢复），满 10 分钟才请求；手动「换一批」不受限制。

## 技术栈

| 类别 | 选型 |
| --- | --- |
| 语言 / UI | Kotlin 1.9.24、Jetpack Compose（BOM 2024.06.00）、Material 3 |
| 构建 | Gradle 8.7（wrapper）、Android Gradle Plugin 8.5.2、JDK 17 |
| 网络 | OkHttp 4.12（SSE 逐行读取） |
| WebView | androidx.webkit `WebViewAssetLoader`、自定义 `WebViewClient` / `WebChromeClient` |
| 存储 | App 私有目录 + 原子 JSON 文件、`EncryptedSharedPreferences` |
| 测试 | JUnit 4、Robolectric 4.12.2、MockWebServer、Compose UI Test |

## 架构

```mermaid
flowchart TB
    subgraph UI["Compose / Activity"]
        Home[首页·许愿]
        List[模块列表 / 清理]
        Setting[设置]
        Bare[BareModuleActivity 裸页运行]
        Run[Compose 运行页（回退）]
    end

    VM[AppViewModel<br/>StateFlow 单一状态源]

    subgraph LLM["llm"]
        Gen[ModuleGenerator<br/>提示词 / 流式 / 解析]
        Chat[ChatClient<br/>模块内对话]
        Search[DashScopeSearch / WebSearch]
    end

    subgraph DATA["data"]
        Repo[ModuleRepository<br/>索引 + 原子写]
        Bundle[ModuleBundle<br/>JSON 导入导出]
        SettingsStore[SettingsStore<br/>API Key 加密]
    end

    subgraph WEB["web"]
        Host[ModuleWebHost<br/>设置 / 注入 / 网络策略]
        Shell[BridgeShell<br/>window.native]
        AI[AiHost / ClipboardBridge / Tts / Media]
    end

    Home --> VM
    List --> VM
    Setting --> VM
    VM --> Gen
    VM --> Repo
    VM --> Bundle
    VM --> SettingsStore
    Bare --> Host
    Run --> Host
    Host --> Shell
    Host --> AI
    AI --> Chat
    Gen --> Search
    Gen --> Repo
```

依赖方向：`ui → llm / data / web`，`web → llm / data`，`llm → data`，`data` 不反向依赖上层。
运行页有两条链路（独立 Activity 的裸 WebView 与 Compose 回退页），设置、脚本注入、网络策略统一由 `ModuleWebHost` 提供，行为一致。

## 快速开始

### 环境要求

- JDK 17
- Android SDK Platform 34、Build-Tools 34.0.0、Platform-Tools
- Gradle 8.7（用仓库自带的 `./gradlew` 即可）

### 本地配置

在仓库根目录创建 `local.properties`（已在 `.gitignore` 中，不会入库）：

```properties
sdk.dir=/path/to/Android/Sdk
```

只跑 debug 构建时只需要 `sdk.dir`。

### 构建与测试

```bash
./gradlew assembleDebug      # debug APK
./gradlew testDebugUnitTest  # 单元测试 + Robolectric UI 测试
```

debug 包会带 `.debug` 后缀，可与正式包共存。

## Release 签名

签名参数从 `local.properties` 读取（优先），也可用环境变量：

```properties
signing.storeFile=/absolute/path/to/your-keystore.jks
signing.storePassword=your-store-password
signing.keyAlias=your-key-alias
signing.keyPassword=your-key-password
```

| 环境变量 | 对应字段 |
| --- | --- |
| `MF_SIGNING_STORE_FILE` | `signing.storeFile` |
| `MF_SIGNING_STORE_PASSWORD` | `signing.storePassword` |
| `MF_SIGNING_KEY_ALIAS` | `signing.keyAlias` |
| `MF_SIGNING_KEY_PASSWORD` | `signing.keyPassword` |

```bash
./gradlew assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

缺少任意一项签名配置时，`assembleRelease` 会直接失败并提示，不会产出「看起来像发布版」的未签名包。**不要把 keystore、`local.properties` 或任何口令提交到仓库**——它们都已被 `.gitignore` 排除。

验证签名与对齐：

```bash
apksigner verify --print-certs app-release.apk
zipalign -c -v 4 app-release.apk
```

## 项目结构

```text
ModuleForge/
├── app/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/com/moduleforge/app/
│       │   │   ├── MainActivity.kt
│       │   │   ├── data/    索引与源码落盘、导入导出、设置、愿望历史
│       │   │   ├── llm/     生成、SSE 解析、搜索、图片压缩
│       │   │   ├── web/     WebView 沙箱、window.native 桥、权限与保存
│       │   │   └── ui/      Compose 页面、运行 Activity、ViewModel
│       │   └── res/
│       └── test/            单元测试与 Robolectric UI 测试（含 acceptance/）
├── gradle/wrapper/
├── build.gradle.kts
├── settings.gradle.kts
├── gradle.properties
├── local.properties.example
├── LICENSE
└── README.md
```

## 模型配置

在 App「设置」页填写：

- **Base URL**：OpenAI 兼容的 `/chat/completions` 服务地址，默认 `https://dashscope.aliyuncs.com/compatible-mode/v1`；
- **模型**：默认 `qwen-plus`，可换成任意兼容模型（多模态需支持 `image_url`）；
- **API Key**：只保存在本机，App 不内置任何 Key。

「保存并测试」会先测文本连通，再发一张小图测试多模态，便于区分网络、鉴权与模型能力问题。

**联网搜索**：生成请求会带 DashScope 的搜索参数；服务端不支持时按「强制搜索 → 普通搜索 → 关闭搜索」逐级降级，不会因此中断生成。

**Key 的存储**：优先写入 `EncryptedSharedPreferences`；设备密钥库不可用时不会明文落盘，只在本次进程内存中保存，并在设置页提示重启后需重新填写。

## 模块内 API

模块运行时会注入 `window.native`（页面脚本执行前就绪）：

| API | 说明 |
| --- | --- |
| `getItem(key)` / `setItem(key, value)` / `removeItem(key)` / `clear()` / `keys()` | 按模块隔离的键值存储 |
| `moduleId` | 当前模块 id |
| `toast(message)` | 原生 Toast |
| `ai(opts)` | 调用大模型，返回 Promise，支持流式增量与取消；Key 不出原生侧 |
| `saveFile(opts)` | 保存文本 / base64 / dataURL / blob 到用户选择的位置（大文件自动分片） |
| `clipboard.readText()` / `writeText(text)` | 系统剪贴板；读取仅限 App 前台，失败会 reject 并给出原因 |

模块也可以直接使用标准 Web API：`speechSynthesis`、`getUserMedia`、`navigator.geolocation`、`<audio>` / `<video>` 等，由宿主完成权限与能力适配。

## 安全与隐私

- **模块就是任意 HTML/JS**：页面与宿主注入的桥处于同一 JS 环境，`window.native` 可以被模块调用。请只运行自己生成或可信来源的模块；
- **远程子资源**：仅放行 https 子资源（CDN 脚本、样式、字体、图片），http / file / content 一律阻断，页面导航点击也会被拦截；但被引入的远程脚本与页面同源，同样可以调用 `window.native`；
- **API Key**：始终留在原生侧，页面与远程脚本读不到；加密存储在设备安全存储中，不可用时只存内存；
- **剪贴板**：读取只在 App 前台执行，后台调用直接失败并返回原因；
- **无遥测**：应用不收集、不上报任何使用数据；所有模块与配置都保存在本机；
- **导入即不可信代码**：从 JSON / HTML 导入的模块会按不可信代码对待，导入前请确认来源。

## 已知限制

- 仅支持 Android（minSdk 26），没有 iOS / 桌面端；
- 不同系统与 WebView 版本对 ES 模块、WebGL、媒体自动播放的支持存在差异，旧 WebView 上部分模块可能无法运行；
- 生成质量取决于模型能力与提示词，复杂交互仍可能需要手动改源码；
- 没有 instrumentation 测试与真机自动化：WebView 真实渲染、文件选择器、SAF 保存对话框需要人工验证；
- 进程被系统回收后会恢复到原页面并保留草稿，但正在进行的生成请求会中断；
- 个别 ROM 的密钥库不可用时，API Key 只在本次运行内有效。

## 贡献

- 通过 Issue 反馈问题（附 Android 版本、WebView 版本、复现步骤与日志）或直接提交 PR；
- 提交前请先跑 `./gradlew testDebugUnitTest`，保持现有测试全绿；
- 不要提交任何密钥、keystore、`local.properties` 或真实 API Key；
- 代码风格与现有实现保持一致，改动尽量聚焦单一问题。

## License

本项目使用 [MIT License](LICENSE)，版权归 Copyright (c) 2026 Tommy 所有。

第三方依赖（AndroidX / Jetpack Compose、OkHttp、Robolectric、MockWebServer 等）保留各自的许可证，使用与分发时请一并遵守。详见：THIRD_PARTY_NOTICES.md

## 致谢

- AndroidX、Jetpack Compose 与 `androidx.webkit` 提供了界面与 WebView 基础设施；
- OkHttp 承担流式网络请求；
- Robolectric 与 MockWebServer 让 WebView / 网络相关逻辑可以在 JVM 上测试；
- 感谢 DashScope 及所有兼容 OpenAI 接口的模型服务，让单文件模块的生成与运行成为可能。
