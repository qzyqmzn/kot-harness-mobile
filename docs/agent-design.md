# KotHarness 设计：对齐 OpenCode + dsh 本机能力

> 目标：手机端（Kotlin 原生自研 Agent 循环；Koog 1.4.0 仅作 LLM 客户端/消息 schema 传输层，不使用其 `AIAgent`），本机引擎，不做远程/语音/桌宠/市场。
> Agent 内核设计参考 OpenCode（工具语义、权限、会话/消息模型），产品形态参考 dsh-Go 的"本机作为 agent"部分。

## 1. Layer map

| OpenCode | 我们（KotHarness） |
| --- | --- |
| Session / Message / Part (text, tool, patch, file) | `SessionStore` + `ChatItem`（v1 简化，下一步拆 Part） |
| Agent modes: `build` / `plan` | `AgentMode.BUILD` / `AgentMode.PLAN` |
| Tools: `read`, `write`, `edit`, `bash`, `glob`, `grep`, `todowrite`, `webfetch` | `core/tools`：read/write/edit/list+glob/grep/shell 用 OpenCode 同名同语义 |
| Permission rules (allow / ask / deny, per-tool patterns) | `Approvals` + `PermissionRule` 表；默认 ask，写操作/危险命令 ask，读 allow |
| Provider/model via models.dev catalog | `PiProviders` + `BuiltinModels`（models.dev 快照 + 实时 `/models`） |
| Streaming events → message parts | `PromptExecutor.executeStreaming` → `StreamFrame` |
| Config file `opencode.json` | `SettingsStore`（SharedPrefs + EncryptedSharedPreferences） |
| Server + TUI/Web clients | 单进程 Compose App（后续可拆 service） |

## 2. Tools（按 OpenCode 语义）

- `read`：读文本，带行号；支持 offset/limit。
- `write`：整文件写（覆盖）。
- `edit`：oldString → newString 精确替换，要求唯一匹配（OpenCode 的 edit 语义），失败则报错不改。
- `glob` / `grep`：按模式找文件、内容搜索。
- `shell`：在 workspace 内跑 `sh -c`，限时、限输出；Android 用系统 toybox，不依赖 Linux rootfs。
- `todowrite`：会话级 todo（OpenCode 的 todo 工具）。
- 文档 / Python 扩展（本机作业场景）：`read_docx / write_docx / edit_docx / read_xlsx / write_xlsx / append_xlsx_row / read_pdf / run_python`，**全部生成 Python 脚本交给 Ubuntu（PRoot）里的 `python3` 执行**（python-docx / openpyxl / pypdf / xlrd；公式无缓存值时由 `PySupport.kt` 的 `EXCEL_PY_SOURCE` 求值器计算）。App 不再内嵌 Chaquopy / POI，APK 从 88MB 降到 57MB。桌面单测用系统 python3。

所有文件类工具都走 `Workspace.resolve()`，禁止越出 workspace。

## 3. 权限（OpenCode 的 permission 简化版）

- `allow`：读、列目录、glob、grep、todo。
- `ask`：write、edit、shell、run_python、docx/xlsx 写。
- `deny`：workspace 外路径、危险命令（`rm -rf /`、`reboot` 之类）。
- 交互：弹审批卡（dsh-Go 风格），拒绝/关窗 = 拒绝（fail closed）。
- 后续：规则表（按工具名/参数模式）持久化，支持“始终允许”。

## 4. 工作区、会话与 SQLite 数据层

- 每条消息 = `user` / `assistant` / `error`（存储里保留工具轨迹与附件引用）。
- 全部持久化数据在本机 SQLite `databases/agent.db`（`AgentDatabase` + `AgentRepository`，对齐 OpenCode 的 SQLite 存储）：
  `workspaces`（工作区名）、`sessions`（标题、时间、mode、`workspace_id`、压缩摘要 `summary` + `compacted_upto`）、
  `messages`（行 id 自增，带 `trace` / `attachments` JSON）、
  `todos`（每会话的位置 + 内容 + 状态）、
  `permission_rules`（始终允许的工具）、`kv`（长期记忆、当前工作区、迁移标记）。
- 工作区（Codex 式）：每个工作区 = `files/workspaces/<id>/` 目录；v2 迁移把旧 `files/workspace` 搬进默认工作区，
  会话加 `workspace_id`；工具、`/workspace` PRoot 绑定、`run_python` cwd、工作区文件页全部跟随当前对话的工作区。
- 附件：图片副本存 `files/attachments/`，消息 `attachments` 存 `name|/abs/path`（图片）或 `name`（文件）；聊天气泡与待发送区显示缩略图，点击全屏预览。文件读取见第 8 节。
- 旧版 `files/agent/sessions/*.json` 首次启动自动导入 SQLite，原目录改名 `sessions_legacy_backup`。

## 5. dsh-Go 本机能力清单（只抄产品功能，不抄代码）

- 本机运行、聊天、流式（下一步 `executeStreaming` 接上）。
- 工具审批卡、危险操作确认。
- 图片/文件附件（已做：`--image/--file` 等价于相册/文件选择器）。
- 会话列表、分享导出、设置（Provider/模型/Key/温度/最大轮数）。
- 不做：远程主机/SSH/DSH Remote、语音、桌宠、酒馆、市场、自更新、手机操控。

