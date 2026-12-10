package io.blackbox.srt.device.root

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class RootResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String
) {
    val isSuccess: Boolean get() = exitCode == 0
}

/**
 * Executes privileged commands via `su -c` (compatible with SukiSU Ultra, KernelSU, Magisk).
 */
object RootShell {
    suspend fun isRootAvailable(): Boolean = withContext(Dispatchers.IO) {
        val res = exec("id", timeoutSeconds = 3)
        res.isSuccess && res.stdout.contains("uid=0")
    }

    suspend fun exec(command: String, timeoutSeconds: Long = 5): RootResult =
        withContext(Dispatchers.IO) {
            var process: Process? = null
            try {
                process = ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(false)
                    .start()
                val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    return@withContext RootResult(-1, "", "Command timed out after ${timeoutSeconds}s")
                }
                val out = process.inputStream.bufferedReader().use { it.readText() }.trim()
                val err = process.errorStream.bufferedReader().use { it.readText() }.trim()
                RootResult(process.exitValue(), out, err)
            } catch (t: Throwable) {
                process?.destroyForcibly()
                RootResult(-1, "", t.message ?: t.javaClass.simpleName)
            }
        }
}
