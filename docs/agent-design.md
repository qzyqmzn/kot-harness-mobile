# KotHarness 架构与设计记录

> 目标：Android-only 的本机 Agent Harness — Kotlin 原生自研 Agent 循环；Koog 1.4.0 仅作为 LLM 客户端 / 流式帧 / 消息与工具 schema 传输层，不使用其 `AIAgent`。不做远程主机 / SSH、语音、桌宠、插件市场与内置自更新。

KotHarness 把「模型循环、工具执行、上下文管理、权限审批、会话持久化、本机 Linux 环境」全部放在手机进程内完成，模型请求只发给用户自己配置的 Provider（默认 **DeepSeek 官方 API**）。

## 1. 模块结构与分层

```
core/                      纯 Kotlin/JVM Agent 内核（可独立单测）
  agent/prompt/            Prompt 组装、Compaction、HistoryWindow、ErrorRecovery、Skills、RetryPolicy、Instructions
  agent/tools/             文件/Shell/Python/Office/PDF/网页/提问/子代理/后台任务工具，权限引擎与输出限制
  agent/media/             魔数嗅探、附件路由与 DocumentText 提取入口
  agent/providers/         ProviderSpec、BuiltinModels、PiCompatClient、ProviderRegistry
android/                   Android App（Jetpack Compose + Material 3）
  AgentViewModel.kt        会话/消息/附件/流式/插话排队/子代理/自动化/终端/导出/备份
  PhoneAgent.kt            自研 Agent 循环：流式、并行工具、压缩、溢出/媒体恢复、摘要
  Trace.kt                 过程步骤 TraceStep / TraceEvent / TraceCodec
  LinuxRuntime.kt          Ubuntu 24.04 PRoot 启动与 /workspace 绑定
  UbuntuPython.kt          Ubuntu Python bootstrap 与脚本执行
  data/                    SQLite（AgentDatabase v5）、AgentRepository、SettingsStore
  ui/                      ChatScreen、SettingsScreen、WorkspaceScreen、TerminalScreen 等
```

## 2. Agent 主循环（`PhoneAgent.runText`）

每一步 = 一次流式 LLM 调用 + 并行工具执行 + 结果回填，直到模型给出最终回答或达到最大步数：

1. 组装系统提示词（基础 Harness 规范 + 工具动态提示 + 技能清单 + 长期记忆/目标 + 工作区规范 `AGENTS.md`/`CLAUDE.md`）。
2. 历史轮次按 `summary` 生成 `<conversation-checkpoint>` 合成 user 消息，插在系统提示与最近消息之间；附件以富 `Message.User`（文本 / 图片 / 文件 part）进入同一循环。
3. 调用 `executor.executeStreaming(prompt, model, descriptors)` 收集 `StreamFrame`：`TextDelta` / `ReasoningDelta` 实时进入 UI，完成帧经 `requireEndFrame()` 校验后 `toMessageResponse()` 得到 Assistant 消息。
4. 若 Assistant 含工具调用，用 `GenericAgentEnvironment + KotlinxSerializer` 执行真实工具；同一步多个工具用 `async/awaitAll` 并行，结果以 `Message.User(parts=[Tool.Result])` 回填并进入下一步。
5. 达到 `maxIterations`（默认 100，可配 1..200）的最后一轮隐藏工具，强制模型回答。
6. 流式失败由 `RetryPolicy` 做瞬态网络 / 429 / 5xx 退避（2s/4s/8s/10s），每次重试前重置流式缓冲；401/403/400/内容过滤等永久错误不重试。

### 插话 / 排队 / 停止
- 运行中直接点发送 = **插话（steer）**：进入 `steerBuffer`，`pollSteer()` 在下一步 LLM 调用前作为 user 消息注入；若模型正在输出最终回答，回答结束后再补一步处理插话。
- 长按发送可选 **插话 / 排队 / 停止当前并立即发送**；排队消息在本轮结束后自动发送，Composer 显示排队条，可撤回或改为插话；带附件消息只能排队。

