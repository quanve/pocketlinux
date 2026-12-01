package dev.quanve.pocketlinux

import android.content.Context
import org.json.JSONObject

data class PluginToggle(
    val label: String,
    val offLabel: String,
    val default: Boolean,
    val instruction: String,
    val decisionRule: String,
    val hint: String
)

data class PluginAction(
    val label: String,
    val task: String,
    val enableToggle: Boolean
)

/**
 * An optional app plugin. Shell-only plugins (plugins/<name>/run) do not need an
 * app manifest; this model covers the UI part that lives in plugins/<name>/app/.
 */
data class AppPlugin(
    val id: String,
    val name: String,
    val description: String,
    val toggle: PluginToggle?,
    val action: PluginAction?
) {
    val instructionKey: String get() = "plugin.$id"
}

object AppPlugins {
    private const val ROOT = "plugins"
    private const val EXTERNAL = "/data/linux-test/plugins-ui"

    /**
     * Plugins come from two places:
     *  - assets packaged by the syncPluginUi Gradle task (plugins/<name>/app/);
     *  - /data/linux-test/plugins-ui/<name>/plugin.json on the phone.
     *
     * The external directory is read through the root shell, so a plugin can be
     * dropped in and picked up without rebuilding the APK. External definitions
     * win over packaged ones with the same id.
     */
    fun load(context: Context): List<AppPlugin> {
        val external = loadExternal()
        val externalIds = external.map { it.id }.toSet()
        val assets = context.assets
        val dirs = runCatching {
            assets.list(ROOT)?.toList().orEmpty()
        }.getOrDefault(emptyList())
        val packaged = dirs
            .filter { it !in externalIds }
            .mapNotNull { dir ->
                runCatching {
                    val raw = assets.open("$ROOT/$dir/plugin.json")
                        .bufferedReader().use { it.readText() }
                    parse(dir, raw) { file ->
                        assets.open("$ROOT/$dir/$file").bufferedReader().use { it.readText() }
                    }
                }.getOrNull()
            }
        return (external + packaged).sortedBy { it.id }
    }

    private fun loadExternal(): List<AppPlugin> {
        val listing = RootShell.run("ls -1 $EXTERNAL 2>/dev/null", 5).text
        if (listing.isBlank()) return emptyList()
        return listing.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith(".") }
            .mapNotNull { dir ->
                runCatching {
                    val base = "$EXTERNAL/$dir"
                    val raw = RootShell.run("cat '$base/plugin.json' 2>/dev/null", 5).text
                    if (raw.isBlank()) return@runCatching null
                    parse(dir, raw) { file ->
                        RootShell.run("cat '$base/$file' 2>/dev/null", 5).text
                    }
                }.getOrNull()
            }
            .toList()
    }

    private fun parse(dir: String, raw: String, readFile: (String) -> String): AppPlugin? {
        val o = JSONObject(raw)
        val id = o.optString("id").ifBlank { dir }
        val name = o.optString("name").ifBlank { id }
        val description = o.optString("description")

        val agent = o.optJSONObject("agent")
        val toggle = agent?.optJSONObject("toggle")?.let { t ->
            val file = t.optString("instruction")
            val text = if (file.isBlank()) "" else readFile(file).trim()
            if (text.isBlank()) {
                null
            } else {
                PluginToggle(
                    label = t.optString("label").ifBlank { name.uppercase() },
                    offLabel = t.optString("offLabel").ifBlank { "OFF" },
                    default = t.optBoolean("default", false),
                    instruction = text,
                    decisionRule = t.optString("decisionRule"),
                    hint = t.optString("hint")
                )
            }
        }

        val action = agent?.optJSONObject("newAction")?.let { a ->
            val label = a.optString("label")
            val task = a.optString("task")
            if (label.isBlank() || task.isBlank()) {
                null
            } else {
                PluginAction(
                    label = label,
                    task = task,
                    enableToggle = a.optBoolean("enableToggle", true)
                )
            }
        }

        return AppPlugin(id, name, description, toggle, action)
    }
}
