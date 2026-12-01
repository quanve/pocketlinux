package dev.quanve.pocketlinux

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Collects the state of the phone and the installation into one plain-text
 * report and copies it to the public Downloads folder.
 *
 * The report is meant to be sent back when something goes wrong on a phone we
 * cannot attach to, so it deliberately gathers a lot: device info, setup
 * status, mounts, the installer log, the agent version and its log, the boot
 * service, Termux commands and a slice of logcat.
 */
object Diagnostics {
    fun export(ctx: Context): RootShell.Out {
        val stage = Installer.stage(ctx)
        val now = Date()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
        val name = "pocketlinux-diagnostics-$stamp.txt"

        val sb = StringBuilder()
        fun line(s: String = "") {
            sb.append(s).append('\n')
        }

        fun section(title: String, cmd: String, timeout: Long = 40) {
            line()
            line("===== $title =====")
            val r = RootShell.run(cmd, timeout)
            line(if (r.text.isBlank()) "(no output, exit ${r.code})" else r.text)
        }

        line("pocketlinux diagnostics")
        line("generated: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(now)}")
        line("package: ${ctx.packageName}")
        line("version: ${appVersion(ctx)}")
        line("device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        line("android: ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
        line("abi: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
        line("root shell: ${RootShell.suPath}")

        if (stage != null) {
            section("setup-status", "sh ${shq("$stage/setup-status.sh")}", 30)
        } else {
            line()
            line("===== setup-status =====")
            line("(installer assets are missing from the app)")
        }

        section("status.sh", "/data/linux-test/bin/status.sh 2>&1", 30)
        section("chroot mounts", "grep -E ' /data/linux-test' /proc/mounts 2>/dev/null", 15)
        section("install.log (tail 400)", "tail -n 400 /data/linux-test/install.log 2>/dev/null", 20)
        section(
            "agent version",
            "chroot /data/linux-test/debian /usr/bin/env -i HOME=/root " +
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin " +
                "opencode --version 2>&1",
            30
        )
        section("agent log (tail 200)", "tail -n 200 /data/local/tmp/ocserve-test.log 2>/dev/null", 20)
        section(
            "boot service",
            "ls -l /data/adb/service.d/00-pocketlinux-test.sh 2>&1; " +
                "cat /data/adb/service.d/00-pocketlinux-test.sh 2>/dev/null",
            15
        )
        section(
            "termux commands",
            "ls -l /data/data/com.termux/files/usr/bin/linux-test " +
                "/data/data/com.termux/files/usr/bin/pl-test " +
                "/data/data/com.termux/files/usr/bin/zapret-test 2>&1",
            15
        )
        section(
            "processes",
            "ps -A -o PID,PPID,NAME 2>/dev/null | " +
                "grep -E 'opencode|pc-bridge|sshd|entrypoint' | grep -v grep",
            15
        )
        section("disk", "df -h /data /storage/emulated/0 2>&1", 15)
        section(
            "magisk",
            "magisk -V 2>/dev/null || /data/adb/magisk/magisk -V 2>/dev/null",
            15
        )
        section(
            "props",
            "getprop ro.product.cpu.abi; getprop ro.build.version.sdk; " +
                "getprop ro.build.version.release; getprop ro.product.model; " +
                "getprop ro.product.manufacturer",
            15
        )
        section(
            "app logcat (tail 300)",
            "logcat -d -t 400 2>/dev/null | " +
                "grep -iE 'pocketlinux|AndroidRuntime|dev\\.quanve' | tail -n 300",
            30
        )

        val content = sb.toString()
        val publicPath = "/storage/emulated/0/Download/$name"

        // Prefer MediaStore: the file then shows up in the Downloads app and can
        // be shared even on scoped-storage devices. Fall back to a root copy.
        writeToDownloads(ctx, name, content)?.let { return RootShell.Out(0, publicPath) }

        val tmp = File(ctx.cacheDir, name)
        runCatching { tmp.writeText(content) }.onFailure {
            return RootShell.Out(-1, "cannot write the report: ${it.message}")
        }
        val r = RootShell.run(
            "mkdir -p /storage/emulated/0/Download && " +
                "cp -f ${shq(tmp.absolutePath)} ${shq(publicPath)} && " +
                "chmod 644 ${shq(publicPath)}",
            30
        )
        return if (r.code == 0) {
            RootShell.Out(0, publicPath)
        } else {
            RootShell.Out(
                r.code,
                r.text.ifBlank { "cannot copy the report to Downloads" }
            )
        }
    }

    private fun writeToDownloads(ctx: Context, name: String, content: String): Boolean =
        runCatching {
            val resolver = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return false
            resolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }
                ?: return false
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        }.getOrDefault(false)

    private fun appVersion(ctx: Context): String = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        "${pi.versionName} (${pi.longVersionCode})"
    }.getOrDefault("?")
}