## 6. OpenCode 源码对照（agent 策略，2026-12 快照 `opencode-src/`，dev 分支）

按源码（不是凭印象）落地到本仓库的部分：

| OpenCode 源码 | 我们对应 | 说明 |
| --- | --- | --- |
| `packages/core/src/session/runner/prompt/system.txt` | `core/.../prompt/AgentPrompt.kt` | 基础系统提示：Harness 规则、Communication、Working in codebases，换成手机 harness + workspace 说明 |
| `packages/core/src/session/system-prompt.ts` (`render`) | `AgentPrompt.toolGuidance` | 按已注册工具动态注入 guidance（有 bash 才提“优先专用工具/并行调用”，有 edit 才提唯一匹配，有 todowrite 才提长任务先列计划） |
| `packages/core/src/plugin/optimize.ts` + `plugin/system-prompt/{gpt,anthropic}.txt` | `AgentPrompt.system(modelId)` | 模型族变体：`claude*` 追加注释密度段落，`gpt*` 追加 final-answer 段落，其余用基础版；设置里自定义 system prompt 仍然整体覆盖 |
| `packages/core/src/plugin/system-prompt/gpt-6.2.txt` 的 `# Completing the user's task` | `AgentPrompt` 同名段落 | 长任务坚持做完、不为未完成的任务提前停、用户纠错就直接修 |
| 各工具 `packages/core/src/tool/plugin/*.ts` 的 `description` / `schema.annotate` | 工具上的 `@LLMDescription`（函数 + 每个参数） | Koog 只有 `@LLMDescription` 才会把描述发给模型；之前模型只看得到工具名和参数名 |
| `packages/core/src/tool/todowrite.txt` | `TodoTools.kt` 的 `todowrite` 描述 | 3 步以上主动用、每次发完整列表、开始标 in progress、完成标 completed、只变更时调用；状态用 `[ ]/[~]/[x]/[-]` 前缀 |
| `packages/core/src/tool/plugin/edit.ts`、`write.ts`、`read.ts`、`glob.ts`、`grep.ts`、`shell.ts` | `FileTools.kt` / `ShellTools.kt` 描述 | read 行号说明/offset/limit 分页，edit 唯一匹配与 replaceAll，write 缺省建父目录，shell 引号提示等 |
| `packages/core/src/session/compaction.ts` | `core/.../prompt/Compaction.kt` + `HistoryWindow.kt` + `PhoneAgent.runText` | LLM 自动压缩（ceiling 公式、保留 15k、模板 NUDGE、SHRINK_STEPS），确定性 `HistoryWindow.fit` 仅作最终兜底 |
| OpenCode 的 `x-opencode-session` 路由头 | `PhoneAgent.build(cfg, sessionId)` | 同一会话的所有轮次复用同一个 session header，不再每轮随机 UUID |
| `packages/core/src/session/runner/step.ts` | `PhoneAgent.runText`（自研流式循环） | “一步 = 一次流式 LLM 调用 + 并行工具执行 + 结果回填”由自研循环承担；`executor.executeStreaming` 仅做单次模型调用，步数上限默认 100（可配到 200）。早期版本曾用 Koog `AIAgent`，现已移除 |
| `packages/core/src/permission/policy.ts` | `Approvals` | allow（只读）/ ask（写、执行）/ deny（危险命令、越界路径）；ask fail-closed |

还没照搬（后续按需）：溢出错误后的定向恢复（recoverOverflow/recoverMedia/TrimMedia）、后台预摘要（precompute）、`question` 工具、子 agent、MCP/skills、token 级流式、权限规则按 action+resource 通配（目前「始终允许」按工具名持久化）。

## 7. 本机运行层（已实现并验证）

- **Ubuntu Python（替代内嵌 CPython）**：`android/.../UbuntuPython.kt` 注册为 `Python.inProcessRunner`。首次使用写 `.agent-tmp/_bootstrap.sh`，在 Ubuntu 里 `apt-get install python3 python3-pip` 并 `pip install --break-system-packages python-docx openpyxl pypdf xlrd`（结果持久化在 rootfs，约 1 分钟）；之后每次把脚本写成 `.agent-tmp/_py_<uuid>.py`，通过 `LinuxRuntime.run("python3 .agent-tmp/...", cwd=workspace)` 执行（CPython 3.12，cwd=`/workspace`）。参数走 `.agent-tmp/args_<uuid>.json`（`PySupport.runPyWithArgs`），避免任何转义问题。已移除 Chaquopy、`AndroidPython.kt`、`android_runner.py`、`Spreadsheet.kt` 和 POI 依赖。模拟器实测：`run_python` 算 `6*7` → 模型答复 42 且 `/usr/bin/python3 (CPython 3.12.3)`（首次 bootstrap 约 74s）。
- **虚拟 Linux**：Ubuntu 24.04 base rootfs（按 ABI 打进 flavor assets）+ Termux PRoot 5.1.107.105（`jniLibs/lib{proot,proot-loader,talloc,android-shmem}.so`，ELF 里 `libtalloc.so.2` 原地改 `libtalloc.so`）。首次调用解压到 `filesDir/linux/rootfs`（纯 Kotlin `TarExtractor`，硬链接物化成拷贝，绕过 SELinux 的 `link(2)` 限制），运行时把系统 DNS 写进 guest `resolv.conf`，workspace 绑到 `/workspace`。`targetSdk=28` + `useLegacyPackaging=true`。
- **长任务**：前台服务 `AgentRunService` + 通知；`android:foregroundServiceType="dataSync"`。
- **历史**：`SessionStore` 每会话一个 JSON（role/text/trace），支持重命名、删除、分享、过程轨迹展示。
- **两个 flavor**：`arm64`（真机，`assembleArm64Debug`）/ `x64`（模拟器，`assembleX64Debug`）。
- **真机验证**（vivo PD2238 / Android 15 / arm64）：聊天多轮、`run_python`（当时为内嵌 CPython 3.11.17，现已改为 Ubuntu Python 见 9.2，python-docx 生成 `note.docx` 并 `read_docx` 回读）、`linux_bash`（Ubuntu 24.04.5，`apt-get update` + 安装 `python3-minimal` → Python 3.12.3）、审批卡允许/拒绝（拒绝后模型收到错误并换只读方式继续）、前台服务通知（按 Home 后 20s 任务继续完成）。聊天输入框补了 `navigationBarsPadding()`，避免被三键导航栏挡住。