### 上下文压缩（`Compaction` + `HistoryWindow`）
- 触发阈值 ceiling = `window − max(floor(window × 15%), 16000 if window ≥ 32k)`；保留最近约 15,000 tokens 原文（小窗口按 ceiling 的 25% 缩小）。
- 较早轮次交给同一模型生成 7 段结构化摘要；摘要缺少模板标题时发送一次 `NUDGE` 重试；请求失败按 `SHRINK_STEPS = 0.85 / 0.7 / 0.5 / 0.35` 缩小转录预算重试；最终失败回退到确定性 `HistoryWindow.fit` 截断。
- 摘要结果以 `(summary, compacted_upto)` 落库 `sessions` 表，后续每轮只加载 `id > compacted_upto` 的消息并注入 checkpoint。
- 手动 `/compress` 立即压缩旧轮次；**后台预摘要（precompute）**：当已用 token 进入 `ceiling − min(60000, ceiling/4) ≤ used < ceiling` 且历史 ≥ 3 条时，在回合结束后后台协程预先生成 checkpoint；下次真正触顶时若预摘要仍有效直接换入，避免阻塞当前回合。

### 溢出 / 媒体超限恢复（`ErrorRecovery`）
- 错误分类：`CONTEXT_OVERFLOW`（context length / prompt too long / 413 等）、`MEDIA_LIMIT`（too many images / image or PDF limit / file too large 等）。
- 上下文溢出：最多 3 次。把循环消息展平成 turns，按 `SHRINK_STEPS` 递减保留量并生成 checkpoint，重建 `System + checkpoint + 最近 turns` 重试；若摘要请求自身溢出则退回只保留最近 tail 文本。
- 媒体超限：最多 3 次。把较早含非文本 part 的 User 消息替换为「纯文本 + `[较早的图片/附件已因模型媒体限制移除]`」，首次保留最新一条媒体消息，第二次起全部移除后重试。

## 3. 工具系统

### 文件与命令行
- `read`：带行号读取，每页最多 2000 行 / 50KB，单行超 2000 字截断；NUL / 媒体魔数二进制直接拒绝并提示使用专用工具。`offset` 为 1-based。
- `write`：整文件写入（自动建父目录）。`edit`：精确替换，要求唯一匹配，支持 `replaceAll`。`patch`：unified diff，多文件多 hunk 校验后原子写入。
- `glob` / `grep` / `list_directory`：模式查找、内容搜索、目录列出。
- `bash`：Android 本机 toybox shell；`linux_bash`：Ubuntu shell；`run_python`：Ubuntu Python 3.12。三者统一超时、停止时杀进程，stdout 边跑边读避免管道缓冲死锁。
- 所有文件工具经 `Workspace.resolve()` 限制在工作区根目录内，`..` 越界拒绝。

### 文档解析（全部交给 Ubuntu Python）
- App 不内嵌 Python/POI：`ToolOutput` 之外，所有文档脚本通过 `PySupport.runPyWithArgs` 把参数写成 `.agent-tmp/args_*.json`，由 Ubuntu `python3` 执行。
- 附件策略（选文件时只读字节，**点发送后**才在回合开始时解析）：
  - 图片（扩展名/魔数）→ 视觉 part + `files/attachments/` 副本；
  - PDF / `%PDF-` → `pypdf` 按页提取；扫描件 / 空文本层 → 提示用 Ubuntu 装 poppler/OCR；
  - OOXML（zip 条目嗅探 `word/document.xml` / `xl/workbook.xml` / `ppt/presentation.xml`，不看扩展名）→ python-docx / openpyxl（公式求值、多 sheet、1-based 行号）/ pptx 幻灯片 XML；`.xls` 走 xlrd；
  - EPUB（OPF spine）、ODT/ODS/ODP（`content.xml`）、RTF、SQLite（表结构 + 前 50 行）；
  - 文本/代码/数据：按内容而非扩展名解码，依次尝试 UTF-8 BOM / UTF-16 BOM / UTF-8 / GB18030 / Big5 / Shift-JIS / EUC-KR / CP1252，并过滤控制字符；HTML 去脚本/样式/标签；
  - 其余二进制存工作区 `uploads/`，返回 zip 列表与提示，由 Agent 继续用 Python/Linux 工具处理。

