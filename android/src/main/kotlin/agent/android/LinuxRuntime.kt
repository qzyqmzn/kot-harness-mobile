package agent.android

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Virtual Linux (Ubuntu 24.04 base) running under PRoot, bundled with the app.
 * - PRoot binaries come from jniLibs (Termux-built libproot.so etc.) and are
 *   executable because targetSdk=28 + useLegacyPackaging=true.
 * - The Ubuntu rootfs is a flavor asset (linux/rootfs.tar.gz) extracted once
 *   to filesDir/linux/rootfs with Android's toybox tar.
 * - The app workspace (filesDir/workspace) is bind-mounted at /workspace so
 *   Linux tools and our file/docx tools share the same files.
 */
object LinuxRuntime {
    @Volatile
    private var active: Process? = null

    /** Kills the running linux_bash process (used by the chat Stop button). */
    fun cancelActive() {
        runCatching { active?.destroyForcibly() }
    }

    private fun rootfsDir(context: Context): File = File(context.filesDir, "linux/rootfs")

    @Synchronized
    fun ensureInstalled(context: Context): File {
        val rootfs = rootfsDir(context)
        if (File(rootfs, "etc/os-release").isFile) return rootfs
        rootfs.deleteRecursively()
        rootfs.mkdirs()
        // aapt2 strips the ".gz" suffix from packaged assets (rootfs.tar.gz
        // lands as uncompressed rootfs.tar with the original deflate), so
        // discover the name and sniff gzip instead of hardcoding it.
        val assetName = context.assets.list("linux").orEmpty()
            .firstOrNull { it.startsWith("rootfs") }
            ?: throw IllegalStateException("rootfs asset missing under assets/linux")
        // Android's SELinux policy denies link(2), so toybox tar fails on
        // hardlinks in ubuntu-base; extract with our own tar reader instead
        // (handles raw or gzip; aapt strips the .gz suffix).
        val tar = File(context.cacheDir, "rootfs.tar")
        context.assets.open("linux/$assetName").use { input ->
            tar.outputStream().use { out -> input.copyTo(out) }
        }
        val count = try {
            tar.inputStream().use { stream -> TarExtractor.extract(stream, rootfs) }
        } finally {
            tar.delete()
        }
        if (!File(rootfs, "etc/os-release").isFile) {
            throw IllegalStateException("rootfs extraction produced no /etc/os-release ($count entries)")
        }
        // DNS for apt/pip inside the guest (Android has no resolv.conf).
        File(rootfs, "etc/resolv.conf").writeText("nameserver 223.5.5.5\nnameserver 1.1.1.1\n")
        File(rootfs, "tmp").mkdirs()
        File(rootfs, "root").mkdirs()
        return rootfs
    }

    fun run(
        context: Context,
        command: String,
        timeoutSeconds: Int,
        workspaceOverride: File? = null,
        maxOutputChars: Int = 60_000,
    ): String {
        val rootfs = ensureInstalled(context)
        writeResolvConf(context, rootfs)
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val proot = File(nativeDir, "libproot.so")
        check(proot.isFile) { "PRoot binary missing at ${proot.absolutePath}" }
        val tmp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
        // /workspace inside Ubuntu is the active conversation's workspace folder.
        val workspace = (workspaceOverride ?: File(context.filesDir, "workspaces/default")).apply { mkdirs() }
        val l2s = File(rootfs, "root/.l2s").apply { mkdirs() }

        val argv = listOf(
            proot.absolutePath,
            "--kill-on-exit", "--link2symlink", "--sysvipc", "-L", "-0",
            "--rootfs=${rootfs.absolutePath}",
            "--cwd=/workspace",
            "-b", "/dev",
            "-b", "/dev/urandom:/dev/random",
            "-b", "/proc",
            "-b", "/proc/self/fd:/dev/fd",
            "-b", "/proc/self/fd/0:/dev/stdin",
            "-b", "/proc/self/fd/1:/dev/stdout",
            "-b", "/proc/self/fd/2:/dev/stderr",
            "-b", "/sys",
            "-b", "${workspace.absolutePath}:/workspace",
            "-b", "${tmp.absolutePath}:/tmp",
            "/usr/bin/env", "-i",
            "HOME=/root",
            "TERM=xterm",
            "LANG=C.UTF-8",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "/bin/sh", "-c", command,
        )
        val pb = ProcessBuilder(argv)
        pb.environment().apply {
            put("PROOT_LOADER", File(nativeDir, "libproot-loader.so").absolutePath)
            put("PROOT_TMP_DIR", tmp.absolutePath)
            put("PROOT_L2S_DIR", l2s.absolutePath)
            put("LD_LIBRARY_PATH", nativeDir)
            put("HOME", File(rootfs, "root").absolutePath)
            put("TMPDIR", tmp.absolutePath)
        }
        pb.redirectErrorStream(true)
        val proc = pb.start()
        active = proc
        val out = StringBuilder()
        val reader = Thread {
            try {
                proc.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        synchronized(out) {
                            if (out.length < maxOutputChars) out.append(buf, 0, n)
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }
        try {
            val finished = proc.waitFor(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                reader.join(1000)
                throw IllegalStateException("linux_bash timed out after ${timeoutSeconds}s")
            }
            reader.join(3000)
            return synchronized(out) { out.toString() }
        } catch (e: InterruptedException) {
            proc.destroyForcibly()
            throw e
        } finally {
            if (active === proc) active = null
        }
    }

    /** Android's current DNS servers change with Wi-Fi/mobile; mirror them into the guest. */
    private fun writeResolvConf(context: Context, rootfs: File) {
        val servers = linkedSetOf<String>()
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val lp = cm.activeNetwork?.let { cm.getLinkProperties(it) }
            lp?.dnsServers?.forEach { addr ->
                val host = addr.hostAddress
                if (!host.isNullOrBlank() && !host.contains(':')) servers.add(host)
            }
        } catch (_: Exception) {
        }
        servers.add("8.8.8.8")
        servers.add("1.1.1.1")
        runCatching {
            File(rootfs, "etc/resolv.conf").writeText(
                servers.joinToString("") { "nameserver $it\n" }
            )
        }
    }

    /** Flavor dirs are arm64 / x64; used only for diagnostics. */
    fun abiTag(): String =
        if (Build.SUPPORTED_ABIS.any { it == "arm64-v8a" }) "arm64" else "x64"
}
