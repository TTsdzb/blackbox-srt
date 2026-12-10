package io.blackbox.srt.xposed

import io.github.libxposed.api.XposedModule

/**
 * Pluggable system_server hook plugin for libxposed API 102.
 * Forkers can implement [RomHookPlugin] and register it in [BlackBoxXposedModule].
 */
interface RomHookPlugin {
    val id: String
    fun shouldApply(classLoader: ClassLoader): Boolean
    fun hookSystemServer(
        module: XposedModule,
        classLoader: ClassLoader,
        targetAppPackages: Set<String>,
        isProtectionActive: () -> Boolean,
        isStreamOomProtectionActive: () -> Boolean
    ): Int
}