### 扩展工具
- `webfetch`（只读网页，HTML 转文本）、`websearch`（Bing RSS 搜索）、`question`（向用户展示选项/自由输入卡并等待回答）、`todowrite/todoread`（会话级待办）。
- `skill`：扫描工作区 `skills/`、`.agent/skills/` 等目录下的 `SKILL.md`，提示词列出技能清单，`/技能名` 可展开正文。
- `subagent`：创建 `parent_id` 子会话，独立上下文、禁止递归、最多 25 步，子会话可在详情页与抽屉查看/继续。
- `job_start / job_list / job_output / job_kill`：进程内后台任务注册表，输出可实时在「后台任务」页查看与停止。

### 工具输出限制（`ToolOutput`）
- 所有工具输出统一上限 2000 行 / 50KB；超限返回头部 + 尾部并提示完整输出已保存至 `.agent-tmp/tool-output/`（保留 7 天）；`read` 按页返回。

## 4. 权限与安全

### 分层通配规则（`Permissions.kt`、`Approvals`）
- 规则形式 `PermRule(action, resource, effect)`，`effect ∈ {allow, ask, deny}`；`action`/`resource` 支持 `*`（任意串）、`?`（单字符）、`**/`（可匹配零层目录）。同层后匹配者胜（findLast），多资源按 `deny > ask > allow` 求值。
- 求值分层：默认规则 → 会话/预设（`ask` 每次询问 / `auto` 完全权限 / `plan` 只读 Plan）→ 受管危险命令 deny → 已保存规则 fallback（仅当基础结果为 ASK 时生效，不能覆盖 allow/deny）。
- 默认读类工具 allow，写/执行类 ask；`read` 同样经过 `Approvals.check("read", path)`，`.env` 等敏感文件 ask；危险命令（`rm -rf /`、`mkfs`、`reboot`、`dd of=/dev/`）始终 deny，任何预设或保存规则都不能放行。
- 审批卡：拒绝 / 始终允许 / 允许。`始终允许` 写入 `permission_saved(action, resource='*', 'allow')`；设置页可按规则移除。
- 凭据遮挡 `SecretMask`：气泡内匹配 `oc_sk_` / `sk-` / `sk-ant-` / `ghp_` / `AIza` / `Bearer` / `api_key=` / 密码等，只显示前 8 位，点眼睛查看原文；API Key 保存在 `EncryptedSharedPreferences`，导出与日志不包含。

## 5. 本机 Ubuntu Linux 环境

- 每个 ABI 的 APK 打包对应架构的 Ubuntu 24.04 base rootfs（约 28 MB）与 PRoot 二进制（`libproot.so`、`libproot-loader.so`、`libtalloc.so`、`libandroid-shmem.so`）；`targetSdk = 28` 以允许应用数据目录内执行 PRoot。
- 首次使用解压 rootfs 到 `files/linux/rootfs`（纯 Kotlin `TarExtractor`，硬链接物化为拷贝以绕开 SELinux 限制 `link(2)`）；运行时写入 guest DNS，工作区绑定到 `/workspace`，`run_python` / 文档解析 / 终端共享同一环境。
- 首次 `run_python` 或文档解析时，在 guest 内自动 `apt-get install python3 python3-pip` 并 `pip install --break-system-packages python-docx openpyxl pypdf xlrd`，结果持久化在 rootfs。
- 终端页面支持多标签、离开页面命令继续运行；前台服务 `AgentRunService` 保持长任务运行并发送进度/完成通知。

## 6. 存储与恢复（SQLite `agent.db` v6）

