package dev.quanve.pocketlinux

import android.content.Context
import java.io.File

enum class EnvState { MISSING, PARTIAL, READY }

data class SetupStatus(
    val root: Boolean = false,
    val env: EnvState = EnvState.MISSING,
    val debian: String = "",
    val helpers: Boolean = false,
    val agent: Boolean = false,
    val payload: String? = null,
    val freeMb: Long = 0,
    val battery: Int = -1,
    val charging: Boolean = false,
    val termux: Boolean = false,
    val hasLog: Boolean = false,
    val service: Boolean = false,
    val plugins: Boolean = false,
    val termuxCommands: Boolean = false,
    val error: String = ""
) {
    val freeGb: Double get() = freeMb / 1024.0
    val spaceOk: Boolean get() = freeMb <= 0 || freeMb >= 2500
    val powerOk: Boolean get() = battery < 0 || charging || battery >= 20
    val installed: Boolean get() = env == EnvState.READY && helpers
    val ready: Boolean get() = root && payload != null && spaceOk && powerOk
}

/** What the user wants installed. The core Debian environment is always included. */
data class Components(
    val agent: Boolean = true,
    val plugins: Boolean = true,
    val termux: Boolean = true
)

data class InstallProgress(
    val percent: Float = 0f,
    val title: String = "",
    val detail: String = "",
    val running: Boolean = false,
    val failed: Boolean = false,
    val done: Boolean = false
)

/**
 * Drives the on-device installer from the app, so a normal user never has to
 * open Termux, type commands or connect a PC.
 *
 * The scripts are bundled in the APK. They are copied to /data/local/tmp with
 * the root shell, then bootstrap.sh runs exactly like it does from a terminal.
 */
object Installer {
    const val ROOT = "/data/linux-test"
    const val CH = "/data/linux-test/debian"
    private const val STAGE = "/data/local/tmp/pocketlinux-test-install"

    @Volatile
    private var staged = false

    /** Copies the bundled installer scripts out of the APK into /data/local/tmp. */
    fun stage(context: Context, force: Boolean = false): String? {
        val dir = File(context.cacheDir, "install")
        if (force || !staged || !dir.isDirectory) {
            dir.deleteRecursively()
            dir.mkdirs()
            val names = context.assets.list("install").orEmpty()
            if (names.isEmpty()) return null
            for (name in names) {
                val out = File(dir, name)
                runCatching {
                    context.assets.open("install/$name").use { input ->
                        out.outputStream().use { input.copyTo(it) }
                    }
                }.onFailure { return null }
            }
            staged = true
        }
        val r = RootShell.run(
            "mkdir -p $STAGE && cp -f ${shq(dir.absolutePath)}/* $STAGE/ && " +
                "chmod 755 $STAGE/*.sh $STAGE/pl-chroot 2>/dev/null",
            40
        )
        return if (r.code == 0) STAGE else null
    }

    fun status(context: Context): SetupStatus {
        val stage = stage(context)
            ?: return SetupStatus(error = "Installer files are missing from the app.")
        val out = RootShell.run("sh $stage/setup-status.sh", 25)
        if (out.code != 0 && out.text.isBlank()) {
            return SetupStatus(error = out.text.ifBlank { "Cannot talk to the root shell." })
        }
        val map = LinkedHashMap<String, String>()
        out.text.lineSequence().forEach { raw ->
            val line = raw.trim()
            val i = line.indexOf(':')
            if (i > 0) {
                val key = line.substring(0, i)
                if (!map.containsKey(key)) map[key] = line.substring(i + 1).trim()
            }
        }
        fun f(k: String): String = map[k].orEmpty()
        return SetupStatus(
            root = f("uid") == "0",
            env = when (f("env")) {
                "ready" -> EnvState.READY
                "partial" -> EnvState.PARTIAL
                else -> EnvState.MISSING
            },
            debian = f("debian"),
            helpers = f("helpers") == "yes",
            agent = f("agent") == "yes",
            payload = map["payload"],
            freeMb = f("free").toLongOrNull() ?: 0L,
            battery = f("battery").toIntOrNull() ?: -1,
            charging = f("charging") == "2",
            termux = f("termux") == "yes",
            hasLog = f("log") == "yes",
            service = f("service") == "yes",
            plugins = f("plugins") == "yes",
            termuxCommands = f("termuxcmd") == "yes",
            error = if (f("uid") != "0" && out.text.isNotBlank()) out.text.trim() else ""
        )
    }

