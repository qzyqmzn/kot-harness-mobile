package agent.android

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption

/**
 * Extracts a Linux rootfs tar (raw or gzip) without hard links: Android's
 * SELinux policy denies link(2) in app data, so tar/ubuntu-base fails on
 * entries like usr/bin/perl. Hardlink entries are materialized as copies,
 * symlinks via java.nio (falling back to skipping), permissions preserved
 * enough for executables to run under PRoot.
 */
object TarExtractor {
    fun extract(input: InputStream, dest: File): Int {
        val destPath: Path = dest.toPath().toAbsolutePath().normalize()
        Files.createDirectories(destPath)
        val buffered = BufferedInputStream(input)
        buffered.mark(2)
        val b0 = buffered.read()
        val b1 = buffered.read()
        buffered.reset()
        val isGzip = b0 == 0x1f && b1 == 0x8b
        val stream: InputStream = if (isGzip) GzipCompressorInputStream(buffered) else buffered
        var count = 0
        val pendingLinks = mutableListOf<Pair<Path, Path>>()
        TarArchiveInputStream(stream).use { tar ->
            while (true) {
                val entry: TarArchiveEntry = tar.nextEntry ?: break
                val name = entry.name.trimStart('/').trimEnd('/')
                if (name.isEmpty() || name == ".") continue
                val target = destPath.resolve(name).normalize()
                if (!target.startsWith(destPath)) continue
                when {
                    entry.isDirectory -> {
                        Files.createDirectories(target)
                        applyMode(target, entry.mode)
                    }
                    entry.isSymbolicLink -> {
                        Files.createDirectories(target.parent)
                        try {
                            Files.deleteIfExists(target)
                            Files.createSymbolicLink(target, Paths.get(entry.linkName))
                        } catch (_: Exception) {
                            // Symlink creation unsupported: leave absent; hardlink copies may still cover files.
                        }
                    }
                    entry.isLink -> {
                        val linkTarget = destPath.resolve(entry.linkName.trimStart('/')).normalize()
                        Files.createDirectories(target.parent)
                        if (linkTarget.startsWith(destPath) && Files.isRegularFile(linkTarget)) {
                            Files.copy(linkTarget, target, StandardCopyOption.REPLACE_EXISTING)
                        } else {
                            pendingLinks += target to linkTarget
                        }
                    }
                    entry.isFile -> {
                        Files.createDirectories(target.parent)
                        Files.newOutputStream(target).use { out -> tar.copyTo(out) }
                        applyMode(target, entry.mode)
                    }
                }
                count++
            }
        }
        for ((target, linkTarget) in pendingLinks) {
            if (target.startsWith(destPath) && linkTarget.startsWith(destPath) && Files.isRegularFile(linkTarget)) {
                try {
                    Files.copy(linkTarget, target, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: Exception) {
                }
            }
        }
        return count
    }

    private fun applyMode(path: Path, mode: Int) {
        try {
            val f = path.toFile()
            val exec = (mode and 0b001_001_001) != 0 || (mode and 0b010_010_010) != 0
            if (!f.isDirectory) {
                f.setReadable(true, false)
                if (exec) f.setExecutable(true, false)
            } else {
                f.setExecutable(true, false)
            }
        } catch (_: Exception) {
        }
    }
}