- 表：`workspaces`、`sessions`（标题、时间、`summary`、`compacted_upto`、`mode`、`workspace_id`、`pinned`、`archived`、`folder_id`、`parent_id`、`unread`、`pending_kind`、`perm_mode`、`goal`、`goal_paused`、`preset`）、`messages`（`trace`、`attachments`、`turn_id`）、`todos`、`session_usage`、`session_steps`、`session_folders`、`agent_presets`（含 `sampling_json`，持久化导入预设的额外采样参数）、`scheduled_tasks`、`task_runs`、`permission_saved`、`kv`。
- 旧库自动迁移（v2 → v3 → v4 → v5 → v6）；旧 `permission_rules(tool)` 迁移为 `permission_saved(action=tool, resource='*', 'allow')`；v6 为 `agent_presets` 增加 `sampling_json`。
- **每步持久化**：每个 turn 生成 `turnId`，循环中把 `assistant`（text/reasoning/tokens JSON）、`tool_call`（callId/name/args）、`tool_result`（isError/output）、`note` 实时写入 `session_steps`；分叉会话时复制对应 steps，编辑重发/重新生成截断时同步删除。
- **中断恢复**：打开会话时检测 `unfinishedTurns`（有 user 消息和步骤但没有最终 assistant/error），补一条“上次任务在运行中被中断（已持久化 N 步）”提示。
- **过程轨迹**：`TraceStep(kind=think/tool/attach/note, name, callId, detail, status, result, durationMs, ts)` 编码为 JSON 列表存入 `messages.trace`；实时过程卡与历史折叠卡共用同一渲染。

## 7. 界面与交互

- **聊天页**：顶栏工作区/会话标题、Provider/模型/模式状态、上下文用量圆环、工作区文件入口、分享对话；消息列表含富 Markdown（代码块、标题、列表、行内代码、粗体、链接）、附件 chips/缩略图/全屏预览、实时/折叠过程卡、交付文件 chips、用量脚注（工具次数、耗时、输入/输出 tokens）。
- **消息操作**：复制 / 引用追问 / 分享 / 重新生成 / 编辑并重发 / 从这里分叉 / 图片保存到相册；凭据自动遮挡。
- **输入栏**：单张圆角卡片，上方多行输入，下方 `+` 附件、`Provider / model ⌄`、推理强度 `High ⌄`（Auto / Off / Low / High / Max，DeepSeek 官方映射到 `reasoning_effort` 与 `thinking: disabled`）、停止/发送键；长按发送弹出插话/排队/停止并发送。
- **`/` 命令面板**：`/new` `/plan` `/model` `/compress` `/permissions` `/export` `/file` `/help` + 工作区技能；`/plan` 切换 Build / Plan 只读模式，Plan 只注册只读工具并切换提示词。
- **`@` 引用**：工作区文件写入 `@path` 提示；会话引用取最近一条消息为引用块。
- **抽屉**：工作区 → 对话两级管理；搜索（标题 + 消息内容）、筛选全部/未读/待确认/归档、置顶、归档、自建文件夹、长按多选批量归档/移动/删除；工作区文件、后台任务、自动化任务、终端、设置入口。`produceState<List<StoredSession>>(initialValue = sessions, sessions, query)` 以会话列表为 key，归档/置顶/重命名/移动等操作后抽屉与计数即时刷新。会话行右侧「对话操作」与消息右侧「消息操作」共用 `DotsMenuButton`（48dp 触控区、32dp 圆形底、20dp 图标）；会话正文点击区与菜单按钮分离，行尾留 4dp 避开屏幕边缘手势。
- **对话详情页**：轨迹 / 文件 / 进度 / 上下文 / 子代理 五个标签。
- **工作区文件页**：预览文本、文档提取结果与图片；用其他应用打开（`ACTION_VIEW` + `FileProvider` + `ClipData`）、分享、保存到下载、删除。
- **其它**：附件支持相册多选、拍照、文件；图片缩略图与全屏查看，可保存到相册；导出会话 ZIP、数据备份 ZIP、复制诊断信息；4 套主题色、4 档字号；系统分享进来（文本/图片/文件）新建对话并预填；桌面快捷方式与快速设置磁贴；完成/出错/待确认/待回答通知（直达会话，锁屏隐藏内容）。
- **Agent 预设**：设置页可新建/编辑/删除、设为新对话默认、应用到当前对话（再次点击「取消应用」清除）；卡片独立一行放操作按钮，并显示「默认」「当前对话」标记；`defaultPreset` / `activePresetId` StateFlow 保证默认与当前对话状态即时刷新，删除预设会清理所有会话引用。支持导入 SillyTavern Chat Completion 预设 JSON（`SillyTavernPresetParser`）：按 `prompt_order`（全局 dummy 100000 优先，导出格式的直接 `prompt_order` 列表也支持）取启用且非 marker 的 prompt 内容合并为系统提示，`prompts` 条目缺失顺序时按数组顺序回退，根级 `system_prompt` 前置合并；`temperature`（兼容 `temp`）、`top_p`、`top_k`、`frequency_penalty`、`presence_penalty`、`openai_max_tokens`/`max_tokens`、`openai_max_context` 以数字或数字字符串读取。marker（charDescription/scenario/worldInfo/dialogueExamples/chatHistory 等）不导入；`{{char}}` 等酒馆宏按原文保留并提示；导入只创建普通 Agent 预设，不内置任何破限或越狱模板。编辑弹窗可调整温度、`top_p`、`max_tokens`。

