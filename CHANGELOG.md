# Changelog

## v1.0.0 — 2026-12-20

首个开源版本：**KotHarness**（Android 本机 Agent Harness）。

### Agent 内核
- 自研流式 Agent 循环：每步一次流式 LLM 调用（`executeStreaming`），工具并行执行，最后一轮禁用工具强制回答。
- 生成中插话（steer）与排队（queue）：下一步即看到插话；排队消息可撤回或改为插话；支持停止当前并立即发送。
- OpenCode 式上下文压缩：ceiling 公式、保留 15k token、7 段模板、缺标题 NUDGE 重试、`SHRINK_STEPS` 重试、`<conversation-checkpoint>` user 消息；支持手动 `/compress` 与后台预摘要（precompute）。
- 溢出 / 媒体超限恢复：上下文超限自动压缩/裁剪后重试；媒体数量/大小超限自动移除较早图片/附件后重试。
- 瞬态网络/429/5xx 重试（2s/4s/8s/10s），流式重试重置输出。
- 工具：`read`（2000 行/50KB 分页、长行截断、二进制拒绝）、`write`、`edit`（唯一匹配/replaceAll）、`patch`（unified diff）、`glob`、`grep`、`list_directory`、`bash`、`linux_bash`、`run_python`、`webfetch`、`websearch`、`question`、`todowrite/todoread`、`read_docx/write_docx/edit_docx`、`read_xlsx/write_xlsx/append_xlsx_row`、`read_pdf`、`skill`、`subagent`、`job_start/job_list/job_output/job_kill`。
- 工具输出统一 2000 行 / 50KB 上限，超限返回头尾并把全文保存到 `.agent-tmp/tool-output/`（保留 7 天）。

### Harness 与安全
- OpenCode 式权限：`action + resource` 通配规则（`*`、`?`、`**/`），默认 → 会话/预设 → managed 危险命令 deny → saved fallback 分层；多资源 deny > ask > allow；saved 规则仅在结果为 ASK 时生效。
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
- 内置 OpenAI 兼容 provider 列表（OpenCode Go/Zen、Groq、Cerebras、Together、Moonshot、Z.AI 等）及 `models.json` 自定义模型行；支持 `/models` 刷新。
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
