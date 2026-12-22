<div align="center">

# KotHarness

**掌驭 · 装在口袋里的 Android 本机 Agent Harness**

[![License: MIT](https://img.shields.io/badge/License-MIT-4f46e5.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3ddc84.svg)](#下载安装)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2.20-7f52ff.svg)](https://kotlinlang.org)
[![Engine](https://img.shields.io/badge/Engine-Kotlin%20native%20loop-4f46e5.svg)](docs/agent-design.md)
[![LLM transport](https://img.shields.io/badge/LLM%20transport-Koog%201.4.0%20client-orange.svg)](https://github.com/JetBrains/koog)
[![Release](https://img.shields.io/github/v/release/qzyqmzn/kot-harness-mobile?color=4f46e5)](https://github.com/qzyqmzn/kot-harness-mobile/releases/latest)

[下载 Release](https://github.com/qzyqmzn/kot-harness-mobile/releases/latest) · [设计文档](docs/agent-design.md) · [更新日志](CHANGELOG.md)

</div>

**KotHarness** 是一个 Android-only 的原生 Agent Harness：用 Kotlin 自研 Agent 循环与 Harness 层（工具编排、上下文压缩、权限、持久化、恢复、子代理等），在手机本机内置一套 Ubuntu 24.04（PRoot）Linux 环境，让 Agent 真正能在手机上读文件、写文档、跑 Python、装 Linux 工具、查网页并长期干活。

> 不是远程客户端，也不是套壳网页：模型循环、工具执行、上下文与权限全部在本机运行；模型请求只发给你自己配置的 Provider（默认支持 **DeepSeek 官方 API**）。

<p align="center">
  <img src="docs/assets/01-home.png" width="320" alt="KotHarness 主界面：DeepSeek 官方 / deepseek-flash、推理强度与圆角输入栏">
</p>

---

## 界面预览

<table>
  <tr>
    <td align="center" width="33%"><img src="docs/assets/02-drawer.png" width="230" alt="会话与工作区抽屉"><br><sub>会话与工作区抽屉：置顶、未读、搜索、筛选</sub></td>
    <td align="center" width="33%"><img src="docs/assets/03-settings.png" width="230" alt="设置：模型与供应商"><br><sub>设置 · 默认 DeepSeek 官方 / deepseek-flash</sub></td>
    <td align="center" width="33%"><img src="docs/assets/06-model-picker.png" width="230" alt="模型选择弹层"><br><sub>模型选择：上下文、视觉与推理能力一目了然</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/assets/10-slash-commands.png" width="230" alt="/ 命令面板"><br><sub><code>/</code> 命令面板：模型、Plan、压缩、权限、导出、技能</sub></td>
    <td align="center"><img src="docs/assets/07-chat-process.png" width="230" alt="对话与过程卡"><br><sub>对话、附件与折叠过程卡（工具 / 思考 / 耗时）</sub></td>
    <td align="center"><img src="docs/assets/08-chat-steps.png" width="230" alt="展开的过程步骤"><br><sub>展开每轮过程：思考、工具调用与输出、token 用量</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/assets/09-usage-dialog.png" width="230" alt="上下文与用量"><br><sub>上下文估算、压缩阈值与本会话累计用量</sub></td>
    <td align="center"><img src="docs/assets/04-settings-more.png" width="230" alt="设置：提示词、记忆与 Agent 预设"><br><sub>系统提示词、长期记忆、Agent 预设</sub></td>
    <td align="center"><img src="docs/assets/05-settings-permissions.png" width="230" alt="设置：权限规则与外观"><br><sub>权限规则（始终允许）、主题色与字号</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/assets/11-workspace.png" width="230" alt="工作区文件"><br><sub>工作区文件：预览、用其他应用打开、分享</sub></td>
    <td align="center"><img src="docs/assets/12-detail-trace.png" width="230" alt="对话详情：轨迹"><br><sub>对话详情 · 轨迹：消息、工具调用与回合</sub></td>
    <td align="center"><img src="docs/assets/13-detail-context.png" width="230" alt="对话详情：上下文"><br><sub>对话详情 · 上下文占用与累计 tokens</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/assets/14-terminal.png" width="230" alt="多标签终端"><br><sub>终端：Ubuntu 24.04，多标签共享 /workspace</sub></td>
    <td align="center"><img src="docs/assets/15-jobs.png" width="230" alt="后台任务"><br><sub>后台任务：查看 Agent 启动的长任务</sub></td>
    <td align="center"><img src="docs/assets/16-automation.png" width="230" alt="自动化任务"><br><sub>自动化任务：按间隔定时运行提示词</sub></td>
  </tr>
</table>

---

## 核心特性

### Agent 内核（Kotlin 自研实现）
- **流式输出**：每一步显式流式请求模型，文字实时出现；思考过程（reasoning）、耗时与输入/输出 token 实时显示在过程卡。
- **插话 / 排队**：运行中点发送 = 插话（下一步模型即看到）；长按发送可选「插话 / 排队 / 停止当前并立即发送」；排队消息可撤回或改为插话。
- **并行工具执行**：同一步的多个 tool call 并行执行；达到最大步数（默认 100）最后一轮禁用工具强制回答。
- **自动压缩（compaction）**：ceiling 公式（`window − max(15%, 16k if ≥32k)`）、保留 15k token 原文、7 段结构化摘要模板、缺标题 NUDGE 重试、`SHRINK_STEPS` 重试、`<conversation-checkpoint>` 注入；支持 `/compress` 手动压缩。
- **后台预摘要（precompute）**：接近压缩阈值时在后台预先总结旧轮次，下次真正需要压缩时直接换入。
- **溢出 / 媒体超限恢复**：上下文超限自动压缩/裁剪后重试；图片/附件数量超限自动移除较早媒体后重试。
- **模型重试**：瞬态网络/429/5xx 指数退避，流式重试自动重置输出；永久错误不重试。
- **扩展工具**：`question` 提问卡、`subagent` 子代理（独立子会话、可查看/继续）、`skill` 工作区技能（`SKILL.md`）、`websearch`、`patch`（unified diff）、`job_start/job_list/job_output/job_kill` 后台任务。
- **每步持久化**：每轮 turn 的思考、tool call、tool result 逐条落库（`session_steps` + `turn_id`），支撑分叉、截断、中断恢复。

### Harness 权限与安全
- **`action + resource` 通配规则**（`*`、`?`、`**/`），分层求值：默认规则 → 会话/预设（每次询问 / 完全权限 / 只读 Plan）→ 受管危险命令 deny → 已保存规则 fallback；多资源按 `deny > ask > allow`。
- 审批卡：**拒绝 / 始终允许 / 允许**；`read *.env` 等敏感文件也会询问；危险命令（`rm -rf /`、`mkfs`、`reboot`、`dd of=/dev/`）无法被任何预设或保存规则放行。
- 凭据遮挡：消息里的 API Key / Token / 密码默认只显示前 8 位，点眼睛查看原文。
- 所有文件工具限制在工作区根目录内，`..` 越界直接拒绝。

### 本机 Linux 与文档解析
- 内置 **Ubuntu 24.04 base rootfs + PRoot**（无需 Root / Termux），工作区挂载为 `/workspace`。
- **Python 3.12**、`linux_bash` 在 Ubuntu 内运行；首次使用 `run_python`/文档解析时自动 `apt-get install python3 python3-pip` 并 `pip install python-docx openpyxl pypdf xlrd`（约 1 分钟，之后持久化在 rootfs）。
- 附件/工作区文档自动解析：PDF（按页）、Word `.docx`、Excel `.xlsx/.xls`（公式求值、多 sheet、行号）、PPT `.pptx`、EPUB、ODT/ODS/ODP、RTF、SQLite 数据库、HTML（去标签）、任意文本/代码/数据（UTF-8 / UTF-16 / GBK / Big5 等，txt、md、sql、csv、json、xml、日志…）。
- 图片走视觉输入；未知二进制存到工作区 `uploads/`，由 Agent 使用 `run_python` / `linux_bash`（可 apt/pip 装任意工具）继续解析。

### 模型 Provider
- **Agent 引擎为 Kotlin 原生自研**：`PhoneAgent.runText` 直接编排流式 LLM 调用、并行工具执行、上下文压缩与恢复；**不使用 Koog 的 `AIAgent` 循环**。Koog 1.4.0 仅作为 OpenAI 兼容 HTTP 客户端、流式帧、消息与工具 schema 的传输层依赖。
- **DeepSeek 官方 API**（默认）：`https://api.deepseek.com`，内置 `deepseek-flash`（1M 上下文 / 384K 输出 / 视觉 / 思考模式）、`deepseek-v4-pro` 及旧兼容名；支持推理强度（Auto / Off / Low / High / Max）。
- 内置多个 OpenAI 兼容 Provider（Groq、Cerebras、Together、Moonshot、Z.AI 等），支持 `/models` 拉取与 `models.json` 自定义；API Key 仅保存在 `EncryptedSharedPreferences`，保存/读取/测试连接时自动去除所有空白（含中间换行）、引号与误带的 `Bearer` 前缀；401/403/429/模型不存在/网络错误会转成中文提示并自动脱敏 Key；未选择模型时设置页与发送前都会明确提示。

### 手机端产品能力
- 实时过程卡：附件解析、思考 reasoning、工具参数/输出/耗时/失败一屏可见；结束后折叠为「过程 · N 步」可展开查看，支持「翻译思考」。
- 消息操作：复制 / 引用追问 / 分享 / 重新生成 / 编辑并重发 / 从消息分叉 / 图片保存到相册；助手消息下方显示工具次数、耗时、token 用量。
- 底部输入栏按参考设计：单张圆角卡片，`+` 附件、`Provider / model ⌄`、推理强度 `High ⌄`、圆角方形向上箭头发送键；运行中显示停止键。
- `/` 命令面板：`/new` `/plan` `/model` `/compress` `/permissions` `/export` `/file` `/help` + 工作区技能；`@` 引用工作区文件与对话；Build/Plan 切换整合在 `/plan`。
- 顶栏上下文用量圆环 + 用量弹窗；待办条、长期目标条常驻输入框上方；附件支持相册多选、拍照、文件。
- 会话管理：抽屉搜索（标题 + 消息内容）、全部/未读/待确认/归档筛选、置顶、归档、自建文件夹、多选批量移动/归档/删除。
- 对话详情页：轨迹 / 文件 / 进度 / 上下文 / 子代理。
- 工作区文件：预览、**用其他应用打开**、分享、存到下载；图片全屏预览并可保存到相册；本轮交付/改动文件卡片。
- 多标签**终端**、**后台任务**、**自动化任务**（按间隔运行提示词、历史记录、立即运行；App 存活时每 30 秒检查，进程退出后由 WorkManager 后台调度）。
- 系统集成：其他 App 分享文本/图片/文件进来 → 新对话；桌面快捷方式「新对话」；快速设置磁贴；完成/出错/等待确认/等待回答通知（点击直达会话，锁屏隐藏内容）。
- 导出与备份：`/export` 会话日志 ZIP、数据备份 ZIP（SQLite + 工作区 + 图片附件）与**一键恢复**（校验归档、路径与 SQLite 完整性后再覆盖，自动重新加载）；复制诊断信息；4 套主题色、4 档字号。
- **Agent 预设与酒馆 JSON 导入**：设置页「Agent 预设」支持新建/编辑/删除、设为新对话默认、应用到当前对话；可导入 SillyTavern Chat Completion 预设 JSON（`prompts` + `prompt_order` 中启用且非 marker 的 prompt 合并为系统提示，`temperature` / `top_p` / `frequency_penalty` / `presence_penalty` / `max_tokens` 作为生成参数），`{{char}}` 等酒馆宏按原文保留并提示；不导入角色卡、世界书、示例对话等运行时 marker，也不内置任何破限或越狱模板。
- 数据全部落本机 SQLite（`agent.db`，v6）：工作区、会话、消息、步骤 parts、用量、待办、权限规则、Agent 预设（含导入的采样参数 JSON）、自动化任务、长期记忆。

---

## 下载安装

从 [GitHub Releases](https://github.com/qzyqmzn/kot-harness-mobile/releases/latest) 下载最新 APK：

| 文件 | 适用设备 |
| --- | --- |
| `KotHarness-vX.Y.Z-arm64.apk` | 绝大多数现代 Android 手机（arm64-v8a） |
| `KotHarness-vX.Y.Z-x64.apk` | x86_64 模拟器 / 设备 |
| `SHA256SUMS.txt` | 校验和 |

- 系统要求：Android 8.0+（API 26），建议预留 ≥ 1 GB 空间（Ubuntu rootfs + pip 包）。
- 安装 APK 后首次打开无需额外下载运行环境；首次使用 `run_python`/文档解析时会在 Ubuntu 内自动安装 Python 与文档库。

> 默认 Release 使用 Android debug 签名（或由构建者配置的签名密钥），适合侧载；正式分发请按 [docs/RELEASE.md](docs/RELEASE.md) 配置你自己的 keystore。

## 快速开始

1. 打开 **设置 → 模型与供应商**：
   - Provider 选 **DeepSeek 官方**，模型选 `deepseek-flash` 或 `deepseek-v4-pro`（会自动填上下文 1,000,000）；
   - 填入你的 DeepSeek 官方 API Key（`sk-...`），点「保存设置」；
   - 可点「测试连接 / 拉取模型」验证。
   - 也支持 Groq、Cerebras 等 OpenAI 兼容服务，或手动填模型 id。
2. 回聊天页直接提问，例如：
   - 「帮我写一份关于光合作用的实验报告，保存为 `lab_report.docx`」
   - 「上传的这份 PDF/Excel 里有什么？整理成表格存成 xlsx」
   - 「用 Python 分析工作区里的 csv 并画图」
   - 「在 Ubuntu 里安装 poppler-utils 把这份扫描 PDF 转成图片」
3. 写文件、执行命令等敏感操作会弹出审批卡（拒绝 / 始终允许 / 允许）；`/permissions` 可切换当前对话权限预设。

## 从源码构建

环境：JDK 17、Android SDK（compileSdk 35，build-tools 35.0.0）、Python 3 及 `python-docx openpyxl pypdf xlrd`（`:core:test` 的文档解析集成测试会调用本机 Python）、网络可访问 Maven Central / Google Maven（首次构建会下载依赖）。

```bash
python3 -m pip install python-docx openpyxl pypdf xlrd   # 仅跑核心单测需要

# 单元测试
./gradlew :core:test

# Debug APK（日常开发/模拟器）
./gradlew :android:assembleArm64Debug     # → android/build/outputs/apk/arm64/debug/
./gradlew :android:assembleX64Debug      # → android/build/outputs/apk/x64/debug/

# Release APK（默认 debug 签名；配置签名见 docs/RELEASE.md）
./gradlew :android:assembleArm64Release
./gradlew :android:assembleX64Release
```

Windows 可用 `gradlew.bat`。Gradle 8.14.3 wrapper 已随仓库提交。

可选版本环境变量：`VERSION_NAME=1.0.0`、`VERSION_CODE=1`。

## 发版流程

仓库已配置 GitHub Actions（`.github/workflows/release.yml`）：

1. 更新 `CHANGELOG.md` / 版本号；
2. 打标签并推送：`git tag v1.0.0 && git push origin v1.0.0`；
3. Action 会运行 `:core:test`、构建 arm64 + x64 Release APK、重命名为 `KotHarness-v1.0.0-arm64.apk` / `-x64.apk`、生成 `SHA256SUMS.txt`，并自动创建 GitHub Release 上传。

详细签名与手动发版步骤见 [docs/RELEASE.md](docs/RELEASE.md)。

## 项目结构

```
core/                      纯 Kotlin/JVM Agent 内核（可单测）
  agent/prompt/            Prompt 组装、Compaction、HistoryWindow、ErrorRecovery、Skills、RetryPolicy
  agent/tools/             工具定义：文件 read/write/edit/patch/glob/grep、bash/linux_bash/run_python、
                           docx/xlsx/pdf、webfetch/websearch、question/subagent/skill/job、PermissionPolicy/Approvals、ToolOutput
  agent/media/             魔数嗅探、Uploads、DocumentText
  agent/providers/         ProviderSpec、BuiltinModels（含 DeepSeek 官方）、PiCompatClient、ProviderRegistry
android/                   Android App（Compose + Material3）
  src/main/kotlin/agent/android/
    AgentViewModel.kt      会话/消息/附件解析/流式/插话排队/子代理/自动化/终端/导出/备份
    PhoneAgent.kt          Agent 循环（流式、并行工具、压缩、溢出/媒体恢复、摘要）
    Trace.kt               过程步骤（思考/工具/附件/外部恢复注记）编码与持久化
    Trace UI + 设置/工作区/终端/任务/详情等页面（ui/）
    MainActivity.kt        分享进来、通知/快捷方式深链、快速设置磁贴
    LinuxRuntime.kt        Ubuntu PRoot 启动与 /workspace 绑定
    UbuntuPython.kt        Ubuntu Python bootstrap 与脚本执行
    data/                  SQLite（AgentDatabase v5）、AgentRepository、SettingsStore
  src/arm64|src/x64/       各 ABI 的 Ubuntu rootfs 资源
docs/agent-design.md       详细架构与设计记录（各轮迭代）
docs/RELEASE.md            发版与签名说明
```

更多架构与内核设计（Agent 循环、压缩、权限、工具输出、提示词等）见 [docs/agent-design.md](docs/agent-design.md)。

## 隐私与安全

- API Key 保存在 Android `EncryptedSharedPreferences`，不会写入日志、导出或聊天记录（聊天里可用 `SecretMask` 遮挡）。
- 模型请求只发送给你配置的 Provider；使用 `webfetch` / `websearch` 时会访问对应网页。
- 所有会话、数据、附件、Ubuntu 环境都在本机；`/export` 与备份 ZIP 只有你主动分享/保存时才会离开设备。
- `run_python`、`bash`、`linux_bash` 等可执行真实命令，请只安装可信版本并保管好 API Key 与签名密钥。

## 当前范围与限制

- 仅 Android；不做远程主机/SSH、手机操控/无障碍、语音、桌宠、插件市场、内置自更新。
- 自动化任务由 WorkManager 后台调度（App 进程被杀/重启后仍会触发）；系统深度省电、厂商后台限制或强行停止应用可能让它延迟或暂停，不保证精确准点。
- 扫描件/图片型 PDF 需要 Agent 在 Ubuntu 中安装 `poppler-utils`/OCR 工具处理；Office 旧格式 `.doc/.ppt` 等由 Agent 用 Linux 工具转换。
- 暂无 iOS / 鸿蒙版本。

## 许可与致谢

- 本项目代码以 [MIT License](LICENSE) 开源。
- Agent 循环、上下文压缩、权限规则、工具输出限制、提示词与附件识别等均为独立 Kotlin 实现。
- 第三方依赖与内置 Ubuntu rootfs/PRoot 的许可说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- DeepSeek、Ubuntu、Android、Koog 等名称是其各自所有者的商标；KotHarness 与上述项目/公司没有关联，也未获其背书。