## 8. 模型与 Provider

- 内置 **DeepSeek 官方 API**（`https://api.deepseek.com`，OpenAI 兼容 `/chat/completions`，`/models` 可刷新）：
  - `deepseek-flash`：1M 上下文 / 384K 最大输出 / 视觉 / 思考；
  - `deepseek-v4-pro`：1M 上下文 / 384K 最大输出 / 思考；
  - 兼容旧名 `deepseek-v4-flash`、`deepseek-v4-flash-vision-exp`。
- 推理强度：Auto（模型默认）/ Off / Low / High / Max；DeepSeek 官方发送 `reasoning_effort` 或 `thinking: {type: disabled}`，其他 OpenAI 兼容 Provider 忽略该设置。
- 预设采样参数：`ResolvedConfig.sampling` 携带 `top_p`、`frequency_penalty`、`presence_penalty`、`max_tokens`；`PhoneAgent` 把它们与 DeepSeek 推理参数合并进 `LLMParams`（`max_tokens` 走原生字段，其余经 `additionalProperties` 发送）。`top_k` 与上下文长度只保存展示，不写入请求体，避免 OpenAI 兼容端点因未知字段报错。
- 其他 OpenAI 兼容 Provider（Groq、Cerebras、Together、Moonshot、Z.AI 等）与 `models.json` 自定义模型行；`ProviderRegistry` 负责模型目录、客户端构造与 `/models` 刷新；API Key 仅保存在本机加密区，读写与测试连接时统一 `trim()`（去掉首尾空格、回车、换行等空白）。
- Android 端的 Provider 请求基于 Koog 的 `OpenAILLMClient` 传输层；Agent 循环、工具编排、压缩与恢复全部为自研 Kotlin 代码。

## 9. 自动化、后台任务与通知