## 8. 本轮补全（OpenCode 设计对齐 + SQLite + UI 重做）

| 能力 | 实现 | 对应 OpenCode |
| --- | --- | --- |
| SQLite 存储 + 旧 JSON 迁移 | `data/AgentDatabase.kt`、`data/AgentRepository.kt` | SQLite session/message/todo/permission 表 |
| LLM 摘要压缩（自动） | `core/.../prompt/Compaction.kt` + `PhoneAgent.runText`：`ceiling = window - max(floor(window*15%), 16000 if window>=32k)` 触发；保留最近 15k token（小窗口按 ceiling×25%），较早轮次交给同一模型按 OpenCode 模板压成 checkpoint；摘要缺 7 个标题先 `NUDGE` 重试一次，请求失败按 `SHRINK_STEPS=0.85/0.7/0.5/0.35` 缩 transcript 重试；`<conversation-checkpoint>` synthetic user 消息插在回放历史最前；`summary + compacted_upto` 落库，最终失败退回确定性截断 | `session/compaction.ts` |
| 记忆 | 长期记忆（设置页编辑，存 `kv` 表）注入系统提示；工作区 `AGENTS.md` / `CLAUDE.md` 自动作为项目规范注入（`Instructions.kt`）；todo / 摘要 / 会话全部落库 | `session/instructions.ts` + checkpoint |
| 模型重试 | `RetryPolicy.kt` + `RetryingExecutor`（2s/4s/8s/10s 退避，401/403/400/内容过滤不重试，状态栏显示“网络重试 N…”） | `model-retry.ts` |
| 权限记忆 | 审批卡：拒绝 / 始终允许 / 允许；始终允许写 `permission_rules`，下次跳过弹卡，设置页可移除；危险命令仍永久 deny | `permission/policy.ts` + saved rules |
| 工具输出上限 | `ToolOutput.truncate`（2000 行 / 50KB，头+尾 + 完整输出存 `.agent-tmp/tool-output/`，保留 7 天；`bash`/`linux_bash`/`run_python`/`webfetch` 共用）；`read` 每页 50KB/2000 行、单行超 2000 字截断；`bash`/`run_python` 改为边跑边读 stdout 避免管道缓冲死锁 | `tool-output.ts`、`read-filesystem.ts` |
| 工具补全 | `webfetch`（只读、免审批、HTML 去标签/原样、统一输出上限）；`grep` 加 `caseSensitive/literal/limit`，`glob` 加 `limit`；`bash`/`linux_bash` 停止按钮会杀活动进程；工具参数全部有 `@LLMDescription` | `tool/plugin/webfetch.ts`、`grep.ts`、`glob.ts` |
| Plan / Build 模式 | 每个会话记 `mode`；Plan 模式只注册只读工具（read/glob/grep/list_directory/webfetch/todoread/todowrite/read_docx/read_xlsx）并切换系统提示；输入栏左侧 Build/Plan 徽章切换 | `agent` build/plan |
| UI（参考 dsh-Go 设计语言，代码全部 Compose 自写） | 新配色（靛蓝主色，深浅色手工调色板）；顶栏标题 + provider/model 副标题；用户/助手气泡、轻量 Markdown 渲染（代码块卡片、标题、列表、行内代码/粗体/链接）；可展开过程卡片；计划进度卡片（1/3 完成、进行中、删除线）；实时状态行；欢迎面板 + 示例任务卡；抽屉固定头部/底部导航、会话高亮、重命名/删除；设置页分区卡片（Provider/模型底部搜索弹层、测试连接/拉取模型、生成参数、提示词与记忆、权限规则、数据管理）；工作区文件卡片（预览、分享 FileProvider、删除、刷新）；自适应启动图标 | dsh-Go 视觉/交互（不抄代码） |

测试：`:core:test` 67 个用例（新增压缩 ceiling/保留量/标题校验/NUDGE、工具输出截断与落盘、read 行长截断与 50KB 分页、GBK/UTF-16/HTML 去标签/sql/md/json、EPUB/ODT/RTF/SQLite 提取等）。

## 9. 工作区层级 / 图片预览 / 附件读取（2026-12-20）

