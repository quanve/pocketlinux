package dev.quanve.pocketlinux

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun ToolsScreen(s: Status, onOpen: (Page) -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            InfoText("Network, USB and PC features. Each one can be switched on independently.")
        }
        item {
            SectionCard("Connectivity") {
                ActionRow(
                    title = "Zapret",
                    subtitle = if (s.zapretRunning) "Running · ${s.zapretMode}"
                    else "Stopped · ${s.zapretMode}",
                    leading = "Z",
                    trailing = if (s.zapretRunning) "ON" else "OFF",
                    onClick = { onOpen(Page.ZAPRET) }
                )
                HorizontalDivider()
                ActionRow(
                    title = "USB HID",
                    subtitle = "Use the phone as a keyboard and touchpad",
                    leading = "K",
                    onClick = { onOpen(Page.HID) }
                )
                HorizontalDivider()
                ActionRow(
                    title = "PC channel",
                    subtitle = if (s.pc) "Mounted at /mnt/pc" else "SSH files and the PC bridge",
                    leading = "P",
                    trailing = if (s.pc) "MOUNTED" else null,
                    onClick = { onOpen(Page.PC) }
                )
            }
        }
        item {
            SectionCard("Diagnostics") {
                ActionRow(
                    title = "Device status",
                    subtitle = "Storage, battery, network, chroot mounts",
                    leading = "S",
                    onClick = { onOpen(Page.STATUS) }
                )
            }
        }
    }
}

@Composable
fun SettingsScreen(
    setup: SetupStatus,
    checking: Boolean,
    status: Status,
    onOpen: (Page) -> Unit,
    onCheck: () -> Unit,
    onExportDiagnostics: () -> Unit
) {
    val ctx = LocalContext.current
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionCard("Installation") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (setup.installed) "pocketlinux is installed"
                            else "Installation is incomplete",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            if (setup.installed && setup.agent) "Debian, agent and tools are ready"
                            else if (setup.installed) "Debian is ready · agent not installed"
                            else "Open the installer to finish",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (checking) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        StatusChip(
                            if (setup.installed) "READY" else "ATTENTION",
                            if (setup.installed) Tone.OK else Tone.WARN
                        )
                    }
                }
                HorizontalDivider()
                ActionRow(
                    title = "Installation and components",
                    subtitle = "Add the agent, extensions or Termux shortcuts",
                    leading = "+",
                    onClick = { onOpen(Page.INSTALL) }
                )
                HorizontalDivider()
                ActionRow(
                    title = "Repair and logs",
                    subtitle = "Fix a broken install, read the installer log",
                    leading = "↻",
                    onClick = { onOpen(Page.INSTALL) }
                )
                ActionRow(
                    title = "Check again",
                    subtitle = "Re-read the state of this phone",
                    leading = "✓",
                    onClick = onCheck
                )
            }
        }
        item {
            SectionCard("Environment") {
                KeyValueRow(
                    "Debian",
                    setup.debian.ifBlank { "not installed" },
                    mono = false,
                    ok = setup.debian.isNotBlank()
                )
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
                    "Termux",
                    if (setup.termux) "found" else "not found",
                    mono = false,
                    ok = setup.termux
                )
                KeyValueRow(
                    "Storage",
                    status.dataFree,
                    mono = false
                )
            }
        }
        item {
            SectionCard("Device") {
                KeyValueRow("Model", status.model, mono = false)
                KeyValueRow("Android", status.android, mono = false)
                KeyValueRow("Root", status.magisk, mono = false, ok = status.magisk != "none" && status.magisk != "?")
                Spacer(Modifier.height(4.dp))
                ActionRow(
                    title = "Full device status",
                    subtitle = "Wi-Fi, VPN, mounts, USB and battery",
                    leading = "S",
                    onClick = { onOpen(Page.STATUS) }
                )
            }
        }
        item {
            SectionCard("Support") {
                ActionRow(
                    title = "Export diagnostics",
                    subtitle = "Save one report to Downloads and send it for help",
                    leading = "⤓",
                    onClick = onExportDiagnostics
                )
            }
        }
        item {
            SectionCard("About") {
                KeyValueRow("App", "pocketlinux test", mono = false)
                KeyValueRow("Package", "dev.quanve.pocketlinux.test", mono = true)
                KeyValueRow("Contour", "test · /data/linux-test", mono = false)
                HorizontalDivider()
                ActionRow(
                    title = "Project page",
                    subtitle = "github.com/quanve/pocketlinux",
                    leading = "↗",
                    onClick = {
                        openUrl(ctx, "https://github.com/quanve/pocketlinux")
                    }
                )
            }
        }
    }
}
