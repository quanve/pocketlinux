package dev.quanve.pocketlinux

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private data class Issue(val title: String, val fix: String)

private fun issuesOf(s: SetupStatus): List<Issue> = buildList {
    if (!s.root) {
        add(
            Issue(
                "Root access is not granted",
                "Allow pocketlinux in Magisk (or tap Allow when Android asks), then check again."
            )
        )
        if (s.error.isNotBlank() && !s.error.contains("root", true)) {
            add(Issue("Cannot read the phone state", s.error.take(240)))
        }
        return@buildList
    }
    if (!s.spaceOk) add(
        Issue(
            "Not enough free space",
            String.format(
                Locale.US,
                "About 3 GB is needed, %.1f GB is available. Free up some space and check again.",
                s.freeGb
            )
        )
    )
    if (!s.powerOk) add(
        Issue(
            "Battery is too low",
            "Plug the phone in or charge it to at least 20%, then check again."
        )
    )
    if (s.error.isNotBlank()) add(
        Issue("Cannot read the phone state", s.error.take(240))
    )
}

/**
 * The first-run gate. It covers the whole app until the core environment
 * exists; there is no navigation to leave it. Checks run silently: when
 * everything is fine the user only sees one short line and the install button.
 */
@Composable
fun OnboardingScreen(
    setup: SetupStatus,
    checking: Boolean,
    progress: InstallProgress,
    busy: Boolean,
    onCheck: () -> Unit,
    onInstall: (payload: String, repair: Boolean, components: Components) -> Unit,
    onUninstall: (purge: Boolean) -> Unit
) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var payload by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    var agent by remember { mutableStateOf(true) }
    var plugins by remember { mutableStateOf(true) }
    var termux by remember(setup.termux) { mutableStateOf(setup.termux) }
    var confirmRemove by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }

    LaunchedEffect(setup.payload) {
        if (payload.isBlank()) {
            payload = setup.payload.orEmpty()
        }
    }
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }

    val issues = issuesOf(setup)
    val components = Components(agent = agent, plugins = plugins, termux = termux && setup.termux)

    fun openLog() {
        showLog = true
        scope.launch {
            logText = withContext(Dispatchers.IO) { Installer.log(ctx) }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyColumn(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            item {
                Column {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BrandMark()
                        StatusChip("TEST BUILD", Tone.WARN)
                    }
                    Spacer(Modifier.height(34.dp))
                    Text(
                        "A Linux computer\nin your pocket",
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Debian, a coding agent and the tools that make this phone a " +
                            "real portable workstation. Everything is installed on the " +
                            "phone itself — no computer is needed.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (busy || progress.done || progress.failed) {
                item {
                    InstallProgressCard(progress, showLog, logText, {
                        if (showLog) showLog = false else openLog()
                    })
                }
                if (progress.failed && !busy) {
                    item {
                        PrimaryButton(
                            "Try again",
                            { onInstall(payload.trim().ifBlank { setup.payload.orEmpty() }, false, components) },
                            Modifier.fillMaxWidth()
                        )
                    }
                }
            } else {
                if (issues.isEmpty()) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.large
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                StatusChip("READY", Tone.OK)
                                Text(
                                    listOfNotNull(
                                        setup.freeGb.takeIf { it > 0 }?.let {
                                            String.format(Locale.US, "%.0f GB free", it)
                                        },
                                        setup.battery.takeIf { it >= 0 }?.let { "$it% battery" },
                                        setup.debian.takeIf { it.isNotBlank() }?.let { "Debian $it" }
                                    ).joinToString("  ·  "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    item {
                        SectionCard("Before we start") {
                            issues.forEach { issue ->
                                IssueRow(issue)
                            }
                            if (checking) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        "Checking again…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                SecondaryButton(
                                    "Check again",
                                    onCheck,
                                    Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                item {
                    SectionCard("What to install") {
                        FixedComponentRow(
                            "Debian environment",
                            "Required · base system and phone tools"
                        )
                        ToggleRow(
                            title = "Coding agent",
                            subtitle = "opencode and the Agent tab",
                            checked = agent,
                            onCheckedChange = { agent = it }
                        )
                        ToggleRow(
                            title = "Extensions",
                            subtitle = "Example plugins and skills",
                            checked = plugins,
                            onCheckedChange = { plugins = it }
                        )
                        if (setup.termux) {
                            ToggleRow(
                                title = "Termux shortcuts",
                                subtitle = "Commands such as linux-test inside Termux",
                                checked = termux,
                                onCheckedChange = { termux = it }
                            )
                        }
                    }
                }

                if (issues.isEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (setup.payload == null && payload.isBlank()) {
                                InfoText(
                                    "No installation files on this phone. They will be " +
                                        "downloaded over the internet — about 3 GB, so use Wi-Fi."
                                )
                            }
                            PrimaryButton(
                                if (setup.env == EnvState.PARTIAL) "Continue installation"
                                else "Install pocketlinux",
                                {
                                    onInstall(payload.trim(), false, components)
                                },
                                Modifier.fillMaxWidth()
                            )
                            Text(
                                "Takes 5–10 minutes. Keep the phone plugged in.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                if (setup.env == EnvState.PARTIAL || advanced) {
                    item {
                        SectionCard("Installation files") {
                            InfoText(
                                "Leave the folder empty to download the files, or point " +
                                    "to a folder that contains debian-rootfs.tar.gz and opencode.tar.gz."
                            )
                            OutlinedTextField(
                                value = payload,
                                onValueChange = { payload = it },
                                label = { Text("folder on the phone (optional)") },
                                singleLine = true,
                                textStyle = androidx.compose.ui.text.TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            SecondaryButton("Check again", onCheck, Modifier.fillMaxWidth())
                        }
                    }
                }

                item {
                    TextButton(onClick = { advanced = !advanced }) {
                        Text(
                            if (advanced) "Hide advanced" else "Advanced",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
                if (advanced && setup.env == EnvState.PARTIAL) {
                    item {
                        TextButton(onClick = { confirmRemove = true }) {
                            Text(
                                "Remove the partial installation…",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove the partial installation?") },
            text = {
                Text(
                    "The unfinished Debian environment will be deleted. The files " +
                        "in your Downloads folder and the shared drive are kept."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    onUninstall(false)
                } ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun IssueRow(issue: Issue) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BoxedGlyph("!", danger = true)
        Column(Modifier.weight(1f)) {
            Text(issue.title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(2.dp))
            Text(
                issue.fix,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun FixedComponentRow(title: String, subtitle: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        BoxedGlyph("✓")
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun BoxedGlyph(text: String, danger: Boolean = false) {
    val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Surface(
        shape = MaterialTheme.shapes.small,
        color = color.copy(alpha = 0.12f)
    ) {
        androidx.compose.foundation.layout.Box(
            Modifier.size(34.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text, color = color, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun InstallProgressCard(
    progress: InstallProgress,
    showLog: Boolean,
    logText: String,
    onToggleLog: () -> Unit
) {
    SectionCard(if (progress.failed) "Stopped" else if (progress.done) "Finished" else "Installing") {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                progress.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (progress.failed) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface
            )
            Text(
                "${progress.percent.toInt().coerceIn(0, 100)}%",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LinearProgressIndicator(
            progress = { (progress.percent / 100f).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth()
        )
        if (progress.detail.isNotBlank() && !progress.done) {
            InfoText(progress.detail.take(220))
        }
        if (progress.running) {
            InfoText(
                "Keep the phone nearby and plugged in. The screen stays on while " +
                    "the installation runs."
            )
        }
        if (progress.failed) {
            TextButton(onClick = onToggleLog) {
                Text(if (showLog) "Hide details" else "Show details")
            }
            if (showLog) LogBlock(logText)
        }
    }
}

@Composable
private fun LogBlock(logText: String) {
    SelectionContainer {
        Text(
            logText.takeLast(6000).ifBlank { "Loading…" },
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .heightIn(max = 260.dp)
                .verticalScroll(rememberScrollState())
        )
    }
}

/**
 * Installation control centre, reached from Settings. Component choices live
 * here, so optional parts can be added long after the first install.
 */
@Composable
fun InstallCenterScreen(
    setup: SetupStatus,
    checking: Boolean,
    progress: InstallProgress,
    busy: Boolean,
    onCheck: () -> Unit,
    onInstall: (payload: String, repair: Boolean, components: Components) -> Unit,
    onUninstall: (purge: Boolean) -> Unit
) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var payload by remember { mutableStateOf(setup.payload.orEmpty()) }
    var agent by remember { mutableStateOf(true) }
    var plugins by remember { mutableStateOf(true) }
    var termux by remember { mutableStateOf(true) }
    var confirmInstall by remember { mutableStateOf(false) }
    var confirmUninstall by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }

    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }

    val missing = (!setup.agent && agent) ||
        (!setup.plugins && plugins) ||
        (setup.termux && !setup.termuxCommands && termux)

    fun openLog() {
        showLog = true
        scope.launch {
            logText = withContext(Dispatchers.IO) { Installer.log(ctx) }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionCard("Current installation") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusChip(
                        when {
                            setup.installed -> "INSTALLED"
                            setup.env == EnvState.PARTIAL -> "INCOMPLETE"
                            else -> "NOT INSTALLED"
                        },
                        when {
                            setup.installed -> Tone.OK
                            setup.env == EnvState.PARTIAL -> Tone.WARN
                            else -> Tone.ERROR
                        }
                    )
                    if (checking) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        TextAction("Check again", onCheck)
                    }
                }
                if (setup.debian.isNotBlank()) {
                    KeyValueRow("Debian", setup.debian, mono = false)
                }
                KeyValueRow(
                    "Agent",
                    if (setup.agent) "installed" else "not installed",
                    mono = false,
                    ok = setup.agent
                )
                KeyValueRow(
                    "Extensions",
                    if (setup.plugins) "installed" else "not installed",
                    mono = false,
                    ok = setup.plugins
                )
                KeyValueRow(
                    "Boot service",
                    if (setup.service) "enabled" else "disabled",
                    mono = false,
                    ok = setup.service
                )
            }
        }

        if (busy || progress.running || progress.failed) {
            item {
                InstallProgressCard(progress, showLog, logText) {
                    if (showLog) showLog = false else openLog()
                }
            }
        }

        item {
            SectionCard("Components") {
                InfoText("Unchecking only skips installation; installed parts are not removed.")
                FixedComponentRow("Debian environment", if (setup.installed) "Installed" else "Required")
                if (setup.agent) {
                    FixedComponentRow("Coding agent", "Installed")
                } else {
                    ToggleRow(
                        title = "Coding agent",
                        subtitle = "opencode and the Agent tab",
                        checked = agent,
                        enabled = !busy,
                        onCheckedChange = { agent = it }
                    )
                }
                if (setup.plugins) {
                    FixedComponentRow("Extensions", "Installed")
                } else {
                    ToggleRow(
                        title = "Extensions",
                        subtitle = "Example plugins and skills",
                        checked = plugins,
                        enabled = !busy,
                        onCheckedChange = { plugins = it }
                    )
                }
                if (setup.termux) {
                    if (setup.termuxCommands) {
                        FixedComponentRow("Termux shortcuts", "Installed")
                    } else {
                        ToggleRow(
                            title = "Termux shortcuts",
                            subtitle = "Commands such as linux-test inside Termux",
                            checked = termux,
                            enabled = !busy,
                            onCheckedChange = { termux = it }
                        )
                    }
                }
            }
        }

        item {
            PrimaryButton(
                if (!setup.installed) "Install"
                else if (missing) "Add selected components"
                else "Install missing parts",
                { confirmInstall = true },
                Modifier.fillMaxWidth(),
                enabled = !busy && !checking && setup.root &&
                    (missing || !setup.installed)
            )
            if (!busy && !missing && setup.installed) {
                Spacer(Modifier.height(8.dp))
                InfoText("Everything selected is already installed.")
            }
        }

        item {
            SectionCard("Installation files") {
                InfoText(
                    "Leave the folder empty to download the files, or point to a folder " +
                        "that contains debian-rootfs.tar.gz and opencode.tar.gz."
                )
                OutlinedTextField(
                    value = payload,
                    onValueChange = { payload = it },
                    label = { Text("folder on the phone (optional)") },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy
                )
            }
        }

        item {
            SectionCard("Maintenance") {
                ActionRow(
                    title = "Repair installation",
                    subtitle = "Re-run the failing stages and keep your files",
                    leading = "↻",
                    enabled = !busy && setup.root,
                    onClick = {
                        onInstall(
                            payload.trim(),
                            true,
                            Components(agent = true, plugins = true, termux = setup.termux)
                        )
                    }
                )
                HorizontalDivider()
                ActionRow(
                    title = if (showLog) "Installation log (open)" else "Installation log",
                    subtitle = "The last lines of install.log",
                    leading = "≡",
                    enabled = !busy,
                    onClick = { openLog() }
                )
                HorizontalDivider()
                ActionRow(
                    title = "Remove pocketlinux",
                    subtitle = "Unmounts the chroot safely; your Downloads are kept",
                    leading = "×",
                    danger = true,
                    enabled = !busy,
                    onClick = { confirmUninstall = true }
                )
            }
        }
    }

    if (confirmInstall) {
        val components = Components(agent, plugins, termux && setup.termux)
        AlertDialog(
            onDismissRequest = { confirmInstall = false },
            title = { Text(if (setup.installed) "Install selected parts?" else "Install pocketlinux?") },
            text = {
                Text(
                    if (setup.installed) {
                        "Missing components will be installed or repaired. Existing " +
                            "files and the shared drive are not touched."
                    } else {
                        "Debian, the selected components and the phone tools will be " +
                            "installed in about 5–10 minutes. Existing files and the " +
                            "shared drive are not touched."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmInstall = false
                    onInstall(payload.trim(), false, components)
                }) { Text("Install") }
            },
            dismissButton = {
                TextButton(onClick = { confirmInstall = false }) { Text("Cancel") }
            }
        )
    }

    if (showLog) {
        AlertDialog(
            onDismissRequest = { showLog = false },
            title = { Text("Installation log") },
            text = {
                SelectionContainer {
                    Text(
                        logText.ifBlank { "Loading…" },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showLog = false }) { Text("Close") }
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
                    }) { Text("Remove, keep drive") }
                    TextButton(onClick = {
                        confirmUninstall = false
                        onUninstall(true)
                    }) { Text("Remove everything", color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmUninstall = false }) { Text("Cancel") }
            }
        )
    }
}