- **后台任务**：`Jobs` 进程内注册表 + `job_*` 工具 + `JobsScreen`，可查看输出、停止、清除已结束任务。
- **自动化任务**：`AutomationScreen` 支持名称/提示词/间隔分钟/启停/立即运行/历史记录。`AgentViewModel` 在 App 进程存活时每 30 秒检查到期任务；同时 `AutomationScheduler` 为每个启用的任务按 `nextRun` 排一个 WorkManager 唯一任务（`AutomationWorker`）。进程被杀或重启后 WorkManager 仍会唤醒并运行：共享 `AutomationRunner` 自动新建会话（`perm_mode=auto`，危险命令仍由 managed deny 拦截）、调用 `PhoneAgent.runText`、写入 `task_runs`/下一轮 `next_run` 并重新调度下一个任务；同一任务用内存集合 + Mutex 去重防重入，且旧任务若已被进程内循环执行会按新 `nextRun` 顺延。App 启动时 `sync()` 对齐所有任务；删除/暂停会取消对应唯一任务。深度省电或强行停止应用可能延迟/暂停后台触发。
- **通知**：完成、出错、等待审批、等待回答四类，带 `EXTRA_OPEN_SESSION` 点击直达会话，锁屏隐藏敏感内容。

- **备份与恢复**：`exportBackup()` 先 `PRAGMA wal_checkpoint(FULL)`，再把 `agent.db`、`workspaces/`（排除 `.agent-tmp`）与 `attachments/` 打成 ZIP。`BackupRestore` 恢复时先解压到 cache 暂存区并校验：拒绝越界/绝对路径与非法归档条目、限制条目数与总大小（防 zip 炸弹）、检查 SQLite 文件头、必要表（workspaces/sessions/messages）、`user_version` 范围与 `PRAGMA quick_check`；全部通过后经确认关闭数据库与前台服务，替换数据库、工作区和附件目录，重启 `MainActivity`（清空任务栈）让 ViewModel 重新加载。恢复不覆盖 API Key、外观等 SharedPreferences。
- **模型与 Provider**：内置 DeepSeek 官方 API（`deepseek-flash` / `deepseek-v4-pro` 等）与多种 OpenAI 兼容服务；API Key 使用 `EncryptedSharedPreferences` 保存，保存/读取/测试连接/构造请求时通过 `ApiKeys.normalize` 去除全部空白（含粘贴带入的中间换行）、首尾引号与误带的 `Bearer` 前缀，并在 UI 显示「已自动清理」提示；模型 id / Provider 做 trim。`ApiKeys.friendlyError / chatError` 把 401/403/429/400/模型不存在/网络失败/非法 Header 映射为可操作的中文提示，错误文本经 `ApiKeys.redact` 脱敏，绝不回显 Key。未选择模型时：设置页模型区有红色提示、保存设置被拦截并提示，聊天发送前直接 Toast 提示且不会把无法发送的消息写入数据库，输入栏显示「未选择模型」。

## 10. 构建、测试与发版

- `targetSdk = 28`，`minSdk = 26`；`arm64` 与 `x64` 两个 flavor 各打包自身 ABI 的 rootfs 与 native 库，Release APK 约 46–47 MB。
- `:core:test` 覆盖 75 个用例：权限通配/分层、压缩与预摘要窗口、错误分类、工具输出截断、文档提取、Provider 目录/DeepSeek 等（文档解析集成测试需要本机 Python 3 与 `python-docx openpyxl pypdf xlrd`）。
- GitHub Actions：`.github/workflows/ci.yml` 在 push/PR 运行单测与双架构 Debug 构建；`.github/workflows/release.yml` 在推送 `v*` 标签时构建双架构 Release APK、生成 `SHA256SUMS.txt` 并创建 GitHub Release；可选 secrets 配置 release keystore，未配置时回退 debug 签名。详见 `docs/RELEASE.md`。

## 11. 当前范围与后续方向

- 仅 Android；不做远程/SSH、手机操控/无障碍、语音、桌宠、插件市场、内置自更新、iOS/鸿蒙。
- 自动化任务由 WorkManager 后台调度，但系统深度省电/厂商后台管理或强行停止 App 仍可能延迟、跳过；未实现英文界面、平板三栏、诊断包/安全模式与内置自更新。
- 旧格式扫描文档（图片型 PDF、`.doc`/`.ppt`）由 Agent 在 Ubuntu 中安装 poppler-utils / OCR / LibreOffice 等工具处理。