- **工作区 → 对话**（`AgentDatabase` v2、`AgentRepository`、`AgentViewModel`）：`workspaces` 表 + `sessions.workspace_id`；每个工作区是独立目录 `files/workspaces/<id>/`，旧 `files/workspace` 自动迁入默认工作区；抽屉按工作区分组、两级都可重命名/删除，顶部「新对话 / ＋工作区」，切换工作区打开其最近对话或新建草稿；PRoot `/workspace`、文件工具、`run_python` cwd、工作区页面都绑定当前对话所在工作区；顶栏副标题显示工作区名；`kv.current_workspace` 记住上次工作区。
- **图片预览**（`ui/ImageUtils.kt`、`ChatScreen`、`WorkspaceScreen`）：选图后复制原图到 `files/attachments/`，待发送区显示 68dp 缩略图（带名称与删除角标），点头像/缩略图或已发送气泡里的图、工作区页里的图片都进全屏查看器（`Dialog` 黑底 `ContentScale.Fit`）；消息 `attachments` 编码 `name|/abs/path`，重启/回看仍能显示缩略图。
- **附件读取**（`core/.../Uploads.kt`、`core/.../DocumentText.kt`）：文本扩展名扩充到常见代码/配置格式；未知扩展按内容嗅探（严格 UTF-8、无 NUL、控制字符 <2%）自动内联；`.docx` 提取段落+表格、`.xlsx` 提取所有 sheet 的行（`a | b | c`）作为内联文本；旧 `.doc/.xls/.ppt` 给出另存提示；二进制（zip 等）报错文案列出支持类型，聊天里显示错误气泡而不是静默失败。
- 模拟器验证：v1→v2 迁移（12 个会话归入默认工作区、旧文件搬家）；新建/重命名工作区入库；MathNotes2 工作区写 `notes.txt` 只落在该工作区目录；选图预览全屏、带图提问视觉模型正确描述；`report.docx` 上传后模型按内容总结（光合作用报告）；`archive.zip` 显示支持类型错误气泡。`:core:test` 59 个用例全过（新增 docx/xlsx 提取、未知扩展文本嗅探、二进制拒绝等）。

### 9.1 Excel 读取修复（对照 OpenCode 文件识别）

- OpenCode 本身没有 xlsx 解析器：`packages/core/src/tool/read-filesystem.ts` 只区分文本 / 媒体（图片、PDF）/ 二进制（`Cannot read binary file`），类型靠 `packages/core/src/mime.ts` 的魔数嗅探（PNG/JPEG/GIF/BMP/WEBP/PDF）与 `isText`（无 NUL、严格 UTF-8、控制字节 ≤30%）。这些**直接照搬思路**进 `core/.../media/Mime.kt`：`Uploads.fromBytes/resolveUpload` 用魔数优先识别图片/PDF（扩展名缺失或写错也能用），文本按内容判定；`read` 工具遇到 NUL/媒体魔数直接拒绝并提示改用 `read_xlsx/read_docx` 或附件。
- xlsx 的实际问题（历史记录：当时用 POI；现已迁到 Ubuntu Python 的 openpyxl/xlrd，见 9.2）：公式无缓存值时求值（`SUM(B2:B3)` → 8），失败再用缓存，最后 `=公式`；每行输出以 1-based Excel 行号开头（`["5","","8"]`），跳过空行后模型也能把 B5 对应到 8；读取全部 sheet（可按 `sheet` 过滤）并支持 `.xls`；日期/百分比/布尔/错误值/General 数字各自正确格式化。
- 模拟器实测：把手机上的 `demo_py.xlsx` 放到模拟器默认工作区，问「read demo_py.xlsx, what is cell B5 and sheet name」→ 模型回答 `B5 = 8`、`Sheet name = Demo`，并说明第 4 行空、第 5 行 B5=8。`:core:test` 62 个用例全过（新增公式求值、空行行号、多 sheet、.xls、魔数覆盖扩展名、Office zip 嗅探、read 拒绝二进制等）。
- 附件进入工具循环（修手机上的真问题）：此前带附件走的是无工具单轮 `runWithUploads`，真机上上传 `上机测试题3.xlsx` 问「做完这些题」时模型在系统提示里看到有工具、请求里却没给工具，于是输出原始 `<tool_calls>` 文本。现在 `PhoneAgent.runText` 接收 `uploads`，在 `onStrategyStarting` 把当前用户消息替换成含文本/图片/文件 part 的富 `Message.User`（Koog `Prompt.build { user { text/image/file } }`），和纯文本共用同一完整工具循环；`runWithUploads` 删除。模拟器实测：上传 `demo.xlsx` 并要求「读附件 demo.xlsx，把 B5 写进 b5.txt」→ 轨迹 `readXlsx → readXlsx → listDirectory → write`，回答 B5=8 且工作区 `b5.txt` 内容为 `8`。

## 9.2 文件策略：PDF / Python / Linux 兜底（2026-12-20 续）

用户反馈「PDF 为什么读不了，读不了的文件应该用 Python/Linux 读，手机上有 Ubuntu」后的统一附件策略，现已全部收敛到 **Ubuntu 里的 Python 脚本**（`AgentViewModel.ingestAttachment` → `DocumentText.extract` → `PySupport.runPyWithArgs` → `Python.runScript` → `UbuntuPython.run`）：