    fun install(
        context: Context,
        payload: String,
        repair: Boolean = false,
        components: Components = Components(),
        onProgress: (InstallProgress) -> Unit
    ): RootShell.Out {
        val stage = stage(context)
            ?: return RootShell.Out(-1, "Installer files are missing from the app.")
        var state = InstallProgress(running = true, title = "Starting", percent = 1f)
        onProgress(state)
        val flags = buildString {
            if (payload.isNotBlank()) append(" --payload ").append(shq(payload))
            append(" --no-app")
            if (repair) append(" --repair")
            if (!components.agent) append(" --no-agent")
            if (!components.plugins) append(" --no-plugins")
            if (!components.termux) append(" --no-termux")
        }
        val out = RootShell.stream("sh $stage/bootstrap.sh$flags", 3600) { line ->
            val t = line.trim()
            if (t.isEmpty()) return@stream
            val step = stageOf(t)
            if (step != null) {
                state = state.copy(
                    percent = step.first,
                    title = step.second,
                    detail = clean(t)
                )
            } else if (t.startsWith("[") || t.contains("ERROR", true)) {
                state = state.copy(detail = clean(t))
            }
            onProgress(state)
        }
        val failed = out.code != 0
        state = state.copy(
            percent = if (failed) state.percent else 100f,
            title = if (failed) friendlyError(out.text) else "Installed",
            detail = if (failed) state.detail else "pocketlinux is ready.",
            running = false,
            failed = failed,
            done = !failed
        )
        onProgress(state)
        return out
    }

    fun uninstall(context: Context, purge: Boolean): RootShell.Out {
        val stage = stage(context)
            ?: return RootShell.Out(-1, "Installer files are missing from the app.")
        val flags = if (purge) "--uninstall --purge" else "--uninstall"
        return RootShell.stream("sh $stage/bootstrap.sh $flags", 300) { }
    }

    fun log(context: Context): String {
        val stage = stage(context) ?: return ""
        val out = RootShell.run("tail -n 120 ${shq("$ROOT/install.log")} 2>/dev/null", 20)
        return out.text.ifBlank { "No log yet." }
    }

    private fun clean(line: String): String =
        line.removePrefix("[bootstrap] ").removePrefix("[install] ").trim()

    private fun friendlyError(text: String): String {
        val t = text.lowercase()
        return when {
            t.contains("not enough free space") ->
                "Not enough free space. Free up about 3 GB and try again."
            t.contains("battery") && t.contains("charging") ->
                "Battery is too low. Plug the phone in and try again."
            t.contains("unsupported architecture") ->
                "This phone is not supported. An arm64 device is required."
            t.contains("cannot download") || t.contains("no network") ->
                "Could not download the installation files. Check the internet connection."
            t.contains("apt-get") || t.contains("apt update") || t.contains("apt install") ->
                "Package download failed. Check the internet connection and try again."
            t.contains("rootfs tarball not found") || t.contains("missing in") ->
                "Installation files are incomplete. Copy the full set again."
            t.contains("run as root") ->
                "Root access was denied. Allow pocketlinux in Magisk and try again."
            t.contains("timeout") ->
                "The installation took too long and was stopped."
            else -> "Installation stopped. Open Details to see the exact error."
        }
    }

    private fun stageOf(line: String): Pair<Float, String>? = when {
        line.contains("running the on-device installer") -> 8f to "Starting installation"
        line.contains("extracting rootfs") -> 12f to "Unpacking Debian"
        line.contains("rootfs already present") -> 15f to "Debian is already unpacked"
        line.contains("installing host scripts") -> 30f to "Installing phone scripts"
        line.contains("installing Debian CLI helpers") -> 33f to "Installing Debian helpers"
        line.contains("debootstrap second stage") -> 38f to "Finishing Debian setup"
        line.contains("apt update") || line.contains("apt stage already done") ->
            45f to "Installing packages"
        line.contains("creating user lab") -> 65f to "Creating the user"
        line.contains("installing plugins") -> 70f to "Installing plugins"
        line.contains("generating SSH key") -> 74f to "Creating the SSH key"
        line.contains("installing opencode") -> 80f to "Installing the agent"
        line.contains("verify") -> 92f to "Checking the result"
        line.contains("done") -> 100f to "Done"
        line.contains("preflight") -> 3f to "Checking the phone"
        line.contains("unpacking scripts") || line.contains("bundled scripts") ->
            6f to "Preparing the installer"
        else -> null
    }
}
