package dev.quanve.pocketlinux

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentScreen(
    prefs: SharedPreferences,
    status: Status,
    onToast: (String) -> Unit
) {
    val scope = rememberCoroutineScope()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var serverOk by remember { mutableStateOf(false) }
    var serverLine by remember { mutableStateOf("checking server…") }
    var serverBusy by remember { mutableStateOf(false) }
    var sessions by remember { mutableStateOf<List<OpencodeApi.Session>>(emptyList()) }
    var sessionsError by remember { mutableStateOf("") }
    var selectedId by remember { mutableStateOf(prefs.getString("a_session", null)) }
    var selected by remember { mutableStateOf<OpencodeApi.Session?>(null) }
    var messages by remember { mutableStateOf<List<OpencodeApi.Message>>(emptyList()) }
    var forms by remember { mutableStateOf<List<OpencodeApi.FormInfo>>(emptyList()) }
    var permissions by remember { mutableStateOf<List<OpencodeApi.PermissionReq>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var chatError by remember { mutableStateOf("") }
    var models by remember { mutableStateOf<List<OpencodeApi.Model>>(emptyList()) }
    var showModels by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<OpencodeApi.Session?>(null) }
    var pinned by remember { mutableStateOf(prefs.getStringSet("a_pinned", emptySet()) ?: emptySet()) }
    var renameTarget by remember { mutableStateOf<OpencodeApi.Session?>(null) }
    var renameText by remember { mutableStateOf("") }

    var task by remember { mutableStateOf(prefs.getString("a_task", "") ?: "") }
    var workspace by remember {
        mutableStateOf(prefs.getString("a_workspace", null) ?: AgentPresets.defaultWorkspace())
    }
    var template by remember {
        mutableStateOf(
            prefs.getString("a_tpl_general", null)
                ?.takeIf { it != AgentPresets.LEGACY_TEMPLATE }
                ?: AgentPresets.TEMPLATE
        )
    }
    var model by remember {
        mutableStateOf(prefs.getString("a_model", OpencodeApi.DEFAULT_MODEL) ?: OpencodeApi.DEFAULT_MODEL)
    }
    var auto by remember { mutableStateOf(prefs.getBoolean("a_auto", true)) }
    var advanced by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var plugins by remember { mutableStateOf<List<AppPlugin>>(emptyList()) }
    var pluginOn by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }

    fun save() {
        prefs.edit()
            .putString("a_task", task)
            .putString("a_workspace", workspace)
            .putString("a_tpl_general", template)
            .putString("a_model", model)
            .putBoolean("a_auto", auto)
            .apply()
    }

    fun defaultWs(): String = workspace.trim().ifBlank { AgentPresets.defaultWorkspace() }

    fun pluginEnabled(p: AppPlugin): Boolean = pluginOn[p.id] == true

    fun buildPromptNow(): String {
        val rule = plugins.firstOrNull { pluginEnabled(it) && it.toggle?.decisionRule?.isNotBlank() == true }
            ?.toggle?.decisionRule
        return AgentPresets.render(
            template,
            AgentPresets.values(
                workspace = defaultWs(),
                task = task,
                decisionRule = rule ?: AgentPresets.DEFAULT_DECISION_RULE
            )
        )
    }

    fun setPlugin(p: AppPlugin, on: Boolean) {
        pluginOn = pluginOn + (p.id to on)
        prefs.edit().putBoolean("plugin_${p.id}_on", on).apply()
        val t = p.toggle
        val id = selectedId
        if (t == null || id == null || !serverOk) {
            onToast("${p.name}: ${if (on) "on" else "off"}")
            return
        }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (on) {
                        OpencodeApi.setInstruction(id, p.instructionKey, t.instruction)
                    } else {
                        OpencodeApi.deleteInstruction(id, p.instructionKey)
                    }
                }
                onToast("${p.name}: ${if (on) "on" else "off"}")
            } catch (e: Exception) {
                onToast("${p.name}: ${e.message}")
            }
        }
    }

    fun select(id: String, s: OpencodeApi.Session? = null) {
        selectedId = id
        selected = s
        messages = emptyList()
        forms = emptyList()
        permissions = emptyList()
        chatError = ""
        prefs.edit().putString("a_session", id).apply()
    }

    suspend fun loadSessionsNow() {
        try {
            val list = withContext(Dispatchers.IO) { OpencodeApi.sessions() }
            sessions = list
            sessionsError = ""
            // The remembered session may have been deleted from another device or
            // from SESSIONS; do not keep a ghost selection in CHAT.
            if (selectedId != null && list.none { it.id == selectedId }) {
                selectedId = null
                selected = null
                messages = emptyList()
                forms = emptyList()
                permissions = emptyList()
                prefs.edit().remove("a_session").apply()
            }
        } catch (e: Exception) {
            sessionsError = "sessions: ${e.message}"
            onToast("sessions: ${e.message}")
        }
    }

    fun reloadSessions() {
        scope.launch {
            loading = true
            loadSessionsNow()
            loading = false
        }
    }

    fun ensureServer(autoStart: Boolean) {
        scope.launch {
            serverBusy = true
            val st = if (autoStart) {
                withContext(Dispatchers.IO) { OpencodeApi.ensureServer() }
            } else {
                val i = withContext(Dispatchers.IO) { OpencodeApi.info() }
                if (i != null) OpencodeApi.ServerState(true, "opencode ${i.version} · pid ${i.pid}")
                else OpencodeApi.ServerState(false, "server is not running")
            }
            serverOk = st.ok
            serverLine = st.text
            if (st.ok) {
                loadSessionsNow()
                selectedId?.let { id ->
                    selected = withContext(Dispatchers.IO) {
                        runCatching { OpencodeApi.session(id) }.getOrNull()
                    }
                }
            }
            serverBusy = false
        }
    }

    fun startServer() {
        scope.launch {
            serverBusy = true
            val st = withContext(Dispatchers.IO) { OpencodeApi.startServer() }
            serverOk = st.ok
            serverLine = st.text
            if (st.ok) loadSessionsNow()
            serverBusy = false
        }
    }

    fun stopServer() {
        scope.launch {
            serverBusy = true
            val st = withContext(Dispatchers.IO) { OpencodeApi.stopServer() }
            serverOk = !st.ok
            serverLine = st.text
            if (st.ok) chatError = ""
            serverBusy = false
        }
    }

    fun createAndPrompt(title: String, promptText: String?, directory: String) {
        val dir = directory.trim()
        scope.launch {
            loading = true
            try {
                val s = withContext(Dispatchers.IO) {
                    val st = OpencodeApi.ensureServer()
                    if (!st.ok) throw OpencodeApi.ApiException(st.text)
                    OpencodeApi.ensureWorkspace(dir)
                    OpencodeApi.createSession(title, dir, model, auto)
                }
                serverOk = true
                serverLine = "opencode · running"
                sessions = withContext(Dispatchers.IO) { OpencodeApi.sessions() }
                var prompt = promptText
                val fallback = mutableListOf<String>()
                val active = plugins.filter { pluginEnabled(it) && it.toggle != null }
                if (active.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        active.forEach { p ->
                            val t = p.toggle ?: return@forEach
                            val ok = runCatching {
                                OpencodeApi.setInstruction(s.id, p.instructionKey, t.instruction)
                            }.isSuccess
                            if (!ok) fallback += t.instruction
                        }
                    }
                    // Fallback for servers without the instructions API: put the rules
                    // into the first message so the agent still gets them.
                    if (fallback.isNotEmpty() && !prompt.isNullOrBlank()) {
                        prompt = fallback.joinToString("\n\n") + "\n\n" + prompt
                    }
                }
                select(s.id, s)
                if (!prompt.isNullOrBlank()) {
                    sending = true
                    try {
                        withContext(Dispatchers.IO) { OpencodeApi.prompt(s.id, prompt!!) }
                    } finally {
                        sending = false
                    }
                }
                task = ""
                save()
                tab = 0
                onToast("session created")
            } catch (e: Exception) {
                onToast("create: ${e.message}")
            } finally {
                loading = false
            }
        }
    }

    fun sendInput() {
        val text = input.trim()
        if (text.isBlank()) return
        if (!serverOk) {
            onToast("agent is off — press START")
            return
        }
        val id = selectedId ?: run {
            onToast("create a session first")
            return
        }
        scope.launch {
            sending = true
            try {
                withContext(Dispatchers.IO) {
                    // Make the toggle effective even for a session created before it
                    // was enabled. PUT is idempotent.
                    plugins.filter { pluginEnabled(it) && it.toggle != null }.forEach { p ->
                        val t = p.toggle ?: return@forEach
                        runCatching { OpencodeApi.setInstruction(id, p.instructionKey, t.instruction) }
                    }
                    OpencodeApi.prompt(id, text)
                }
                input = ""
                messages = withContext(Dispatchers.IO) { OpencodeApi.messages(id) }
                chatError = ""
            } catch (e: Exception) {
                onToast("send: ${e.message}")
                chatError = e.message ?: "send failed"
            } finally {
                sending = false
            }
        }
    }

    fun interrupt() {
        val id = selectedId ?: return
        scope.launch {
            try {
                withContext(Dispatchers.IO) { OpencodeApi.interrupt(id) }
                onToast("stopped")
            } catch (e: Exception) {
                onToast("interrupt: ${e.message}")
            }
        }
    }

    fun deleteSession(s: OpencodeApi.Session) {
        scope.launch {
            val previous = sessions
            sessions = sessions.filterNot { it.id == s.id }
            if (selectedId == s.id) {
                selectedId = null
                selected = null
                messages = emptyList()
                forms = emptyList()
                permissions = emptyList()
                prefs.edit().remove("a_session").apply()
            }
            try {
                withContext(Dispatchers.IO) { OpencodeApi.deleteSession(s.id) }
            } catch (e: Exception) {
                sessions = previous
                sessionsError = "delete: ${e.message}"
                onToast("delete: ${e.message}")
                return@launch
            }
            try {
                sessions = withContext(Dispatchers.IO) { OpencodeApi.sessions() }
                sessionsError = ""
            } catch (_: Exception) {
                // optimistic removal is enough; the next REFRESH will retry
            }
            onToast("session deleted")
        }
    }

    fun loadModels() {
        scope.launch {
            try {
                models = withContext(Dispatchers.IO) { OpencodeApi.models(defaultWs()) }
                showModels = true
                if (models.isEmpty()) onToast("no models received")
            } catch (e: Exception) {
                onToast("models: ${e.message}")
            }
        }
    }

    fun togglePin(id: String) {
        val next = if (id in pinned) pinned - id else pinned + id
        pinned = next
        prefs.edit().putStringSet("a_pinned", next).apply()
    }

    fun renameSessionNow(s: OpencodeApi.Session, title: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { OpencodeApi.renameSession(s.id, title) }
                sessions = withContext(Dispatchers.IO) { OpencodeApi.sessions() }
                if (selectedId == s.id) {
                    selected = withContext(Dispatchers.IO) {
                        runCatching { OpencodeApi.session(s.id) }.getOrNull()
                    }
                }
                onToast("session renamed")
            } catch (e: Exception) {
                onToast("rename: ${e.message}")
            }
        }
    }

    fun replyForm(formId: String, answer: Map<String, Any?>) {
        val id = selectedId ?: return
        scope.launch {
            try {
                withContext(Dispatchers.IO) { OpencodeApi.replyForm(id, formId, answer) }
                forms = withContext(Dispatchers.IO) { OpencodeApi.forms(id) }
            } catch (e: Exception) {
                onToast("answer: ${e.message}")
            }
        }
    }

    fun replyPermission(requestId: String, decision: String) {
        val id = selectedId ?: return
        scope.launch {
            try {
                withContext(Dispatchers.IO) { OpencodeApi.replyPermission(id, requestId, decision) }
                permissions = withContext(Dispatchers.IO) { OpencodeApi.permissions(id) }
            } catch (e: Exception) {
                onToast("permission: ${e.message}")
            }
        }
    }

    LaunchedEffect(status.agent) {
        when (status.agent) {
            "running" -> {
                serverOk = true
                serverLine = "opencode · running"
                loadSessionsNow()
            }
            "stopped" -> {
                serverOk = false
                serverLine = "agent is off"
            }
        }
    }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) { AppPlugins.load(context) }
        plugins = loaded
        pluginOn = loaded.mapNotNull { p ->
            p.toggle?.let { t ->
                p.id to prefs.getBoolean("plugin_${p.id}_on", t.default)
            }
        }.toMap()
    }

    LaunchedEffect(selectedId, serverOk) {
        val id = selectedId ?: return@LaunchedEffect
        if (!serverOk) return@LaunchedEffect
        while (true) {
            try {
                val data = withContext(Dispatchers.IO) {
                    Quad(
                        OpencodeApi.messages(id),
                        runCatching { OpencodeApi.session(id) }.getOrNull(),
                        runCatching { OpencodeApi.forms(id) }.getOrDefault(emptyList()),
                        runCatching { OpencodeApi.permissions(id) }.getOrDefault(emptyList())
                    )
                }
                messages = data.messages
                data.session?.let { selected = it }
                forms = data.forms
                permissions = data.permissions
                chatError = ""
            } catch (e: Exception) {
                chatError = e.message ?: "error"
            }
            val working = sending || selected?.busy == true ||
                forms.isNotEmpty() || permissions.isNotEmpty()
            delay(if (working) 1_500 else 5_000)
        }
    }

    val busy = selected?.busy == true || sending
    val orderedSessions = sessions.sortedWith(
        compareByDescending<OpencodeApi.Session> { it.id in pinned }
            .thenByDescending { it.updated }
    )

    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            listOf("CHAT", "NEW", "SESSIONS", "SHARE").forEachIndexed { i, label ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .clickable { tab = i },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        fontSize = 10.sp,
                        maxLines = 1,
                        softWrap = false,
                        fontWeight = if (tab == i) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }

        if (tab <= 2) {
            AgentBar(
                on = serverOk,
                busy = serverBusy,
                plugins = plugins,
                pluginOn = pluginOn,
                onToggle = { if (serverOk) stopServer() else startServer() },
                onPlugin = { p, on -> setPlugin(p, on) }
            )
        }

        when (tab) {
            0 -> {
                if (selectedId == null) {
                    Column(
                        Modifier.fillMaxSize().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SectionCard {
                            Text(
                                if (serverOk) "Start a session" else "The coding agent is off",
                                style = MaterialTheme.typography.headlineSmall
                            )
                            InfoText(
                                if (serverOk) {
                                    "Create a session with a task, then chat with the agent " +
                                        "in this tab. Existing sessions stay on the phone."
                                } else {
                                    "Start the local opencode server to create sessions and " +
                                        "work with the agent. It runs only on this phone."
                                }
                            )
                            if (serverOk) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PrimaryButton("New session", { tab = 1 }, Modifier.weight(1f))
                                    SecondaryButton("Sessions", { tab = 2 }, Modifier.weight(1f))
                                }
                            } else {
                                PrimaryButton(
                                    if (serverBusy) "Starting…" else "Start agent",
                                    { startServer() },
                                    Modifier.fillMaxWidth(),
                                    enabled = !serverBusy
                                )
                            }
                        }
                        if (chatError.isNotBlank()) {
                            SectionCard("Server") {
                                Text(chatError, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                                SecondaryButton("Start server", { ensureServer(true) }, Modifier.fillMaxWidth())
                            }
                        }
                    }
                } else {
                    val listState = rememberLazyListState()
                    var follow by remember { mutableStateOf(true) }
                    LaunchedEffect(listState) {
                        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }
                            .collect { (scrolling, canForward) ->
                                if (!scrolling && !canForward) follow = true
                                else if (scrolling && canForward) follow = false
                            }
                    }
                    LaunchedEffect(messages.size, forms.size, permissions.size) {
                        if (follow && (messages.isNotEmpty() || forms.isNotEmpty())) {
                            listState.animateScrollToItem(messages.size + forms.size + permissions.size)
                        }
                    }
                    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                        SessionHeader(
                            s = selected,
                            id = selectedId!!,
                            busy = busy,
                            pinned = selectedId in pinned,
                            onInterrupt = { interrupt() },
                            onPin = { togglePin(selectedId!!) },
                            onRename = {
                                val cur = selected ?: sessions.firstOrNull { it.id == selectedId }
                                if (cur != null) {
                                    renameTarget = cur
                                    renameText = cur.title
                                }
                            },
                            onDelete = {
                                val cur = selected ?: sessions.firstOrNull { it.id == selectedId }
                                if (cur != null) confirmDelete = cur
                            }
                        )
                        Spacer(Modifier.height(8.dp))
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            if (messages.isEmpty() && forms.isEmpty() && permissions.isEmpty()) {
                                item { InfoText("Write the first message below.") }
                            }
                            items(messages, key = { it.id }) { m -> MessageCard(m) }
                            items(permissions, key = { "p_" + it.id }) { p ->
                                PermissionCard(p) { decision -> replyPermission(p.id, decision) }
                            }
                            items(forms, key = { "f_" + it.id }) { f ->
                                FormCard(f) { answer -> replyForm(f.id, answer) }
                            }
                            item { Spacer(Modifier.height(4.dp)) }
                        }
                        if (chatError.isNotBlank()) {
                            Text(
                                chatError,
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 11.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                        ) {
                            Row(
                                Modifier.padding(8.dp),
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = input,
                                    onValueChange = { input = it },
                                    modifier = Modifier.weight(1f),
                                    placeholder = { Text("Message the agent…") },
                                    maxLines = 5
                                )
                                if (busy) {
                                    SecondaryButton("STOP", { interrupt() })
                                } else {
                                    PrimaryButton("SEND", { sendInput() })
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        SectionCard("New session") {
                            OutlinedTextField(
                                task, { task = it },
                                label = { Text("What should the agent do?") },
                                minLines = 5,
                                modifier = Modifier.fillMaxWidth()
                            )
                            InfoText("The agent keeps its files in ${defaultWs()}.")
                            plugins.forEach { p ->
                                p.action?.let { a ->
                                    SecondaryButton(a.label, {
                                        task = a.task
                                        if (a.enableToggle && p.toggle != null) setPlugin(p, true)
                                    }, Modifier.fillMaxWidth())
                                }
                            }
                            plugins.forEach { p ->
                                if (pluginEnabled(p)) {
                                    p.toggle?.hint?.takeIf { it.isNotBlank() }?.let { InfoText(it) }
                                }
                            }
                            PrimaryButton("START SESSION", {
                                save()
                                createAndPrompt(
                                    AgentPresets.title(task),
                                    buildPromptNow(),
                                    defaultWs()
                                )
                            }, Modifier.fillMaxWidth())
                        }
                    }
                    item {
                        TextButton(
                            onClick = { advanced = !advanced },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (advanced) "Hide advanced settings" else "Advanced settings") }
                    }
                    if (advanced) {
                        item {
                            SectionCard("Workspace") {
                                InfoText("Folder where the agent works. Change only if you need to.")
                                OutlinedTextField(
                                    workspace, { workspace = it; save() },
                                    label = { Text("folder") },
                                    singleLine = true,
                                    textStyle = androidx.compose.ui.text.TextStyle(
                                        fontFamily = FontFamily.Monospace, fontSize = 12.sp
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        item {
                            SectionCard("Prompt template") {
                                OutlinedTextField(
                                    template, {
                                        template = it
                                        prefs.edit().putString("a_tpl_general", it).apply()
                                    },
                                    minLines = 8,
                                    textStyle = androidx.compose.ui.text.TextStyle(
                                        fontFamily = FontFamily.Monospace, fontSize = 11.sp
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                InfoText("Placeholders: {{workspace}} {{task}} {{date}}")
                            }
                        }
                        item {
                            SectionCard("Model") {
                                Box {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedTextField(
                                            model, { model = it; save() },
                                            label = { Text("provider/model") }, singleLine = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                        SecondaryButton("MODELS", { loadModels() })
                                    }
                                    DropdownMenu(
                                        expanded = showModels,
                                        onDismissRequest = { showModels = false }
                                    ) {
                                        models.filter { it.enabled }.forEach { m ->
                                            DropdownMenuItem(
                                                text = { Text("${m.ref} · ${m.name}", fontSize = 12.sp) },
                                                onClick = {
                                                    model = m.ref
                                                    save()
                                                    showModels = false
                                                }
                                            )
                                        }
                                    }
                                }
                                FilterChip(
                                    selected = auto,
                                    onClick = { auto = !auto; save() },
                                    label = { Text("AUTO · allow tools without confirmation") }
                                )
                            }
                        }
                        item {
                            SectionCard("Server") {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        Modifier
                                            .size(10.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(
                                                if (serverOk) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.error
                                            )
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        serverLine,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PrimaryButton("START", { startServer() }, Modifier.weight(1f))
                                    SecondaryButton("STOP", { stopServer() }, Modifier.weight(1f))
                                    SecondaryButton("REFRESH", { ensureServer(false) }, Modifier.weight(1f))
                                }
                                InfoText("Runs on 127.0.0.1:4097. Password: ${OpencodeApi.PW_FILE}")
                            }
                        }
                    }
                }
            }

            2 -> {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "SESSIONS (${sessions.size})",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { reloadSessions() }) { Text("REFRESH") }
                        }
                        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (sessionsError.isNotBlank()) {
                            Text(
                                sessionsError,
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 11.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    item {
                        PrimaryButton("NEW SESSION", { tab = 1 }, Modifier.fillMaxWidth())
                    }
                    if (sessions.isEmpty() && !loading && serverOk) {
                        item { InfoText("No sessions yet.") }
                    } else if (!serverOk && sessions.isEmpty()) {
                        item { InfoText("Agent is off. Press START in the bar above.") }
                    }
                    items(orderedSessions, key = { it.id }) { s ->
                        SessionRow(
                            s = s,
                            selected = s.id == selectedId,
                            pinned = s.id in pinned,
                            onClick = {
                                select(s.id, s)
                                tab = 0
                            },
                            onPin = { togglePin(s.id) },
                            onDelete = { confirmDelete = s }
                        )
                    }
                }
            }

            3 -> SharePanel(
                prefs = prefs,
                workspace = defaultWs(),
                onToast = onToast
            )
        }
    }

    confirmDelete?.let { s ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete session?") },
            text = { Text(s.title) },
            confirmButton = {
                TextButton(onClick = {
                    deleteSession(s)
                    confirmDelete = null
                }) { Text("DELETE") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("CANCEL") }
            }
        )
    }

    renameTarget?.let { s ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename session") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val t = renameText.trim()
                    if (t.isNotBlank()) renameSessionNow(s, t)
                    renameTarget = null
                }) { Text("SAVE") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("CANCEL") }
            }
        )
    }
}