- 已移除 Chaquopy / `AndroidPython.kt` / `android_runner.py` / POI / `Spreadsheet.kt`。`PySupport.kt` 里 `EXCEL_PY_SOURCE`（openpyxl/xlrd + 公式求值器）、`EXTRACT_SCRIPT`、`DocxTools`、`PdfTools` 的 Python 源码统一由 Ubuntu `python3` 执行。
- 附件解析（延后到**点发送之后**：`loadBytes` 选文件时只读字节，图片另存缩略图副本，不做任何解析/不启动 Python；`send` 启动的 agent 回合内先用 `resolveAttachment` 解析，状态栏显示“正在解析附件…”，解析完才进入模型工具循环）按内容路由：
  1. 图片（扩展名/魔数）→ 视觉 part + `files/attachments/` 副本 + 缩略图/全屏预览；
  2. `.pdf` / `%PDF-` → pypdf 按页提取；空文本层/扫描件 → `KIND:pdf-empty` → 原文件存 `uploads/<name>` + 提示 OCR/poppler（`linux_bash`）；
  3. OOXML（zip 嗅探 `word/document.xml` / `xl/workbook.xml` / `ppt/presentation.xml`，不看扩展名）→ python-docx / openpyxl（`excel_sheets`）/ pptx `<a:t>` 按 slide 提取；`.xls` 走 xlrd；
  4. EPUB（`META-INF/container.xml`，按 OPF spine 顺序）、ODT/ODS/ODP（`content.xml`，`mimetype` 区分）、RTF（`{\rtf` / `.rtf`）、SQLite（`SQLite format 3\0`：表结构 + 每表前 50 行）；
  5. 文本/代码/数据：**不看扩展名**，`_decode_text` 依次尝试 UTF-8-sig（BOM）、UTF-16（BOM）、UTF-8、GB18030、Big5、Shift-JIS、EUC-KR、CP1252，并做控制字符比例校验（拒绝二进制）；`.html/.htm/.xhtml` 先去掉 script/style/标签转可读文本；
  6. 其余二进制（旧 `.doc/.ppt`、rar/7z、损坏或加密的 Office）→ 原文件存 `uploads/<name>`，附 zip 条目列表（若是 zip）+ 提示先 `run_python` 再 `linux_bash`（apt/pip 装 antiword/catdoc/poppler-utils/libreoffice/tesseract 等）。不再出现“unsupported file”错误气泡。
- 工具层：`read_pdf`、`read_docx/write_docx/edit_docx`、`read_xlsx/write_xlsx/append_xlsx_row`、`run_python` 都走 `Python.inProcessRunner`；工作区预览对 `docx/xlsx/xls/pptx/pdf/epub/odt/ods/odp/sqlite/sqlite3/db/rtf` 走 `DocumentText.extract`。
- 系统提示环境段已改为 Ubuntu python3（不再写内嵌 CPython），并写明附件能自动解析的格式清单。
- 验证：`run_python` 模拟器实测 Ubuntu CPython 3.12.3；上传 `.sql` 附件直接内联回答 `sql-marker-91`（无需工具）；`:core:test` 67 个用例全过（含 GBK/UTF-16/HTML/sql/md/json、EPUB/ODT/RTF/SQLite、PDF、docx、xlsx 公式/多 sheet/xls 错误、工具截断等）。

### 9.3 实时工作过程显示（2026-12-20 续）

- 新增 `android/.../Trace.kt`：`TraceStep`（kind=think/tool/attach/note、name、callId、detail、status=running/done/failed、result、durationMs、ts）、`TraceEvent`（ThinkStart/ThinkDone、ToolStart/ToolDone/ToolFailed）、`TraceCodec`（每一步 JSON 字符串存进 `messages.trace` 的字符串列表，旧的 `调用工具：x` / `工具失败：x` 自动降级解析）。数据库 schema 不变。
- `PhoneAgent.runText` 新增 `onTrace` 回调，从 Koog EventHandler 抓真实事件：`onLLMCallStarting/onLLMCallCompleted`（`Message.Assistant` 的 `MessagePart.Reasoning` 内容/摘要、文本、`ResponseMetaInfo` 输入/输出 token）、`onToolCallStarting/Completed/Failed`（`toolCallId`、`toolName`、`toolArgs` JSON、`toolResult`/错误，截成 160/240 字摘要）。
- `AgentViewModel` 新增 `liveSteps: StateFlow<List<TraceStep>>`：发送时重置并先加「解析附件」步骤（`resolveAttachment` 完成后更新为“提取 N 字 / 图片 / → uploads/”与耗时）；线程安全 `onTraceEvent` 维护运行时列表（ThinkStart 加 running「思考」，ToolStart 前结束未闭合的思考步，ToolDone/Failed 按 callId 回填状态/输出/耗时）；回合结束把步骤列表编码为 `traceList` 存入助手消息，`finally` 清空 liveSteps。
- `ChatScreen` 新增 `LiveProcessCard`（busy 时在消息列表底部实时渲染、自动滚动，步骤全展开）与 `TraceStepRow`（序号、按 kind/状态切换图标/转圈/失败红、名称、失败标记与耗时、参数/reasoning 摘要、`→ 输出` 摘要）；历史 `TraceBlock` 复用 `TraceStepRow`，头部显示“过程 · N 步”+ 工具链摘要（如 `runPython → write → read`），点开展开每步（最多 5~8 行省略）。
- 模拟器实测（`livewatch.py` 每秒抓 UI）：发送含 3 个工具的提示后 `[1s] 运行过程 · 1 步 思考中…` → `[11s] 运行过程 · 5 步`（思考/参数/输出已出现）→ `[13s] 运行过程 · 7 步` → `[15s] 过程 · 7 步 runPython → write → read`；点开历史过程卡可见 `思考 4.3s + reasoning 摘要 + 输入 4978 tokens · 输出 121 tokens`、`runPython 4.4s · code=print(6*7), timeoutSeconds=60 · → 42`。旧消息纯文本 trace 仍显示。

