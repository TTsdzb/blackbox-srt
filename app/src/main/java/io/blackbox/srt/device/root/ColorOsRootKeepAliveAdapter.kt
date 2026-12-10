package io.blackbox.srt.device.root

/**
 * ColorOS / OPlus specific optional root fallback extensions.
 * Strictly non-destructive and fully reversible via [extraRevertCommands].
 */
class ColorOsRootKeepAliveAdapter : GenericRootKeepAliveAdapter() {
    override val id: String = "coloros15_root"

    override fun extraCommands(packageName: String, pid: Int): List<Pair<String, String>> = listOf(
        "cmd_deviceidle_whitelist" to "cmd deviceidle whitelist +$packageName",
        "appops_auto_start" to "cmd appops set $packageName AUTO_START allow",
        "oplus_hans_query" to "dumpsys activity hans | grep -i $packageName || true"
    )

    override fun extraRevertCommands(packageName: String): List<Pair<String, String>> = listOf(
        "revert_cmd_deviceidle_whitelist" to "cmd deviceidle whitelist -$packageName"
    )
}
