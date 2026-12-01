package dev.quanve.pocketlinux

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * One long-lived root shell instead of a new `su` process for every command.
 *
 * Every `su` invocation makes Magisk show "granted Superuser rights" and costs
 * a fork/exec, which was noticeable in the UI. A single shell is kept alive and
 * commands are framed with a marker line. If the shell dies it is restarted on
 * the next call.
 */
object RootShell {
    data class Out(val code: Int, val text: String)

    private val su: String =
        listOf("/system/xbin/su", "/system/bin/su", "/debug_ramdisk/su")
            .firstOrNull { File(it).canExecute() } ?: "su"

    val suPath: String get() = su

    private val lock = Any()
    private var proc: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null
    private var markerSeq = 0L

    private fun start(): Boolean {
        return try {
            val p = ProcessBuilder(su, "-mm", "-c", "sh").redirectErrorStream(true).start()
            proc = p
            writer = BufferedWriter(OutputStreamWriter(p.outputStream))
            reader = BufferedReader(InputStreamReader(p.inputStream))
            // Turn off prompts and echo so the framing stays clean.
            writer?.apply {
                write("PS1=''; PS2=''; set +e\n")
                flush()
            }
            true
        } catch (e: Exception) {
            stop()
            false
        }
    }

    private fun stop() {
        try { writer?.close() } catch (_: Exception) {}
        try { proc?.destroyForcibly() } catch (_: Exception) {}
        proc = null
        writer = null
        reader = null
    }

    private fun ensure(): Boolean {
        val p = proc
        if (p != null && p.isAlive && writer != null && reader != null) return true
        stop()
        return start()
    }

    fun run(command: String, timeoutSec: Long = 30): Out = runWithInput(command, null, timeoutSec)

    /**
     * Like [run], but hands every output line to [onLine] while the command is
     * still running. Used by the installer so the UI can show progress instead
     * of freezing for several minutes.
     */
    fun stream(command: String, timeoutSec: Long = 3600, onLine: (String) -> Unit): Out {
        synchronized(lock) {
            if (!ensure()) return Out(-1, "root error: cannot start su")
            val w = writer ?: return Out(-1, "root error: no shell")
            val r = reader ?: return Out(-1, "root error: no reader")
            val marker = "__PL_DONE_${markerSeq++}__"
            val sb = StringBuilder()
            return try {
                w.write(command)
                w.write("\n")
                w.write("printf '\\n$marker%s\\n' \"$?\"\n")
                w.flush()
                val deadline = System.currentTimeMillis() + timeoutSec * 1000
                var code = -1
                var done = false
                while (!done) {
                    if (r.ready()) {
                        val line = r.readLine() ?: break
                        if (line.startsWith(marker)) {
                            code = line.removePrefix(marker).trim().toIntOrNull() ?: -1
                            done = true
                        } else {
                            sb.append(line).append('\n')
                            runCatching { onLine(line) }
                        }
                    } else {
                        val p = proc
                        if (p == null || !p.isAlive) break
                        if (System.currentTimeMillis() > deadline) {
                            stop()
                            val partial = sb.toString().trimEnd()
                            return Out(-1, partial + "\n[timeout ${timeoutSec}s]")
                        }
                        Thread.sleep(15)
                    }
                }
                if (!done) {
                    stop()
                    Out(-1, sb.toString().trimEnd() + "\n[shell exited]")
                } else {
                    Out(code, sb.toString().trimEnd())
                }
            } catch (e: Exception) {
                stop()
                Out(-1, "root error: ${e.message}")
            }
        }
    }

    fun runWithInput(command: String, input: String?, timeoutSec: Long = 30): Out {
        if (input != null) {
            // The persistent shell has no separate stdin channel for payloads;
            // feed the data through a temporary here-document instead.
            val escaped = input.replace("'", "'\\''")
            return run("printf '%s' '$escaped' | $command", timeoutSec)
        }
        synchronized(lock) {
            if (!ensure()) return Out(-1, "root error: cannot start su")
            val w = writer ?: return Out(-1, "root error: no shell")
            val r = reader ?: return Out(-1, "root error: no reader")
            val marker = "__PL_DONE_${markerSeq++}__"
            val sb = StringBuilder()
            return try {
                w.write(command)
                w.write("\n")
                w.write("printf '\\n$marker%s\\n' \"$?\"\n")
                w.flush()
                val deadline = System.currentTimeMillis() + timeoutSec * 1000
                var code = -1
                var done = false
                while (!done) {
                    if (r.ready()) {
                        val line = r.readLine() ?: break
                        if (line.startsWith(marker)) {
                            code = line.removePrefix(marker).trim().toIntOrNull() ?: -1
                            done = true
                        } else {
                            sb.append(line).append('\n')
                        }
                    } else {
                        val p = proc
                        if (p == null || !p.isAlive) break
                        if (System.currentTimeMillis() > deadline) {
                            stop()
                            val partial = sb.toString().trimEnd()
                            return Out(-1, partial + "\n[timeout ${timeoutSec}s]")
                        }
                        Thread.sleep(10)
                    }
                }
                if (!done) {
                    stop()
                    Out(-1, sb.toString().trimEnd() + "\n[shell exited]")
                } else {
                    Out(code, sb.toString().trimEnd())
                }
            } catch (e: Exception) {
                stop()
                Out(-1, "root error: ${e.message}")
            }
        }
    }
}

fun shq(s: String): String = "'" + s.replace("'", "'\\''") + "'"