private data class Quad<A, B, C, D>(val messages: A, val session: B, val forms: C, val permissions: D)

private fun friendlyError(text: String): String {
    if (text.contains("Free usage limit", ignoreCase = true) ||
        text.contains("FreeUsageLimit", ignoreCase = true)
    ) {
        return text.trim() +
            "\n\nFree models are limited per public IP. Turn off the VPN (Mullvad) and use " +
            "mobile data, connect your own provider, or subscribe to OpenCode Go."
    }
    return text.trim()
}


@Composable
private fun AgentBar(
    on: Boolean,
    busy: Boolean,
    plugins: List<AppPlugin>,
    pluginOn: Map<String, Boolean>,
    onToggle: () -> Unit,
    onPlugin: (AppPlugin, Boolean) -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (on) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
            )
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    busy -> "working…"
                    on -> "Agent on"
                    else -> "Agent off"
                },
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            plugins.filter { it.toggle != null }.forEach { p ->
                val t = p.toggle ?: return@forEach
                val onPluginNow = pluginOn[p.id] == true
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (onPluginNow) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .clickable(enabled = !busy) { onPlugin(p, !onPluginNow) }
                ) {
                    Text(
                        if (onPluginNow) t.label else t.offLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (onPluginNow) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            TextButton(onClick = onToggle, enabled = !busy) {
                Text(
                    if (on) "STOP" else "START",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun SessionHeader(
    s: OpencodeApi.Session?,
    id: String,
    busy: Boolean,
    pinned: Boolean,
    onInterrupt: () -> Unit,
    onPin: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var open by remember(id) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (busy) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    (if (pinned) "★ " else "") + (s?.title ?: id),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    if (busy) "working" else "idle",
                    fontSize = 10.sp,
                    color = if (busy) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = { open = !open }) {
                    Text(if (open) "×" else "⋯", fontSize = 16.sp)
                }
            }
            if (open) {
                Text(
                    "${s?.directory ?: "?"} · ${s?.modelShort ?: "?"}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                HorizontalDivider(Modifier.padding(vertical = 2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onPin) { Text(if (pinned) "UNPIN" else "PIN", fontSize = 11.sp) }
                    TextButton(onClick = onRename) { Text("RENAME", fontSize = 11.sp) }
                    if (busy) TextButton(onClick = onInterrupt) { Text("STOP", fontSize = 11.sp) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDelete) {
                        Text("DEL", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionCard(p: OpencodeApi.PermissionReq, onReply: (String) -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("PERMISSION REQUEST", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(p.action.ifBlank { "request" }, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            if (p.resources.isNotEmpty()) {
                Text(
                    p.resources.joinToString("\n"),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PrimaryButton("ALLOW", { onReply("once") }, Modifier.weight(1f))
                SecondaryButton("ALWAYS", { onReply("always") }, Modifier.weight(1f))
                SecondaryButton("DENY", { onReply("reject") }, Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormCard(form: OpencodeApi.FormInfo, onSubmit: (Map<String, Any?>) -> Unit) {
    var answers by remember(form.id) {
        mutableStateOf<Map<String, Any?>>(
            form.fields.associate { f -> f.key to defaultAnswer(f) }
        )
    }
    var texts by remember(form.id) {
        mutableStateOf<Map<String, String>>(
            form.fields.associate { f ->
                f.key to when (val d = f.defaultValue) {
                    is String -> d
                    is Number -> d.toString()
                    else -> ""
                }
            }
        )
    }

    fun set(key: String, value: Any?) {
        answers = answers + (key to value)
    }

    fun submit() {
        val out = HashMap<String, Any?>()
        form.fields.forEach { f ->
            val v = when (f.type) {
                "number" -> texts[f.key]?.trim()?.toDoubleOrNull()
                "integer" -> texts[f.key]?.trim()?.toIntOrNull()
                "boolean" -> answers[f.key] as? Boolean
                "multiselect" -> answers[f.key] as? List<*>
                else -> if (f.options.isEmpty()) texts[f.key]?.trim() else answers[f.key]
            }
            if (v != null && v != "") out[f.key] = v
        }
        onSubmit(out)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("AGENT ASKS", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(form.title.ifBlank { "Choose an answer" }, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            form.fields.forEach { f ->
                if (f.title.isNotBlank()) Text(f.title, fontSize = 12.sp)
                if (f.description.isNotBlank()) InfoText(f.description)
                when {
                    f.type == "multiselect" -> {
                        val selected = (answers[f.key] as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            f.options.forEach { o ->
                                FilterChip(
                                    selected = o.value in selected,
                                    onClick = {
                                        set(
                                            f.key,
                                            if (o.value in selected) selected - o.value
                                            else selected + o.value
                                        )
                                    },
                                    label = { Text(o.label, fontSize = 11.sp) }
                                )
                            }
                        }
                    }
                    f.options.isNotEmpty() -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            f.options.forEach { o ->
                                FilterChip(
                                    selected = answers[f.key] == o.value,
                                    onClick = { set(f.key, o.value) },
                                    label = { Text(o.label, fontSize = 11.sp) }
                                )
                            }
                        }
                    }
                    f.type == "boolean" -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = answers[f.key] == true,
                                onClick = { set(f.key, true) },
                                label = { Text("Yes") }
                            )
                            FilterChip(
                                selected = answers[f.key] == false,
                                onClick = { set(f.key, false) },
                                label = { Text("No") }
                            )
                        }
                    }
                    else -> {
                        OutlinedTextField(
                            value = texts[f.key] ?: "",
                            onValueChange = { texts = texts + (f.key to it) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            PrimaryButton("SEND ANSWER", { submit() }, Modifier.fillMaxWidth())
        }
    }
}

private fun defaultAnswer(f: OpencodeApi.FormField): Any? {
    val d = f.defaultValue
    return when {
        d is JSONArray -> (0 until d.length()).map { d.optString(it) }
        d is Boolean -> d
        d is Number -> d.toString()
        d is String -> d
        f.type == "multiselect" -> emptyList<String>()
        else -> null
    }
}

@Composable
private fun MessageCard(m: OpencodeApi.Message) {
    when (m.type) {
        "user" -> Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("YOU", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                SelectionContainer {
                    Text(m.text, fontSize = 13.sp)
                }
            }
        }

        "assistant" -> Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("AGENT", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text(
                        m.model.substringAfter('/'),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (m.parts.isEmpty() && !m.completed) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("thinking…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                m.parts.forEach { PartView(it) }
                if (m.error.isNotBlank()) {
                    Text(
                        "error: ${friendlyError(m.error)}",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 11.sp
                    )
                }
            }
        }

        "idle" -> {
            val ok = m.outcome == "succeeded"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (ok) "✓ done" else "■ ${m.outcome.ifBlank { "finished" }}",
                    fontSize = 10.sp,
                    color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
                if (m.error.isNotBlank()) {
                    Text(
                        " · ${m.error}",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        "shell" -> Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SelectionContainer {
                    Text(
                        "$ ${m.command}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        softWrap = false,
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    )
                }
                if (m.shellOutput.isNotBlank()) {
                    SelectionContainer {
                        Text(
                            m.shellOutput.take(20000),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            softWrap = false,
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        )
                    }
                }
            }
        }

        "synthetic", "system" -> InfoText(m.text)
        else -> Unit
    }
}

@Composable
private fun PartView(p: OpencodeApi.Part) {
    when (p.type) {
        "text" -> SelectionContainer {
            Text(p.text, fontSize = 13.sp)
        }

        "reasoning" -> {
            var open by remember { mutableStateOf(false) }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    Modifier
                        .clickable { open = !open }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Thinking",
                            fontSize = 10.sp,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            if (open) "hide" else "show",
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (open) {
                        Spacer(Modifier.height(4.dp))
                        SelectionContainer {
                            Text(
                                p.text,
                                fontSize = 11.sp,
                                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        "tool" -> {
            var open by remember { mutableStateOf(false) }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    Modifier
                        .clickable { open = !open }
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "⚙ ${p.name.ifBlank { "tool" }}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            p.status,
                            fontSize = 9.sp,
                            color = when (p.status) {
                                "completed" -> MaterialTheme.colorScheme.primary
                                "error" -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    if (p.detail.isNotBlank()) {
                        Text(
                            p.detail,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (open) 20 else 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (p.error.isNotBlank()) {
                        Text(p.error, fontSize = 10.sp, color = MaterialTheme.colorScheme.error)
                    }
                    if (open && p.text.isNotBlank()) {
                        SelectionContainer {
                            Text(
                                p.text,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionRow(
    s: OpencodeApi.Session,
    selected: Boolean,
    pinned: Boolean,
    onClick: () -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    (if (pinned) "★ " else "") + s.title,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    OpencodeApi.formatTime(s.updated) + " · " + s.modelShort,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    if (s.busy) "running" else "idle",
                    fontSize = 9.sp,
                    color = if (s.busy) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onPin) {
                        Text(if (pinned) "★" else "☆", fontSize = 14.sp)
                    }
                    TextButton(onClick = onDelete) {
                        Text("DEL", fontSize = 10.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
