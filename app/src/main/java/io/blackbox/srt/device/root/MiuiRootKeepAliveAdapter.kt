package io.blackbox.srt.device.root

import android.content.Context
import io.blackbox.srt.device.KeepAliveReport
import io.blackbox.srt.device.KeepAliveStepResult

/**
 * MIUI 14 / HyperOS optional root fallback extensions.
 *
 * Verified against Xiaomi Pad 6 Pro (`liuqin` / `23046RP50C`, MIUI 14 `V140`, Android 13):
 * - MIUI `AUTO_START` AppOps op is numeric `10008` (`cmd appops set <pkg> 10008 allow`;
 *   the symbolic string `AUTO_START` is rejected with `Unknown operation string`).
 * - `cmd deviceidle whitelist +<pkg>` and `dumpsys ProcessManager` are supported and
 *   strictly reversible via [extraRevertCommands].
 */
class MiuiRootKeepAliveAdapter : GenericRootKeepAliveAdapter() {
    override val id: String = "miui_hyperos_root"

    override fun extraCommands(packageName: String, pid: Int): List<Pair<String, String>> = listOf(
        "cmd_deviceidle_whitelist" to "cmd deviceidle whitelist +$packageName",
        // MIUI OP_AUTO_START = 10008 (verified in AutoStartManagerService / ProcessManagerService)
        "appops_miui_auto_start" to "cmd appops set $packageName 10008 allow",
        "miui_process_manager_query" to "dumpsys ProcessManager | grep -i $packageName || true"
    )

    override fun extraRevertCommands(packageName: String): List<Pair<String, String>> = listOf(
        "revert_cmd_deviceidle_whitelist" to "cmd deviceidle whitelist -$packageName",
        "revert_appops_miui_auto_start" to "cmd appops set $packageName 10008 default"
    )

    override suspend fun verify(
        context: Context,
        packageName: String,
        pid: Int
    ): KeepAliveReport {
        val base = super.verify(context, packageName, pid)
        if (!base.rootAvailable) return base
        val autoStartRes = RootShell.exec("cmd appops get $packageName 10008")
        val autoStartOk = autoStartRes.isSuccess && autoStartRes.stdout.contains("allow")
        val autoStartStep = KeepAliveStepResult(
            name = "appops_miui_auto_start",
            success = autoStartOk,
            detail = autoStartRes.stdout.ifEmpty { autoStartRes.stderr }
        )
        return base.copy(steps = base.steps + autoStartStep)
    }
}
