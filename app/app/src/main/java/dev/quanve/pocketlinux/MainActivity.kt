package dev.quanve.pocketlinux

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val REFRESH_THROTTLE_MS = 15_000L

/** The four primary destinations. Everything else is a sub-screen. */
enum class Tab(val title: String) {
    WORK("Agent"),
    TERMINAL("Terminal"),
    TOOLS("Tools"),
    SETTINGS("Settings")
}

/** Screens opened from a tab; the bottom bar is hidden while they are open. */
enum class Page(val title: String) {
    STATUS("Device status"),
    ZAPRET("Zapret"),
    HID("USB HID"),
    PC("PC channel"),
    INSTALL("Installation")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PocketLinuxTheme { PocketLinuxApp() } }
    }
}

@Composable
fun PocketLinuxApp() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("pocketlinux-test", Context.MODE_PRIVATE) }
    var tab by rememberSaveable { mutableStateOf(Tab.WORK) }
    var pageName by rememberSaveable { mutableStateOf("") }
    val page = Page.entries.firstOrNull { it.name == pageName }

    var status by remember { mutableStateOf(Status()) }
    var busy by remember { mutableStateOf(false) }
    var setupStatus by remember { mutableStateOf<SetupStatus?>(null) }
    var setupChecking by remember { mutableStateOf(true) }
    var installBusy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(InstallProgress()) }
    var lastRefresh by remember { mutableLongStateOf(0L) }
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }

    fun toast(msg: String) {
        scope.launch { snack.showSnackbar(msg) }
    }

    fun refresh(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastRefresh < REFRESH_THROTTLE_MS) return
        lastRefresh = now
        scope.launch { status = withContext(Dispatchers.IO) { PocketLinux.status() } }
    }

    fun readSetup(): SetupStatus = runCatching { Installer.status(ctx) }.getOrElse {
        SetupStatus(error = it.message ?: "Cannot read the installation state.")
    }

    fun reloadSetup(then: ((SetupStatus) -> Unit)? = null) {
        setupChecking = true
        scope.launch {
            val st = withContext(Dispatchers.IO) { readSetup() }
            setupStatus = st
            setupChecking = false
            then?.invoke(st)
        }
    }

    /**
     * Installs in the activity scope, so leaving the screen never cancels the
     * run. The busy flag is always cleared in `finally`: a crash inside the
     * shell wrapper used to leave it stuck and every action disabled until the
     * app was restarted.
     */
    fun startInstall(payload: String, repair: Boolean, components: Components) {
        if (installBusy) return
        installBusy = true
        progress = InstallProgress(running = true, title = "Starting", percent = 1f)
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) {
                    Installer.install(ctx, payload, repair, components) { progress = it }
                }
                if (r.code != 0 && !progress.failed) {
                    progress = progress.copy(
                        running = false,
                        failed = true,
                        title = "Installation stopped",
                        detail = r.text.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty()
                    )
                }
            } catch (t: Throwable) {
                progress = InstallProgress(
                    percent = progress.percent.coerceAtLeast(1f),
                    running = false,
                    failed = true,
                    title = "Installation stopped",
                    detail = (t.message ?: "Unexpected error").take(300)
                )
            } finally {
                installBusy = false
                val st = withContext(Dispatchers.IO) { readSetup() }
                setupStatus = st
                refresh(force = true)
                when {
                    progress.done -> toast("pocketlinux is ready")
                    progress.failed -> toast("Installation stopped")
                }
            }
        }
    }

    fun runUninstall(purge: Boolean) {
        if (installBusy) return
        installBusy = true
        progress = InstallProgress(
            running = true, percent = 20f, title = "Removing",
            detail = "Detaching the chroot…"
        )
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { Installer.uninstall(ctx, purge) }
                progress = InstallProgress(
                    percent = 100f,
                    running = false,
                    done = r.code == 0,
                    failed = r.code != 0,
                    title = if (r.code == 0) "Removed" else "Could not remove",
                    detail = if (r.code == 0) "" else
                        r.text.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty()
                )
            } catch (t: Throwable) {
                progress = InstallProgress(
                    percent = 100f, running = false, failed = true,
                    title = "Could not remove",
                    detail = (t.message ?: "Unexpected error").take(300)
                )
            } finally {
                installBusy = false
                val st = withContext(Dispatchers.IO) { readSetup() }
                setupStatus = st
                refresh(force = true)
                if (progress.done) progress = InstallProgress()
                toast(if (progress.failed) "Removal stopped" else "Removed")
            }
        }
    }

    fun exportDiagnostics() {
        scope.launch {
            busy = true
            val r = withContext(Dispatchers.IO) { Diagnostics.export(ctx) }
            busy = false
            toast(
                if (r.code == 0) {
                    "Saved ${r.text.substringAfterLast('/')} to Downloads"
                } else {
                    "Diagnostics failed: " +
                        r.text.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty()
                }
            )
        }
    }

    fun act(name: String, block: () -> RootShell.Out) {
        scope.launch {
            busy = true
            val r = withContext(Dispatchers.IO) { block() }
            busy = false
            toast(
                if (r.code == 0) "$name: ok"
                else "$name: ${r.text.lineSequence().lastOrNull { it.isNotBlank() } ?: "exit ${r.code}"}"
            )
            refresh(force = true)
        }
    }

    LaunchedEffect(Unit) {
        refresh(force = true)
        reloadSetup()
    }
    LaunchedEffect(tab, pageName) { refresh() }

    val open: (Page) -> Unit = { pageName = it.name }
    val close: () -> Unit = { pageName = "" }
    BackHandler(enabled = page != null) { close() }

    Box(Modifier.fillMaxSize()) {
        val setup = setupStatus
        when {
            setup == null -> BootScreen()
            !setup.installed -> OnboardingScreen(
                setup = setup,
                checking = setupChecking,
                progress = progress,
                busy = installBusy,
                onCheck = { reloadSetup() },
                onInstall = { payload, repair, components -> startInstall(payload, repair, components) },
                onUninstall = { purge -> runUninstall(purge) }
            )
            else -> AppShell(
                prefs = prefs,
                tab = tab,
                onTab = { tab = it },
                page = page,
                onOpen = open,
                onClose = close,
                setup = setup,
                setupChecking = setupChecking,
                status = status,
                busy = busy,
                progress = progress,
                installBusy = installBusy,
                onRefresh = { refresh(force = true) },
                onCheck = { reloadSetup() },
                onInstall = { payload, repair, components -> startInstall(payload, repair, components) },
                onUninstall = { purge -> runUninstall(purge) },
                onExportDiagnostics = { exportDiagnostics() },
                onAct = { n, b -> act(n, b) },
                onToast = { toast(it) }
            )
        }
        SnackbarHost(
            snack,
            Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 16.dp)
        )
    }
}

