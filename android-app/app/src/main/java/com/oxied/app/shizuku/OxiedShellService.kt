package com.oxied.app.shizuku

import androidx.annotation.Keep
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

@Keep
class OxiedShellService @Keep constructor() : IOxiedShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun execCommand(args: Array<String>?): String {
        if (args.isNullOrEmpty()) {
            return formatResult(-1, "", "Empty command arguments")
        }

        return try {
            val process = ProcessBuilder(*args).start()
            var stdoutText = ""
            var stderrText = ""

            val stdoutThread = Thread {
                stdoutText = try {
                    process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } catch (_: Throwable) {
                    ""
                }
            }.apply { isDaemon = true; start() }

            val stderrThread = Thread {
                stderrText = try {
                    process.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } catch (_: Throwable) {
                    ""
                }
            }.apply { isDaemon = true; start() }

            val finished = process.waitFor(25, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                stdoutThread.join(1000)
                stderrThread.join(1000)
                val timeoutMsg = if (stderrText.isBlank()) {
                    "Command timed out after 25s"
                } else {
                    "$stderrText\nCommand timed out after 25s"
                }
                return formatResult(-1, stdoutText, timeoutMsg)
            }

            stdoutThread.join(1000)
            stderrThread.join(1000)
            formatResult(process.exitValue(), stdoutText, stderrText)
        } catch (t: Throwable) {
            formatResult(-1, "", t.message ?: t.javaClass.simpleName)
        }
    }

    private fun formatResult(exitCode: Int, stdout: String, stderr: String): String {
        return JSONObject().apply {
            put("exit_code", exitCode)
            put("stdout", stdout)
            put("stderr", stderr)
        }.toString()
    }
}