### 9.4 工作区文件「用其他应用打开」与分享修复（2026-12-20 续）

- 分享失败真因：`res/xml/file_paths.xml` 仍配置旧的 `files/workspace/`，而 v2 工作区文件实际在 `files/workspaces/<id>/`，`FileProvider.getUriForFile` 直接抛 “Failed to find configured root…”。改为 `<files-path name="files" path="." />` + `<cache-path name="cache" path="." />`，工作区文件、附件副本都能生成 content:// URI。
- `WorkspaceScreen` 新增原生能力 `openWith(f)`：按扩展名（含 OOXML/PDF/文本/图片等，未知走 `MimeTypeMap`）给 MIME，`Intent.ACTION_VIEW` + `setDataAndType(contentUri, mime)` + `FLAG_GRANT_READ_URI_PERMISSION` + `ClipData`，系统 chooser 标题“用其他应用打开”；文件卡片和预览页顶栏都有按钮（`Icons.Filled.OpenInNew`）。`share(f)` 补 `ClipData` 和 chooser 授权 flag，文本类额外带 `EXTRA_TEXT`。
- 聊天页「分享对话」改进：`shareTranscript()` 输出可读 Markdown（`# KotHarness · 标题`、`用户（附件：…）：` / `助手：` / `错误：`，超 40 万字符截断防止 Binder 超限）；Intent 带 `EXTRA_SUBJECT/EXTRA_TITLE` 与 `ClipData`，异常弹 Toast 而不是崩。
- 模拟器实测：工作区 `answer.txt` 点「用其他应用打开」→ 系统 chooser 显示 Chrome / HTML Viewer；`demo_py.xlsx` 点「分享」→ 系统 Share sheet 带文件预览（Bluetooth / Gmail / Messages / Drive）。

### 9.5 对标 dsh-go 的大补全（2026-12-20 续）

