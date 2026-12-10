package io.blackbox.srt.device.root

import android.content.Context
import io.blackbox.srt.device.KeepAliveReport
import io.blackbox.srt.device.KeepAliveStepResult
import io.blackbox.srt.device.RootKeepAliveAdapter

/**
 * Optional fallback root keep-alive strategy for devices without LSPosed API 102.
 *
 * Every command is strictly scoped to [packageName] / current [pid], non-destructive,
 * and fully reversible via [revert].
 */
open class GenericRootKeepAliveAdapter : RootKeepAliveAdapter {
    override val id: String = "generic_root"

    protected open fun extraCommands(packageName: String, pid: Int): List<Pair<String, String>> =
        emptyList()

    protected open fun extraRevertCommands(packageName: String): List<Pair<String, String>> =
        emptyList()

    override suspend fun apply(
        context: Context,
        packageName: String,
        pid: Int
    ): KeepAliveReport {
        if (!RootShell.isRootAvailable()) {
            return KeepAliveReport(
                adapterId = id,
                rootAvailable = false,
                steps = listOf(KeepAliveStepResult("su_check", false, "Root (su) unavailable"))
            )
        }

        val commands = mutableListOf(
            // Process-local only: resets automatically when process exits
            "oom_score_adj" to "echo -900 > /proc/$pid/oom_score_adj",
            // Reversible via: dumpsys deviceidle whitelist -<pkg>
            "deviceidle_whitelist" to "dumpsys deviceidle whitelist +$packageName",
            // Reversible via: am set-standby-bucket <pkg> working_set
            "standby_bucket_active" to "am set-standby-bucket $packageName active",
            // Reversible via: cmd appops reset <pkg>
            "appops_run_in_bg" to "cmd appops set $packageName RUN_IN_BACKGROUND allow",
            "appops_run_any_in_bg" to "cmd appops set $packageName RUN_ANY_IN_BACKGROUND allow"
        )
        commands.addAll(extraCommands(packageName, pid))

        return executeCommands(commands)
    }

    override suspend fun verify(
        context: Context,
        packageName: String,
        pid: Int
    ): KeepAliveReport {
        if (!RootShell.isRootAvailable()) {
            return KeepAliveReport(
                adapterId = id,
                rootAvailable = false,
                steps = listOf(KeepAliveStepResult("su_check", false, "Root (su) unavailable"))
            )
        }
        val oomRes = RootShell.exec("cat /proc/$pid/oom_score_adj")
        val dozeRes = RootShell.exec("dumpsys deviceidle whitelist | grep $packageName")
        val bucketRes = RootShell.exec("am get-standby-bucket $packageName")
        return KeepAliveReport(
            adapterId = id,
            rootAvailable = true,
            steps = listOf(
                KeepAliveStepResult(
                    "oom_score_adj",
                    oomRes.isSuccess && oomRes.stdout.toIntOrNull()?.let { it < 0 } == true,
                    oomRes.stdout.ifEmpty { oomRes.stderr }
                ),
                KeepAliveStepResult(
                    "deviceidle_whitelist",
                    dozeRes.isSuccess && dozeRes.stdout.contains(packageName),
                    dozeRes.stdout.ifEmpty { "not whitelisted" }
                ),
                KeepAliveStepResult(
                    "standby_bucket",
                    bucketRes.isSuccess,
                    bucketRes.stdout.ifEmpty { bucketRes.stderr }
                )
            )
        )
    }

    override suspend fun revert(context: Context, packageName: String): KeepAliveReport {
        if (!RootShell.isRootAvailable()) {
            return KeepAliveReport(
                adapterId = id,
                rootAvailable = false,
                steps = listOf(KeepAliveStepResult("su_check", false, "Root (su) unavailable"))
            )
        }

        val commands = mutableListOf(
            "revert_deviceidle_whitelist" to "dumpsys deviceidle whitelist -$packageName",
            "revert_standby_bucket" to "am set-standby-bucket $packageName working_set",
            "revert_appops" to "cmd appops reset $packageName"
        )
        commands.addAll(extraRevertCommands(packageName))

        return executeCommands(commands)
    }

    private suspend fun executeCommands(commands: List<Pair<String, String>>): KeepAliveReport {
        val results = commands.map { (name, cmd) ->
            val res = RootShell.exec(cmd)
            val detail = when {
                res.isSuccess && res.stdout.isNotEmpty() -> res.stdout
                res.isSuccess -> "OK"
                else -> res.stderr.ifEmpty { res.stdout.ifEmpty { "exit=${res.exitCode}" } }
            }
            KeepAliveStepResult(name = name, success = res.isSuccess, detail = detail)
        }
        return KeepAliveReport(adapterId = id, rootAvailable = true, steps = results)
    }
}
