# Changelog

## v1.0.5 — 2026-12-22

### 修复会话列表与预设状态不刷新
- **根因**：抽屉的 `produceState(sessions, query) { ... }` 实际把 `sessions` 当成了 `initialValue`、只把 `query` 当成 key，所以归档/取消归档/置顶/重命名/移动文件夹/新建对话后，数据库已经更新但抽屉列表和计数一直停在旧状态，重开抽屉也不变，必须重启 App 才刷新。改为 `produceState<List<StoredSession>>(initialValue = sessions, sessions, query)`，实时刷新。
- **默认预设状态**：原先 `remember(presets) { vm.defaultPresetId() }` 在设为/取消默认时不会重算（预设列表本身没变）。新增 `defaultPreset` StateFlow，设置默认/取消默认/删除预设后即时更新「默认」标记、按钮文案与「清除默认」。
- **当前对话预设状态**：新增 `activePresetId` StateFlow；卡片显示「当前对话」标记，按钮在「应用 / 取消应用」间切换；应用后立即高亮，取消应用真正清除会话 preset；删除预设会清掉所有会话引用，不再留下悬空 preset id。
- **预设卡片重排**：动作按钮从标题行拆到独立一行（应用/取消应用、设为默认/取消默认、编辑、删除），长采样参数不再把元信息挤成多列窄行；权限显示为「每次询问 / 完全权限 / 只读 Plan」；编辑有显式入口，点击标题区域仍可编辑。
- 验证（仅模拟器）：归档/取消归档即时从列表移除与恢复且计数变化；重命名为 `后台自动化测试-R` 后列表即时更新；置顶即时出现置顶图标；移动到新建文件夹后写入 `folder_id`；预设「设为默认」即时显示 `· 默认` 与「取消默认」；「应用」即时显示 `· 当前对话` 与「取消应用」。`core:test` 89 用例全过；未安装在手机上。

## v1.0.4 — 2026-12-22

### 对话 / 消息三点菜单更易点按
- 新增共享 `DotsMenuButton`：**48dp 触控区 + 32dp 圆形底 + 20dp 图标**（原会话菜单 32dp / 消息菜单 28dp 触控区、16dp 图标，拇指很难点中）；三点按钮带浅色圆形背景，更明确是可点按钮。
- 抽屉会话行：会话正文的点击/长按区域与右侧「对话操作」按钮拆开，菜单按钮不再嵌套在整行的 `combinedClickable` 中，避免点菜单时误触/漏点；行尾留 4dp，按钮离屏幕边缘更远，减少与系统侧滑返回手势冲突。
- 消息操作三点同步换成 `DotsMenuButton`；用户气泡最大宽度调整为 286dp，保证 360dp 宽屏下气泡 + 48dp 菜单按钮不挤出屏幕。
- 验证：模拟器实测「对话操作」可点区域 48dp，点击弹出置顶/归档/移动/重命名/删除菜单；「消息操作」点击弹出复制/引用追问/分享/从分叉等菜单。

## v1.0.3 — 2026-12-22

### 酒馆预设 JSON 导入与 Agent 预设
- 新增 core `SillyTavernPresetParser` + `PresetSampling`：解析 SillyTavern Chat Completion 预设 JSON，支持 `prompts` + `prompt_order`（`character_id=100000` 优先，兼容直接列表与缺失回退）、根级 `system_prompt`、数字/数字字符串采样参数（`temperature`/`temp`、`top_p`、`top_k`、`frequency_penalty`/`freq_pen`、`presence_penalty`/`presence_pen`、`openai_max_tokens`/`max_tokens`/`max_new_tokens`、`openai_max_context`/`max_context`）；marker 提示（角色卡、世界书、示例对话、聊天历史等）不导入，`{{char}}` 等酒馆宏按原文保留并给出提示；空文件、非法 JSON、非酒馆字段、超大文件均有中文错误说明。
- 设置页「Agent 预设」新增「导入酒馆 JSON」：系统文件选择器读取 UTF-8/JSON（≤4MB），解析后保存为新预设，Toast 报告系统提示字数与采样参数；同名自动追加 `(2)` 等后缀。预设列表可「应用」到当前对话、设为默认或删除；编辑弹窗可调整名称、模型、系统提示、最大步数、权限、温度、`top_p`、`max_tokens`；列表摘要显示温度与采样参数。App 不内置任何破限或越狱模板。
- SQLite 升级到 v6：`agent_presets` 新增 `sampling_json`（旧库自动迁移）；`StoredPreset` 携带 `PresetSampling`。`ResolvedConfig` / `PhoneAgent` 把 `top_p`、`frequency_penalty`、`presence_penalty`、`max_tokens` 写入 LLM 请求参数（`top_k` 与上下文仅保存展示，不发送未知字段）。
- 验证：`:core:test` 新增 8 个 `SillyTavernPresetTest` 用例，共 **89 个用例全过**；模拟器与 vivo 真机均实测选择 JSON 导入成功（`测试酒馆预设`：温度 0.7 / top_p 0.9 / frequency_penalty 0.2 / max_tokens 1024），真机安装 `1.0.3-arm64`；模拟器应用预设到当前对话后请求成功（3.5s，输入 2754 / 输出 79 tokens），随后恢复原会话预设与预设列表。

