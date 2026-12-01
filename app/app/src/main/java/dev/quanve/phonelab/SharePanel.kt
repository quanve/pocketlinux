package dev.quanve.phonelab

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ShareInfo(
    val state: String = "unknown",
    val sizeMb: Int = 0,
    val files: Int = -1
) {
    val title: String
        get() = when (state) {
            "local" -> "Connected to the phone"
            "exported" -> "Connected to the computer"
            "none" -> "Not connected"
            else -> "Checking…"
        }
    val hint: String
        get() = when (state) {
            "local" -> "The drive is available to the agent in /mnt/share."
            "exported" -> "Copy files on the computer, then take the drive back."
            "none" -> "Choose where to connect the drive."
            else -> ""
        }
}

@Composable
fun SharePanel(
    prefs: SharedPreferences,
    workspace: String,
    onToast: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(ShareInfo()) }
    var dir by remember {
        mutableStateOf(prefs.getString("a_share_dir", workspace) ?: workspace)
    }
    var advanced by remember { mutableStateOf(false) }

    fun scriptPath(): String {
        val installed = "/data/linux/bin/usb-share.sh"
        val tmp = "/data/local/tmp/usb-share.sh"
        return if (java.io.File(installed).exists()) installed else tmp
    }

    fun hostDir(p: String): String {
        val t = p.trim().trimEnd('/')
        if (t.isEmpty()) return "/data/linux/debian/root/work"
        if (t.startsWith("/data/linux/debian/")) return t
        if (t.startsWith("/data/")) return t
        return "/data/linux/debian$t"
    }

    fun parse(text: String): ShareInfo {
        var st = "unknown"
        var size = 0
        var files = -1
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("state:") -> st = line.removePrefix("state:").trim()
                line.startsWith("size:") ->
                    size = line.removePrefix("size:").trim().substringBefore(' ').toIntOrNull() ?: 0
                line.startsWith("files:") ->
                    files = line.removePrefix("files:").trim().toIntOrNull() ?: -1
            }
        }
        return ShareInfo(st, size, files)
    }

    fun run(vararg args: String) {
        if (busy) return
        scope.launch {
            busy = true
            val cmd = (listOf("sh", scriptPath()) + args).joinToString(" ") { shq(it) }
            val out = withContext(Dispatchers.IO) { RootShell.run(cmd, 240) }
            if (args.isNotEmpty() && args[0] == "status") {
                info = parse(out.text)
            } else {
                val refreshed = withContext(Dispatchers.IO) {
                    RootShell.run("sh ${shq(scriptPath())} status", 30)
                }
                info = parse(refreshed.text)
                onToast(out.text.lineSequence().lastOrNull { it.isNotBlank() } ?: "done")
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) { run("status") }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SectionCard("USB flash drive · PHONELAB") {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(
                    info.title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    if (info.sizeMb > 0) "${info.sizeMb / 1024.0} GB".replace(".0", "") else "",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(info.hint, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

            when (info.state) {
                "local" -> {
                    PrimaryButton("GIVE TO COMPUTER", {
                        run("export")
                    }, Modifier.fillMaxWidth())
                }
                "exported" -> {
                    PrimaryButton("TAKE BACK FROM COMPUTER", {
                        run("import")
                    }, Modifier.fillMaxWidth())
                }
                "none" -> {
                    PrimaryButton("SHOW AS USB DRIVE", {
                        run("export")
                    }, Modifier.fillMaxWidth())
                    SecondaryButton("USE ON PHONE", { run("local") }, Modifier.fillMaxWidth())
                }
                else -> {}
            }
            if (busy) Text("working…", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
        }

        TextButton(
            onClick = { advanced = !advanced },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (advanced) "Hide advanced" else "Advanced") }

        if (advanced) {
            SectionCard("Copy a folder to the drive") {
                InfoText(
                    "Optional. GIVE TO COMPUTER simply hands over the existing drive; " +
                        "this button merges the chosen folder into it first."
                )
                OutlinedTextField(
                    dir, {
                        dir = it
                        prefs.edit().putString("a_share_dir", it).apply()
                    },
                    label = { Text("folder inside Debian") },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontFamily = FontFamily.Monospace, fontSize = 12.sp
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                SecondaryButton("COPY FOLDER TO DRIVE", {
                    run("sync", hostDir(dir))
                }, Modifier.fillMaxWidth())
            }
            SectionCard("Drive") {
                InfoText(
                    "FAT32 image at /data/linux/share.img, " +
                        "${info.sizeMb.coerceAtLeast(4096)} MB. Created automatically on first use. " +
                        "Resizing is planned, not available yet."
                )
                SecondaryButton("REFRESH STATUS", { run("status") }, Modifier.fillMaxWidth())
                SecondaryButton("RECOVER USB CONNECTION", { run("reset") }, Modifier.fillMaxWidth())
                InfoText(
                    "Use this if the computer stops seeing the phone after GIVE TO " +
                        "COMPUTER or TAKE BACK. It restores adb/MTP and mounts the " +
                        "drive on the phone again without unplugging the cable."
                )
                if (info.state == "local") {
                    SecondaryButton("UNMOUNT (AGENT LOSES ACCESS)", {
                        run("off")
                    }, Modifier.fillMaxWidth())
                    InfoText(
                        "Only needed to detach the drive without giving it to a PC. " +
                            "GIVE TO COMPUTER unmounts it automatically."
                    )
                }
            }
        }
    }
}