- **流式输出 + 自研 Agent 循环**：`PhoneAgent.runText` 不再用 Koog `AIAgent` 黑盒，而是自己跑循环：`executor.executeStreaming(prompt, model, descriptors)` 收集 `StreamFrame`（TextDelta/ReasoningDelta → 实时 `streamText` 气泡；Complete 帧 `toMessageResponse()` 组装 Assistant；`requireEndFrame` 防断流；失败走 `RetryPolicy` 退避并重置流）；用 `GenericAgentEnvironment + KotlinxSerializer` 执行真实工具（并行 `async`/`awaitAll`），工具结果以 `Message.User(parts=[Tool.Result])` 回填；达到 `maxIterations` 的最后一轮隐藏工具强制回答（OpenCode lastStep）。
- **插话 / 排队**：运行中点发送 = 插话（写入 SQLite user 消息 + 进入 `steerBuffer`，`pollSteer()` 在下一步 LLM 调用前插入；若模型正在流式输出最终回答，回答完后补一步处理插话）；长按发送弹出三选一：插话 / 排队（本轮结束自动发送，Composer 显示排队条，可「撤回」回输入框或「插话」）/ 停止当前并立即发送（`stopAndSend`）。带附件的运行中消息只能排队。
- **斜杠命令 `/` 面板**：`/new` `/plan` `/model` `/compress` `/permissions` `/export` `/file` `/help` + 工作区技能 `/技能名`；`/compress` 立即调 `PhoneAgent.compactNow` 把旧轮次压成 checkpoint；`/export` 弹保存到下载/分享 ZIP 选择。
- **@ 引用**：输入 `@` 弹出工作区文件与会话列表；选文件写入 `@path` 并在发送时提示模型可用 read 读；选会话把最近一条消息作为引用块插入输入框。
- **消息操作**：每条消息 `⋮` 菜单：复制 / 引用追问（输入框上方显示引用条）/ 分享 / 重新生成（最后一条助手）/ 编辑并重发（用户消息，截断该消息及之后重新发送）/ 从这里分叉（复制到新会话）/ 图片保存到相册；助手消息下方显示「N 次工具 · 耗时 · 输入/输出 tokens」。
- **凭据遮挡**：`SecretMask` 匹配 `oc_sk_`/`sk-`/`sk-ant-`/`ghp_`/`AIza`/`xox?-`、`Bearer`、`api_key=…`、`密码：…` 等，气泡里只显示前 8 位 + …，点眼睛切换原文（用户/助手/流式都生效）。
- **上下文占用 & 用量**：Composer 左侧 `ContextRing`（估算已用/上下文窗口，绿/橙/红），点开 `UsageDialog` 显示上下文估算、压缩阈值、本会话累计输入/输出 tokens、消息数；`session_usage` 表累计，详情页「上下文」标签还显示 checkpoint 摘要。
- **待办条 & 长期目标**：待办常驻 Composer 上方（`待办 · done/total · 正在：…`，点开看清单+进度条）；长期目标条（编辑/暂停/恢复/清除）存 `sessions.goal/goal_paused` 并注入系统提示。
- **拍照附件**：附件弹层加相机按钮，`ActivityResultContracts.TakePicture` + FileProvider 缓存 URI，拍完作为图片附件（仍延后到发送才解析/发送视觉消息）。
- **会话管理**：DB v4（v3 基础上补 `scheduled_tasks/task_runs`）；sessions 增加 `pinned/archived/folder_id/parent_id/unread/pending_kind/perm_mode/goal/goal_paused/preset`；抽屉搜索（标题+消息内容 SQL LIKE）、筛选（全部/未读/待确认/归档）、置顶、归档、自建文件夹（emoji+名称，删除时移出对话）、长按多选（归档/移动/删除）、行尾未读圆点与待确认/待回答标记；后台完成/等待审批/提问会写入标记并发通知。
- **对话详情页**：点顶栏标题或 Info 图标进入，五标签：轨迹（每条消息 + 步骤链）/ 文件（工作区文件列表，点开预览/打开/分享/存到下载）/ 进度（目标 + todos）/ 上下文（占用条、累计 tokens、checkpoint 摘要）/ 子代理（子会话列表，点开查看/继续）。
- **产物卡片**：助手消息从 trace 里解析 write/edit/patch/doc/xlsx 的 `path`，显示「本轮交付/改动 · N 个文件」chips，点开 `ArtifactDialog`（预览 + 用其他应用打开 + 分享 + 存到下载）。
- **终端 / 后台任务 / 自动化**：抽屉新增「终端」（多标签、`vm.terminals` 保存状态、离开页面命令继续跑，Ubuntu shell，历史输出可滚动/清空/停止）、「后台任务」（`Jobs` 注册表 + `job_start/job_list/job_output/job_kill` 工具 + `JobsScreen` 实时查看输出/停止/清除）、「自动化任务」（`scheduled_tasks/task_runs` 表 + `AutomationScreen`：新建名称/提示词/间隔分钟、暂停启用、立即运行、历史记录、打开最近运行会话；ViewModels 每 30s 检查到期任务，后台运行新建会话并通知；当前为 App 进程存活期间调度）。
- **Agent 扩展**：`question` 提问卡（`Questions.ask` 钩子 + `QuestionCardDialog` 选项/自由输入）、`subagent` 子代理（`Subagents.run` → `runSubagentBlocking` 创建 `parent_id` 子会话，`runChild` 独立上下文、禁递归、最多 25 步，子会话可在详情页/抽屉查看）、`skill` 工具 + `Skills.kt` 扫描 `skills/` `.agent/skills/` 等 `SKILL.md`（frontmatter name/description），系统提示列出技能清单、`/技能名` 展开技能正文、`loadSkill` 按需加载；`websearch`（Bing RSS 搜索，返回标题/URL/摘要）；`patch`（unified diff 多文件多 hunk 校验后原子写入）。
- **Agent 预设 & 权限预设**：`agent_presets` 表 + Settings「Agent 预设」新建/编辑/删除/设默认（名称、模型、系统提示、最大步数、权限），新对话自动套用默认预设与权限；每会话 `perm_mode`：ask/auto（跳过审批卡，危险命令仍拒绝）/plan（只读），`/permissions` 或设置里切换；设置新增「新对话默认权限」。
- **系统集成 / 存储**：恢复其他 App 分享进来（`ACTION_SEND/SEND_MULTIPLE/PROCESS_TEXT` → 新对话预填文本/附件）、桌面快捷方式「新对话」+ 快速设置磁贴（`AgentTileService`）、系统通知（完成/出错/等待确认/等待回答，点击带 `EXTRA_OPEN_SESSION` 直达会话，锁屏隐藏内容，`POST_NOTIFICATIONS` 请求）；`Storage` 用 MediaStore 存下载（`Download/KotHarness`）和存相册（`Pictures/KotHarness`）；`/export` ZIP（transcript.md + session.json + messages.json）；设置新增主题色（靛蓝/海蓝/森林/暖橙）、字号 4 档、数据备份 ZIP（agent.db + workspaces）和复制诊断信息。
- 未做/限制：远程 SSH/DSH Remote、手机操控/无障碍、语音输入、桌宠/陪伴/酒馆、插件市场/Cordis/MCP、DeepSeek/GPT/Claude 订阅 OAuth 登录与余额、端到端加密分享链接/分享卡图片、英文界面、平板三栏布局、诊断包/安全模式/应用内更新、数据一键恢复；自动化仅 App 进程存活时调度（未接 WorkManager/Alarm）。`core:test` 71 个用例全过（新增 patch、skills、question、system prompt 技能/目标/新工具用例）。

### 9.6 OpenCode 内核对齐：权限规则 / 步骤持久化 / 溢出恢复 / 后台预摘要（2026-12-20 续）

