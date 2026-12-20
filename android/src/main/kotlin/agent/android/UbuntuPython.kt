package agent.android

import android.content.Context
import java.io.File
import java.util.UUID

/**
 * Runs Python scripts inside the bundled Ubuntu (PRoot) userland — the phone's
 * "Linux machine". First use bootstraps python3 + pip and installs
 * python-docx / openpyxl / pypdf / xlrd into the guest; afterwards every script
 * runs with `python3 <file>` and `/workspace` (= app workspace) as cwd.
 *
 * The app embeds no Python interpreter and no document libraries: `run_python`,
 * `read_docx`/`write_docx`, `read_xlsx`/`write_xlsx`, `read_pdf` and attachment
 * extraction all execute here as plain Python scripts.
 */
object UbuntuPython {
    @Volatile
    private var ready = false
    private val lock = Any()

    private const val BOOTSTRAP = """#!/bin/sh
export DEBIAN_FRONTEND=noninteractive
if ! command -v python3 >/dev/null 2>&1; then
  apt-get update -qq >/dev/null 2>&1
  apt-get install -y -qq --no-install-recommends python3 python3-pip >/dev/null 2>&1
fi
if ! command -v python3 >/dev/null 2>&1; then
  echo "UBUNTU_PY_ERROR: apt-get install python3 failed"
  exit 0
fi
if ! python3 -c "import docx, openpyxl, pypdf, xlrd" >/dev/null 2>&1; then
  if ! command -v pip3 >/dev/null 2>&1; then
    apt-get update -qq >/dev/null 2>&1
    apt-get install -y -qq --no-install-recommends python3-pip >/dev/null 2>&1
  fi
  pip3 install --break-system-packages -q --disable-pip-version-check python-docx openpyxl pypdf xlrd >>/tmp/agent_pip.log 2>&1 || python3 -m pip install --break-system-packages -q --disable-pip-version-check python-docx openpyxl pypdf xlrd >>/tmp/agent_pip.log 2>&1 || true
fi
if python3 -c "import docx, openpyxl, pypdf, xlrd" >/dev/null 2>&1; then
  echo "UBUNTU_PY_OK"
else
  echo "UBUNTU_PY_ERROR: pip install python-docx/openpyxl/pypdf/xlrd failed"
  tail -n 8 /tmp/agent_pip.log 2>/dev/null
fi
"""

    /** Installs python3 + the document libraries into Ubuntu once per process. */
    private fun ensureReady(context: Context, workspace: File): String? {
        if (ready) return null
        synchronized(lock) {
            if (ready) return null
            try {
                val tmpDir = File(workspace, ".agent-tmp").apply { mkdirs() }
                val boot = File(tmpDir, "_bootstrap.sh")
                boot.writeText(BOOTSTRAP)
                boot.setExecutable(true)
                val out = try {
                    LinuxRuntime.run(
                        context, "sh .agent-tmp/_bootstrap.sh", 900,
                        workspaceOverride = workspace, maxOutputChars = 8000,
                    )
                } finally {
                    boot.delete()
                }
                if (out.contains("UBUNTU_PY_OK")) {
                    ready = true
                    return null
                }
                return out.takeLast(600).ifBlank { "bootstrap produced no output" }
            } catch (e: Exception) {
                return e.message ?: e.javaClass.simpleName
            }
        }
    }

    /**
     * Runs [code] with Ubuntu's `python3` and returns combined stdout/stderr.
     * [cwd] is the workspace root (mounted at /workspace in the guest).
     */
    fun run(context: Context, code: String, cwd: File, timeoutSeconds: Int = 300): String {
        ensureReady(context, cwd)?.let {
            throw IllegalStateException("Ubuntu Python 环境初始化失败（首次需要 apt/pip 安装 python3 和文档库，请确认网络可用）：$it")
        }
        val tmpDir = File(cwd, ".agent-tmp").apply { mkdirs() }
        val script = File(tmpDir, "_py_${UUID.randomUUID()}.py")
        script.writeText(code)
        script.setExecutable(true)
        return try {
            val rel = ".agent-tmp/${script.name}"
            LinuxRuntime.run(
                context, "python3 $rel", timeoutSeconds,
                workspaceOverride = cwd, maxOutputChars = 250_000,
            )
        } finally {
            script.delete()
        }
    }
}
