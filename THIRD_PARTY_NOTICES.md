# 第三方组件与许可说明

KotHarness 本仓库代码以 **MIT** 许可开源（见根目录 `LICENSE`）。以下组件/项目与本项目的关系需要一并了解：

## 设计参考（未复制代码）

- **OpenCode**（`sst/opencode`，MIT）：Agent loop、上下文压缩、工具输出限制、权限规则、提示词结构、附件识别等内核设计参考自其源码。本项目为独立 Kotlin 实现，未复制其 TypeScript 代码。
- **dsh-Go**（AGPL-3.0）：本机能力与移动端产品形态（工作区、会话管理、分享导出、通知、主题等产品功能）的参考；**没有复制或改写其代码/素材/吉祥物**。

## 运行时依赖

- **Kotlin / kotlinx.coroutines / kotlinx.serialization** — Apache-2.0
- **Koog（ai.koog:koog-agents 1.4.0）** — Apache-2.0；仅使用其 OpenAI 兼容 HTTP 客户端、流式帧、消息/工具 schema 类型与模型定义，**Agent 循环、工具调度、上下文压缩与恢复均为 KotHarness 自研，不使用 Koog `AIAgent`**。
- **AndroidX / Jetpack Compose / Material 3 / Activity / Lifecycle / Security Crypto** — Apache-2.0
- **Ktor client** — Apache-2.0
- **Apache Commons Compress** — Apache-2.0
- **JUnit 5**（测试）— Eclipse Public License 2.0

## APK 内打包的 Linux 运行环境

每个 ABI 的 APK 内置一个 Ubuntu 24.04 base rootfs（`android/src/<abi>/assets/linux/rootfs.tar.gz`，约 28 MB，按 ABI 区分）以及 Termux 构建的 PRoot 二进制（`libproot.so`、`libproot-loader.so`、`libtalloc.so`、`libandroid-shmem.so`）。它们遵循各自的上游许可：

- Ubuntu base rootfs 内包含 GPL/LGPL/BSD 等大量软件包，具体许可见 rootfs 内 `/usr/share/doc/*/copyright`；Ubuntu 是 Canonical Ltd. 的商标。
- PRoot — GPL-2.0（Termux 打包版本，源码见 Termux `proot` 包）。
- talloc — LGPL-3.0（Samba 项目）。
- libandroid-shmem — BSD 风格许可（Termux 项目）。

Python 3 及 `python-docx`、`openpyxl`、`pypdf`、`xlrd` 不随 APK 打包，而是在首次使用 Ubuntu Python 时由设备通过 apt-get / pip 从官方源安装，适用其各自上游许可。

## 商标

DeepSeek、Ubuntu、Android、OpenCode、dsh-Go、Termux 等名称是其各自所有者的商标。KotHarness 与上述项目/公司没有关联，也未获其背书。