@Composable
private fun BootScreen() {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BrandMark(large = true)
            Spacer(Modifier.height(28.dp))
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            Spacer(Modifier.height(16.dp))
            Text(
                "Checking this phone…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun BrandMark(large: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(if (large) 46.dp else 30.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    ">_",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                "pocketlinux",
                style = if (large) MaterialTheme.typography.headlineMedium
                else MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            if (large) {
                Text(
                    "Debian on your phone",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppShell(
    prefs: android.content.SharedPreferences,
    tab: Tab,
    onTab: (Tab) -> Unit,
    page: Page?,
    onOpen: (Page) -> Unit,
    onClose: () -> Unit,
    setup: SetupStatus,
    setupChecking: Boolean,
    status: Status,
    busy: Boolean,
    progress: InstallProgress,
    installBusy: Boolean,
    onRefresh: () -> Unit,
    onCheck: () -> Unit,
    onInstall: (String, Boolean, Components) -> Unit,
    onUninstall: (Boolean) -> Unit,
    onExportDiagnostics: () -> Unit,
    onAct: (String, () -> RootShell.Out) -> Unit,
    onToast: (String) -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        page?.title ?: tab.title,
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    if (page != null) {
                        IconButton(onClick = onClose) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "back")
                        }
                    }
                },
                actions = { },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            if (page == null) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    BottomItem(Tab.WORK, tab, onTab, Icons.Default.Home)
                    BottomItem(Tab.TERMINAL, tab, onTab, Icons.Default.List)
                    BottomItem(Tab.TOOLS, tab, onTab, Icons.Default.Build)
                    BottomItem(Tab.SETTINGS, tab, onTab, Icons.Default.Settings)
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (page) {
                null -> when (tab) {
                    Tab.WORK -> AgentScreen(prefs, status, onToast = onToast)
                    Tab.TERMINAL -> TerminalScreen(onToast = onToast)
                    Tab.TOOLS -> ToolsScreen(status, onOpen = onOpen)
                    Tab.SETTINGS -> SettingsScreen(
                        setup = setup,
                        checking = setupChecking,
                        status = status,
                        onOpen = onOpen,
                        onCheck = onCheck,
                        onExportDiagnostics = onExportDiagnostics
                    )
                }
                Page.STATUS -> StatusScreen(status, onRefresh = onRefresh)
                Page.ZAPRET -> ZapretScreen(status) { n, b -> onAct(n, b) }
                Page.HID -> HidScreen({ n, b -> onAct(n, b) }, onToast = onToast)
                Page.PC -> PcScreen(prefs, status, { n, b -> onAct(n, b) }, onToast = onToast)
                Page.INSTALL -> InstallCenterScreen(
                    setup = setup,
                    checking = setupChecking,
                    progress = progress,
                    busy = installBusy,
                    onCheck = onCheck,
                    onInstall = onInstall,
                    onUninstall = onUninstall
                )
            }

            if (installBusy && page != Page.INSTALL) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 12.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Installing", style = MaterialTheme.typography.labelLarge)
                            Text(
                                "${progress.percent.toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { (progress.percent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            progress.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
            if (busy) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)
                )
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.BottomItem(
    item: Tab,
    current: Tab,
    onTab: (Tab) -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector
) {
    NavigationBarItem(
        selected = current == item,
        onClick = { onTab(item) },
        icon = { Icon(icon, contentDescription = item.title) },
        label = { Text(item.title, style = MaterialTheme.typography.labelSmall) }
    )
}
