package dev.quanve.pocketlinux

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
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
    var wipeSizeMb by remember { mutableStateOf<Int?>(null) }
    var growMb by remember {
        mutableStateOf(prefs.getInt("a_share_grow_mb", 8192).toString())
    }

    fun scriptPath(): String {
        val installed = "/data/linux-test/bin/usb-share.sh"
        val tmp = "/data/local/tmp/usb-share-test.sh"
        return if (java.io.File(installed).exists()) installed else tmp
    }

    fun hostDir(p: String): String {
        val t = p.trim().trimEnd('/')
        if (t.isEmpty()) return "/data/linux-test/debian/root/work"
        if (t.startsWith("/data/linux-test/debian/")) return t
        if (t.startsWith("/data/")) return t
        return "/data/linux-test/debian$t"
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
        SectionCard("USB flash drive · POCKETLINUXTEST") {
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
                    "FAT32 image at /data/linux-test/share.img, " +
                        "${info.sizeMb.coerceAtLeast(0)} MB. Created automatically on first use."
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
            SectionCard("Drive size") {
                InfoText("Create a new empty drive. This deletes every file on it.")
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(1, 2, 4, 8, 16, 32).forEach { gb ->
                        TextButton(
                            onClick = { wipeSizeMb = gb * 1024 },
                            modifier = Modifier.weight(1f)
                        ) { Text("${gb}G", fontSize = 11.sp) }
                    }
                }
                InfoText("Grow the existing drive and keep its files. Shrinking is not supported.")
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        growMb,
                        {
                            growMb = it.filter { c -> c.isDigit() }
                            prefs.edit()
                                .putInt("a_share_grow_mb", growMb.toIntOrNull() ?: 8192)
                                .apply()
                        },
                        label = { Text("new size, MB") },
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(
                            fontFamily = FontFamily.Monospace, fontSize = 12.sp
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        growMb.toIntOrNull()?.let { run("resize", it.toString()) }
                    }) { Text("GROW") }
                }
            }
            if (wipeSizeMb != null) {
                val mb = wipeSizeMb!!
                AlertDialog(
                    onDismissRequest = { wipeSizeMb = null },
                    title = { Text("Reset the drive?") },
                    text = {
                        Text(
                            "A new empty ${mb / 1024} GB FAT32 drive will be created. " +
                                "All current files will be deleted. This cannot be undone."
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            wipeSizeMb = null
                            run("wipe", "--yes", mb.toString())
                        }) { Text("RESET DRIVE") }
                    },
                    dismissButton = {
                        TextButton(onClick = { wipeSizeMb = null }) { Text("Cancel") }
                    }
                )
            }
        }
    }
}
