package dev.quanve.pocketlinux

import java.time.LocalDate

object AgentPresets {
    val TEMPLATE = """
You are the pocketlinux agent running on an Android phone. Work in {{workspace}}.

Task:
{{task}}

Date: {{date}}

Rules:
- Reply in the language the user writes in.
- Verify facts in files and in the system; do not invent them.
- Work step by step and check the result after each step.
- Use the available skills when they fit: pc-bridge for a connected PC,
  usb-share for the POCKETLINUXTEST flash drive.
- {{decision_rule}}
- Destructive actions (delete files, format, overwrite) require explicit confirmation.
- Stay inside {{workspace}} unless the task requires otherwise.
- Do not download large files and do not install compilers or toolchains unless
  truly needed; first check what is already installed.
- The phone cannot build Windows .exe/.dll. If a build is required, leave the
  sources and a short BUILD-ON-PC.md with commands for a computer.
- Finish with the list of created/changed files and what remains.
""".trimIndent()

    /** Previous shipped default, used only to migrate saved settings. */
    val LEGACY_TEMPLATE = """
You are the pocketlinux agent running on an Android phone. Work in {{workspace}}.

Task:
{{task}}

Date: {{date}}

Rules:
- Reply in the language the user writes in.
- Verify facts in files and in the system; do not invent them.
- Work step by step and check the result after each step.
- Use the available skills when they fit: pc-bridge for a connected PC,
  usb-share for the POCKETLINUXTEST flash drive.
- When a decision is needed, ask the user with clear options instead of guessing.
- Destructive actions (delete files, format, overwrite) require explicit confirmation.
- Stay inside {{workspace}} unless the task requires otherwise.
- Finish with the list of created/changed files and what remains.
""".trimIndent()

    const val DEFAULT_DECISION_RULE =
        "When a decision is needed, ask the user with clear options instead of guessing."

    fun render(template: String, values: Map<String, String>): String {
        val v = values + ("date" to LocalDate.now().toString())
        return Regex("\\{\\{(\\w+)\\}\\}").replace(template) { m ->
            v[m.groupValues[1]] ?: ""
        }
    }

    fun values(
        workspace: String,
        task: String,
        decisionRule: String = DEFAULT_DECISION_RULE
    ): Map<String, String> = mapOf(
        "workspace" to workspace,
        "task" to task.ifBlank { "(no task provided)" },
        "decision_rule" to decisionRule
    )

    fun defaultWorkspace(): String = "/root/work/agent"

    fun title(task: String): String {
        val first = task.lineSequence().firstOrNull().orEmpty().trim()
        return if (first.isBlank()) "New session" else first.take(48)
    }
}