- **权限 action + resource 通配分层**（`core/.../tools/Permissions.kt` + `Workspace.kt: Approvals` + DB v5 `permission_saved`）：
  - `PermRule(action, resource, effect)`，`*` 任意串、`?` 单字符、`**/` 可匹配零层目录（`*.env` 命中 `config/.env`，`src/**/*.kt` 同时命中 `src/a.kt` 与 `src/main/a.kt`）；同一层后匹配者胜（`findLast`），多层按默认 → agent/session 预设（ask/auto/plan）→ managed 危险命令 deny → saved 规则拼接；
  - `evaluateAll` 多资源按 deny > ask > allow；`fallback` 只有分层结果为 ASK/无匹配时才查 saved（不能覆盖 allow/deny）；
  - 默认规则：读类工具 allow，写/执行类默认 ask，`read *.env` / `*.env.*` / `**/.env` 等敏感文件 ask；`read` 工具现在也走 `Approvals.check("read", path)`；危险 shell（`rm -rf /`、`mkfs`、`reboot`、`dd of=/dev/`）作为 managed deny，auto 预设和 saved 规则都不能放行；
  - 迁移旧 `permission_rules(tool)` → `permission_saved(action=tool, resource='*', 'allow')`；审批卡「始终允许」写 `action + * + allow`；设置页规则 chips 显示 `action resource → effect` 按 id 移除。`Approvals.remembered/remember` 改为 `savedRules/sessionRules/rememberRule`。
- **每步消息 / 工具 part 持久化**（DB v5 `session_steps` + `messages.turn_id`，`AgentRepository`）：
  - 每次发送生成 `turnId`，user / assistant / error 消息、steer 插话消息都带 `turn_id`；
  - 循环里每个事件实时落库：`assistant`（text/reasoning/tokens JSON）、`tool_call`（callId/name/args）、`tool_result`（isError/output）；`TraceEvent.Note` 也落库；顺序为 `(session_id, turn_id, step_index)`；
  - `forkSession` 复制消息时一并复制对应 turn 的 `session_steps`；`truncateMessagesAfter`（编辑重发/重新生成）同步删除被移除 turn 的 steps；删除会话/清空全部/清理空草稿同步清理；
  - 恢复：`openChat` 检测 `unfinishedTurns`（有 user 消息和 steps 但没有最终 assistant/error，即进程中途被杀）并补一条可恢复提示“上次任务在运行中被中断（已持久化 N 个步骤）…”，不再留下悬空提问。
- **上下文溢出 / 媒体超限恢复**（`core/.../prompt/ErrorRecovery.kt` + `PhoneAgent.runText`）：
  - 错误分类：`CONTEXT_OVERFLOW`（context length / max context / too many tokens / prompt too long / payload too large / 413 等）与 `MEDIA_LIMIT`（too many images / at most N images / image or pdf limit / file too large 等），其余不处理；
  - 溢出：最多 3 次，流式气泡/思考步收尾并记录 `Note`，把当前循环 messages 展平成文本 turns → `Compaction.plan`（keep 按 `SHRINK_STEPS` 递减）→ 调 `summarize` 生成 checkpoint → 重建 `System + <conversation-checkpoint> + 保留的最近 turns` 重试；若摘要请求本身也溢出则只保留最近 tail 文本 turns 重试；仍失败才抛出；
  - 媒体超限：最多 3 次，把带非文本 part 的旧 User 消息替换成「纯文本 + [较早的图片/附件已因模型媒体限制移除]」，第一次保留最新一条带媒体的用户消息，第二次起全部移除后重试；工具调用与步骤 trace 不受影响。
- **后台预摘要**（`Compaction.shouldPrecompute` + `AgentViewModel.maybePrecompute` / `precomputed`）：
  - 阈值对齐 OpenCode `PRECOMPUTE_LEAD`：`ceiling − min(60000, ceiling/4) ≤ used < ceiling` 且历史 ≥ 3 条时，回合结束后在后台协程用 `engine.compactNow` 对旧轮次生成 checkpoint，存内存 `precomputed[sessionId] = (summary, upto, baseMaxId)`，不阻塞当前回合、不修改 UI 状态；
  - 下次发送前若上下文估算已到 ceiling 且预摘要仍有效（`upto` 在现有消息中、会话 compactedUpto 未变、未被截断/分叉），直接落库 `setCompaction` 并更新会话边界，省掉当轮的摘要模型调用；无效则丢弃；编辑重发/重新生成/手动 `/compress`/删除对话/清空全部都会失效或清除预摘要；正常自动压缩时也会清除。
- 测试：`core:test` **74 个用例全过**（新增权限通配/分层/fallback、溢出与媒体错误分类、预摘要窗口用例）；模拟器 x64 新 APK（58.6MB）安装启动正常；arm64 新 APK（57.3MB）已编好（真机仍锁屏，安装需解锁后重试）。

模拟器实测（x64）：旧 JSON 13 个会话迁移进 `agent.db`；「始终允许」写两文件第二次不再弹卡且规则入库；Plan 模式拒绝写文件并给出计划；`webfetch https://example.com` 返回 Example Domain；todowrite 计划卡片显示并存 `todos` 表；把上下文临时设为 6000 触发自动压缩，`sessions.summary`（1480 字）与 `compacted_upto=36` 入库且后续追问仍答对；深色模式、设置页、工作区预览截图检查通过。
