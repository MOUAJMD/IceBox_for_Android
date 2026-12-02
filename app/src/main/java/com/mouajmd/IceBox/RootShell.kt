package com.mouajmd.IceBox

import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.InputStreamReader

object RootShell {
    private const val HELPER_CONFIG_PATH = "/data/system/icebox_list.conf"
    private const val EOF_MARKER = "___ICEBOX_EOF___"

    private var process: Process? = null
    private var os: DataOutputStream? = null
    private var reader: BufferedReader? = null

    @Synchronized
    private fun ensureSession(): Boolean {
        val current = process
        if (current != null && os != null && reader != null) {
            try {
                current.exitValue()
                process = null
            } catch (_: IllegalThreadStateException) {
                return true
            }
        }
        return try {
            val p = Runtime.getRuntime().exec("su")
            process = p
            os = DataOutputStream(p.outputStream)
            reader = BufferedReader(InputStreamReader(p.inputStream))
            true
        } catch (_: Exception) {
            close()
            false
        }
    }

    @Synchronized
    fun exec(command: String): String {
        if (!ensureSession()) return ""
        return try {
            os?.writeBytes("$command\necho $EOF_MARKER\n")
            os?.flush()
            val sb = StringBuilder()
            while (true) {
                val line = reader?.readLine() ?: break
                if (line == EOF_MARKER) break
                sb.append(line).append('\n')
            }
            sb.toString().trim()
        } catch (_: Exception) {
            close()
            ""
        }
    }

    @Synchronized
    fun setAppEnabled(packageName: String, enabled: Boolean): Boolean {
        if (!ensureSession()) return false
        val cmd = if (enabled) "pm enable $packageName" else "pm disable $packageName"
        val out = exec("$cmd >/dev/null 2>&1; echo \$?")
        return out.lines().lastOrNull()?.trim() == "0"
    }

    fun freezeApp(packageName: String): Boolean = setAppEnabled(packageName, enabled = false)

    fun unfreezeApp(packageName: String): Boolean = setAppEnabled(packageName, enabled = true)

    @Synchronized
    fun freezeBatch(packageNames: List<String>): Boolean {
        if (packageNames.isEmpty()) return true
        if (!ensureSession()) return false
        val joined = packageNames.joinToString("; ") { "pm disable $it >/dev/null 2>&1" }
        val out = exec("$joined; echo 0")
        return out.lines().lastOrNull()?.trim() == "0"
    }

    @Synchronized
    fun syncHelperConfig(packages: Set<String>) {
        val content = packages.joinToString("\n")
        val cmd = if (content.isEmpty()) {
            ": > $HELPER_CONFIG_PATH && chmod 644 $HELPER_CONFIG_PATH"
        } else {
            "cat << 'CONF_EOF' > $HELPER_CONFIG_PATH\n$content\nCONF_EOF\nchmod 644 $HELPER_CONFIG_PATH"
        }
        exec(cmd)
    }

    @Synchronized
    fun close() {
        try {
            os?.writeBytes("exit\n")
            os?.flush()
            os?.close()
            reader?.close()
            process?.destroy()
        } catch (_: Exception) {
        } finally {
            os = null
            reader = null
            process = null
        }
    }
}