## v1.0.2 — 2026-12-22

### API Key 与错误提示
- 新增 `ApiKeys`（core，纯 Kotlin）：`normalize` 删除 Key 中全部空白（包括粘贴换行）、首尾引号/反引号与误带的 `Bearer` 前缀；`cleanupNotice` 在 UI 显示「已自动清理」；`formatHint` 校验空 Key / 中文全角等非法字符；`redact` 脱敏 Key/Token/口令；`explain` 将 401/403/429/400/模型不存在/404/网络失败/非法 Header 转成中文说明。
- 设置页「测试连接 / 拉取模型」与模型列表底部「拉取模型列表」共用 `runRefresh()`：先规范化、校验并展示清理提示；测试连接失败时显示明确原因而不是原始 HTTP Header 报错。
- 聊天与自动化任务的模型异常经 `ApiKeys.chatError` 映射并脱敏，避免泄露 Key；`ProviderRegistry` 在 `newClient` / `refreshModels` 内部再次规范化 Key。
- 未选择模型提示：设置页模型区红色提示「未选择模型」并阻止保存；聊天发送前直接 Toast 提示且不落库；输入栏模型名显示「未选择模型」。
- `:core:test` 新增 6 个 `ApiKeysTest` 用例，共 **81 个用例全过**。

## v1.0.1 — 2026-12-22

### 自动化任务后台调度
- 新增 `AutomationScheduler` / `AutomationWorker`（WorkManager）：为每个启用任务按 `next_run` 调度唯一后台任务，App 进程被杀/退出后仍能唤醒运行；App 启动时自动对齐，暂停/删除会取消对应调度，任务结束后自动安排下一次。
- 新增 `AutomationRunner`：不依赖 Activity/ViewModel 执行定时任务，自动创建会话并设为 `auto` 权限（危险命令与越界路径仍拒绝）、禁用交互审批/提问卡、写入 `task_runs` 与通知；与 App 内 30 秒检查共用运行去重，防止重复执行。
- App 存活时仍保留 30 秒精确检查；深度省电/厂商后台限制可能延迟后台触发。

### 数据备份与一键恢复
- 备份 ZIP 现在包含 `agent.db`、`workspaces/`（排除临时目录）和 `attachments/`。
- 新增「恢复数据 ZIP」：系统文件选择器 + 二次确认；先在 cache 暂存并校验归档（路径越界、条目数与大小上限、SQLite 头、必要表、schema 版本、`PRAGMA quick_check`），通过后替换数据库/工作区/附件并重启主界面重新加载；恢复不覆盖 API Key 与外观设置。

### 设置与 API Key 修复
- 修复填写模型 API Key 时首尾空格、回车换行导致保存/连接失败的问题：保存、读取、测试连接/拉取模型、构造请求及模型 id 统一 `trim()`，兼容读取已保存的带空白值。
- 设置页备份/恢复/诊断按钮改为横向可滚动，更新恢复说明文案。

### 文档与构建
- README 新增 16 张实机界面截图与界面预览图集；清理 Markdown 文档中的第三方产品参考表述。
- CI 将 Gradle 堆内存提高到 4g，修复 GitHub runner 上 Debug dex 合并 OOM。

## v1.0.0 — 2026-12-20

首个开源版本：**KotHarness**（Android 本机 Agent Harness）。

### Agent 内核
- 自研流式 Agent 循环：每步一次流式 LLM 调用（`executeStreaming`），工具并行执行，最后一轮禁用工具强制回答。
- 生成中插话（steer）与排队（queue）：下一步即看到插话；排队消息可撤回或改为插话；支持停止当前并立即发送。
- 自动上下文压缩：ceiling 公式、保留 15k token、7 段模板、缺标题 NUDGE 重试、`SHRINK_STEPS` 重试、`<conversation-checkpoint>` user 消息；支持手动 `/compress` 与后台预摘要（precompute）。
- 溢出 / 媒体超限恢复：上下文超限自动压缩/裁剪后重试；媒体数量/大小超限自动移除较早图片/附件后重试。
- 瞬态网络/429/5xx 重试（2s/4s/8s/10s），流式重试重置输出。
- 工具：`read`（2000 行/50KB 分页、长行截断、二进制拒绝）、`write`、`edit`（唯一匹配/replaceAll）、`patch`（unified diff）、`glob`、`grep`、`list_directory`、`bash`、`linux_bash`、`run_python`、`webfetch`、`websearch`、`question`、`todowrite/todoread`、`read_docx/write_docx/edit_docx`、`read_xlsx/write_xlsx/append_xlsx_row`、`read_pdf`、`skill`、`subagent`、`job_start/job_list/job_output/job_kill`。
- 工具输出统一 2000 行 / 50KB 上限，超限返回头尾并把全文保存到 `.agent-tmp/tool-output/`（保留 7 天）。

