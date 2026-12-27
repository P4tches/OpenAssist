package dev.openassist.core.shell

import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean
)

/**
 * Runs shell commands as the app's own UID via /system/bin/sh -c.
 * No root or elevated permissions; access is limited by the Android app sandbox.
 * Each conversation gets its own working directory under workspacesRoot (a soft
 * workspace jail: cwd/HOME/TMPDIR are scoped per conversation, but absolute paths
 * can still reach the rest of the app sandbox).
 */
class ShellExecutor(
    private val workspacesRoot: File
) {
    private val shellPath: String =
        if (File("/system/bin/sh").exists()) "/system/bin/sh" else "/bin/sh"

    fun workspaceFor(conversationId: String?): File {
        val safe = conversationId
            ?.replace(Regex("[^A-Za-z0-9_-]"), "_")
            ?.take(80)
            ?.takeIf { it.isNotBlank() }
            ?: "default"
        return File(workspacesRoot, safe)
    }

    fun deleteWorkspace(conversationId: String) {
        runCatching { workspaceFor(conversationId).deleteRecursively() }
    }

    fun deleteAllWorkspaces() {
        runCatching {
            workspacesRoot.listFiles()?.forEach { dir ->
                runCatching { dir.deleteRecursively() }
            }
        }
    }

    suspend fun run(
        command: String,
        conversationId: String? = null,
        timeoutMs: Long = 30_000L,
        maxOutputChars: Int = 12_000
    ): ShellResult = withContext(Dispatchers.IO) {
        val workingDir = workspaceFor(conversationId)
        val tempDir = File(workingDir, ".tmp")
        workingDir.mkdirs()
        tempDir.mkdirs()
        val process = try {
            ProcessBuilder(shellPath, "-c", command)
                .directory(workingDir)
                .apply {
                    environment()["HOME"] = workingDir.absolutePath
                    environment()["TMPDIR"] = tempDir.absolutePath
                    environment()["OPENASSIST_WORKSPACE"] = workingDir.absolutePath
                }
                .start()
        } catch (e: Exception) {
            return@withContext ShellResult(
                exitCode = -1,
                stdout = "",
                stderr = e.message ?: "Failed to start shell",
                timedOut = false
            )
        }

        val handle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) {
                runCatching { process.destroyForcibly() }
            }
        }

        try {
            coroutineScope {
                val stdout = async(Dispatchers.IO) {
                    readLimited(process.inputStream, maxOutputChars)
                }
                val stderr = async(Dispatchers.IO) {
                    readLimited(process.errorStream, maxOutputChars)
                }
                val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                val timedOut = !finished
                if (timedOut) {
                    process.destroyForcibly()
                    runCatching { process.outputStream.close() }
                    runCatching { process.inputStream.close() }
                    runCatching { process.errorStream.close() }
                    process.waitFor(2, TimeUnit.SECONDS)
                }
                val out = if (timedOut) {
                    withTimeoutOrNull(1_000L) { stdout.await() }.orEmpty().also { stdout.cancel() }
                } else {
                    stdout.await()
                }
                val err = if (timedOut) {
                    withTimeoutOrNull(1_000L) { stderr.await() }.orEmpty().also { stderr.cancel() }
                } else {
                    stderr.await()
                }
                ShellResult(
                    exitCode = if (timedOut) -1 else process.exitValue(),
                    stdout = out,
                    stderr = err,
                    timedOut = timedOut
                )
            }
        } catch (e: CancellationException) {
            runCatching { process.destroyForcibly() }
            throw e
        } catch (e: Exception) {
            runCatching { process.destroyForcibly() }
            ShellResult(-1, "", e.message ?: "Command failed", false)
        } finally {
            handle.dispose()
        }
    }

    private fun readLimited(stream: InputStream, maxChars: Int): String {
        val sb = StringBuilder()
        var truncated = false
        try {
            stream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(2048)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (sb.length < maxChars) {
                        val remaining = maxChars - sb.length
                        if (count <= remaining) {
                            sb.append(buffer, 0, count)
                        } else {
                            sb.append(buffer, 0, remaining)
                            truncated = true
                        }
                    } else {
                        truncated = true
                    }
                }
            }
        } catch (_: Exception) {
        }
        if (truncated) sb.append("\n[output truncated]")
        return sb.toString()
    }
}
