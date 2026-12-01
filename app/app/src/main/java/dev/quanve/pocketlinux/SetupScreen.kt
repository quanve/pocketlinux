package dev.quanve.pocketlinux

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val OkGreen = Color(0xFF2E7D32)

@Composable
fun CheckRow(ok: Boolean, title: String, hint: String = "", warn: Boolean = false) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            if (ok) "✓" else if (warn) "!" else "○",
            color = if (ok) OkGreen else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp
        )
        Column {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (hint.isNotBlank()) InfoText(hint)
        }
    }
}

/**
 * The friendly front door: one button installs everything on the phone.
 * No PC, no Termux commands, no typing. Progress is shown in plain language
 * and the screen stays awake while the installer runs.
 *
 * Install state lives in the activity, so switching screens does not lose the
 * progress or cancel the run.
 */
@Composable
fun SetupScreen(
    progress: StateFlow<InstallProgress>,
    setup: SetupStatus?,
    checking: Boolean,
    onCheck: () -> Unit,
    onInstall: (payload: String, repair: Boolean) -> Unit,
    onUninstall: (purge: Boolean) -> Unit,
    onOpenAgent: () -> Unit,
    onToast: (String) -> Unit
) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val prog by progress.collectAsState()
    var advanced by remember { mutableStateOf(false) }
    var payloadField by remember { mutableStateOf("") }
    var confirmInstall by remember { mutableStateOf(false) }
    var confirmUninstall by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }

    LaunchedEffect(setup?.payload) {
        if (payloadField.isBlank()) {
            payloadField = setup?.payload ?: "/sdcard/Download/pocketlinux-test"
        }
    }

    // A long apt run must not be interrupted by the screen turning off.
    DisposableEffect(prog.running) {
        view.keepScreenOn = prog.running
        onDispose { view.keepScreenOn = false }
    }

    fun selectedPayload(): String =
        payloadField.trim().ifBlank { setup?.payload.orEmpty() }

    fun beginInstall(repair: Boolean) {
        val where = selectedPayload()
        if (where.isBlank()) {
            onToast("Choose the folder that holds the installation files")
            return
        }
        onInstall(where, repair)
    }

    val s = setup
    LazyColumn(
        Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionCard("Welcome") {
                Text(
                    "Set up pocketlinux",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                InfoText(
                    "This installs Debian, the coding agent and the phone tools. " +
                        "Everything happens on the phone — no computer is needed."
                )
            }
        }

        if (prog.running || prog.done || prog.failed) {
            item {
                SectionCard(
                    if (prog.failed) "Stopped" else if (prog.running) "Installing" else "Finished"
                ) {
                    LinearProgressIndicator(
                        progress = { (prog.percent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "${prog.percent.toInt()}% · ${prog.title}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (prog.failed) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurface
                    )
                    if (prog.detail.isNotBlank() && !prog.done) {
                        InfoText(prog.detail.take(180))
                    }
                    if (prog.running) {
                        InfoText(
                            "Keep the screen on. You can leave this screen — " +
                                "the installer keeps running."
                        )
                    }
                    if (prog.failed) {
                        SecondaryButton("SHOW DETAILS", {
                            scope.launch {
                                logText = withContext(Dispatchers.IO) { Installer.log(ctx) }
                                showLog = true
                            }
                        }, Modifier.fillMaxWidth())
                        SecondaryButton("TRY AGAIN", {
                            beginInstall(repair = false)
                        }, Modifier.fillMaxWidth())
                    }
                    if (prog.done) {
                        PrimaryButton("OPEN AGENT", onOpenAgent, Modifier.fillMaxWidth())
                    }
                }
            }
        }

        item {
            SectionCard("Readiness") {
                if (s == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("  Checking this phone…", style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    CheckRow(
                        s.root, "Root access",
                        if (s.root) "Granted to pocketlinux"
                        else "Android will ask you to allow root — tap Allow"
                    )
                    CheckRow(
                        s.payload != null, "Installation files",
                        s.payload ?: "Not found. Copy the release files to Download/pocketlinux-test"
                    )
                    CheckRow(
                        s.spaceOk, "Free space",
                        if (s.freeMb > 0) {
                            String.format(Locale.US, "%.1f GB available", s.freeGb)
                        } else "Unknown"
                    )
                    CheckRow(
                        s.powerOk, "Battery",
                        when {
                            s.battery < 0 -> "Unknown"
                            s.charging -> "${s.battery}% · charging"
                            else -> "${s.battery}%"
                        },
                        warn = !s.powerOk
                    )
                    if (s.env == EnvState.READY) {
                        CheckRow(true, "Debian ${s.debian}".trim())
                    }
                    if (s.agent) CheckRow(true, "Agent installed")
                    if (s.termux) CheckRow(true, "Termux found (optional)")
                }
            }
        }

        item {
            SectionCard("Install") {
                when {
                    s == null -> {
                        if (checking) InfoText("Please wait…")
                        else SecondaryButton("TRY AGAIN", onCheck, Modifier.fillMaxWidth())
                    }
                    !s.root -> {
                        InfoText(
                            "pocketlinux needs root. When Android or Magisk asks, " +
                                "tap Allow, then come back here."
                        )
                        PrimaryButton("ALLOW ROOT ACCESS", onCheck, Modifier.fillMaxWidth())
                        if (s.error.isNotBlank()) InfoText(s.error.take(200))
                    }
                    s.installed -> {
                        InfoText("Everything is installed. Open the agent to start working.")
                        PrimaryButton("OPEN AGENT", onOpenAgent, Modifier.fillMaxWidth())
                        SecondaryButton("CHECK AGAIN", onCheck, Modifier.fillMaxWidth())
                    }
                    s.payload == null -> {
                        InfoText(
                            "The installation files were not found. Put " +
                                "debian-rootfs.tar.gz and opencode.tar.gz into " +
                                "Download/pocketlinux-test, then check again."
                        )
                        PrimaryButton("FIND FILES", onCheck, Modifier.fillMaxWidth())
                    }
                    else -> {
                        PrimaryButton(
                            if (s.env == EnvState.PARTIAL) "CONTINUE INSTALLATION" else "INSTALL",
                            { confirmInstall = true },
                            Modifier.fillMaxWidth(),
                            enabled = s.ready && !prog.running
                        )
                        if (!s.ready) {
                            InfoText(
                                when {
                                    !s.spaceOk -> "Free up at least 2.5 GB first."
                                    !s.powerOk -> "Charge the phone to at least 20% first."
                                    else -> "Check the items above first."
                                }
                            )
                        }
                        InfoText("Takes 5–10 minutes. Keep the screen on and the phone plugged in.")
                    }
                }
            }
        }

        item {
            SecondaryButton(
                if (advanced) "HIDE ADVANCED" else "ADVANCED",
                { advanced = !advanced },
                Modifier.fillMaxWidth()
            )
        }

        if (advanced) {
            item {
                SectionCard("Installation folder") {
                    InfoText("The folder must contain debian-rootfs.tar.gz and opencode.tar.gz.")
                    OutlinedTextField(
                        payloadField,
                        { payloadField = it },
                        label = { Text("folder on the phone") },
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(
                            fontFamily = FontFamily.Monospace, fontSize = 12.sp
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    SecondaryButton("CHECK AGAIN", onCheck, Modifier.fillMaxWidth())
                }
            }
            item {
                SectionCard("Maintenance") {
                    SecondaryButton("REPAIR INSTALLATION", {
                        beginInstall(repair = true)
                    }, Modifier.fillMaxWidth(), enabled = !prog.running)
                    SecondaryButton("UNINSTALL…", {
                        confirmUninstall = true
                    }, Modifier.fillMaxWidth(), enabled = !prog.running)
                    SecondaryButton(if (showLog) "HIDE INSTALL LOG" else "SHOW INSTALL LOG", {
                        showLog = !showLog
                        if (showLog) {
                            scope.launch {
                                logText = withContext(Dispatchers.IO) { Installer.log(ctx) }
                            }
                        }
                    }, Modifier.fillMaxWidth())
                    if (showLog) {
                        SelectionContainer {
                            Text(
                                logText.takeLast(6000),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .heightIn(max = 260.dp)
                                    .verticalScroll(rememberScrollState())
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmInstall) {
        AlertDialog(
            onDismissRequest = { confirmInstall = false },
            title = { Text("Install pocketlinux?") },
            text = {
                Text(
                    "Debian, the coding agent and the phone tools will be installed " +
                        "in about 5–10 minutes. Keep the phone plugged in and the " +
                        "screen on. Existing files and the shared drive are not touched."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmInstall = false
                    beginInstall(repair = false)
                }) { Text("INSTALL") }
            },
            dismissButton = {
                TextButton(onClick = { confirmInstall = false }) { Text("Cancel") }
            }
        )
    }

    if (confirmUninstall) {
        AlertDialog(
            onDismissRequest = { confirmUninstall = false },
            title = { Text("Remove pocketlinux?") },
            text = {
                Text(
                    "Debian, the agent and the Termux shortcuts will be removed. " +
                        "The shared drive image is kept, so files on the drive stay safe. " +
                        "\"Remove everything\" also uninstalls this app and deletes the drive."
                )
            },
            confirmButton = {
                Column {
                    TextButton(onClick = {
                        confirmUninstall = false
                        onUninstall(false)
                    }) { Text("REMOVE, KEEP DRIVE") }
                    TextButton(onClick = {
                        confirmUninstall = false
                        onUninstall(true)
                    }) { Text("REMOVE EVERYTHING") }
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmUninstall = false }) { Text("Cancel") }
            }
        )
    }
}