### Harness 与安全
- 分层通配权限：`action + resource` 通配规则（`*`、`?`、`**/`），默认 → 会话/预设 → 受管危险命令 deny → 已保存规则 fallback 分层；多资源 deny > ask > allow；已保存规则仅在结果为 ASK 时生效。
- 审批卡：拒绝 / 始终允许 / 允许；`read *.env` 等敏感文件也会询问；危险命令（`rm -rf /`、`mkfs`、`reboot`、`dd of=/dev/`）不可绕过。
- 每对话权限预设：每次询问 / 完全权限 / 只读 Plan；新对话默认权限可配置；Agent 预设（提示词、模型、步数、权限）。
- 每步消息/工具 part 持久化（`session_steps` + `turn_id`），支撑分叉、截断、中断恢复；支持会话分叉、编辑重发、重新生成、引用追问。
- 凭据遮挡（API Key/Token/密码只显示前 8 位，可点眼睛查看原文）。

### 本机 Linux 与文档解析
- 内置 Ubuntu 24.04 PRoot 用户态；工作区挂载为 `/workspace`。
- Python/文档解析统一在 Ubuntu 的 `python3`（3.12）中运行：首次使用自动 apt + pip 安装 `python-docx`、`openpyxl`、`pypdf`、`xlrd`。
- 附件自动解析：txt/md/sql/csv/json/xml/html/日志及任意 UTF-8/GBK/UTF-16 文本（含 HTML 清洗）、PDF、docx、xlsx/xls（公式求值、多 sheet、1-based 行号）、pptx、epub、odt/ods/odp、rtf、sqlite 数据库；图片走视觉输入；未知二进制保存到工作区 `uploads/` 并提示 Agent 用 Python/Linux 继续解析。

### 模型与 Provider
- 内置 **DeepSeek 官方 API**（`https://api.deepseek.com`）：`deepseek-flash`、`deepseek-v4-pro`、旧名 `deepseek-v4-flash` / `deepseek-v4-flash-vision-exp`。
- 内置多个 OpenAI 兼容 Provider（Groq、Cerebras、Together、Moonshot、Z.AI 等）及 `models.json` 自定义模型行；支持 `/models` 刷新。
- 推理强度选择（Auto/Off/Low/High/Max），DeepSeek 官方 API 下映射到 `reasoning_effort` / `thinking: disabled`。

### 界面与产品能力
- 聊天：实时过程卡（附件解析、思考 reasoning/耗时/token、工具参数/输出/失败）、流式输出气泡、整轮过程折叠、消息操作菜单、凭据遮挡、用量脚注。
- 底部输入栏：单张圆角卡片，`+` 附件、`Provider / model` 切换、推理强度、圆角方形发送键（运行中显示停止/发送插话）；`/` 命令面板（`/new /plan /model /compress /permissions /export /file /help` + 技能）；`@` 引用文件/对话；引用追问条；待办条、长期目标条、排队条。
- 侧边抽屉：工作区→对话、搜索（标题与消息内容）、全部/未读/待确认/归档筛选、置顶/归档/文件夹/多选批量操作、未读与待确认标记。
- 对话详情页：轨迹 / 文件 / 进度 / 上下文 / 子代理。
- 工作区文件：预览、用其他应用打开、分享、存到下载；图片全屏预览与保存到相册。
- 终端（多标签、离开页面继续运行）、后台任务（`job_*`）、自动化任务（间隔调度、立即运行、运行记录）。
- 附件：相册多选、拍照、文件；选文件时不解析，发送后才解析；图片缩略图/全屏。
- 系统集成：其他 App 分享文本/图片/文件进来 → 新对话；桌面快捷方式“新对话”；快速设置磁贴；完成/出错/等待确认/等待回答通知（直达会话、锁屏隐藏内容）。
- 导出与运维：`/export` 会话 ZIP、数据备份 ZIP、复制诊断信息、主题色（4 套）、字号（4 档）、系统返回键处理。

### 构建
- Android 8.0+（API 26），`targetSdk=28`（PRoot 可执行要求）；arm64 与 x86_64 两个 ABI。
- APK 约 57–59 MB（Ubuntu rootfs 约 28 MB/ABI）。
- 核心单元测试 75 个用例。
