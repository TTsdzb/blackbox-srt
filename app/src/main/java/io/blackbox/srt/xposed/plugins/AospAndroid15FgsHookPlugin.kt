package io.blackbox.srt.xposed.plugins

import android.util.Log
import io.blackbox.srt.xposed.RomHookPlugin
import io.github.libxposed.api.XposedModule

/**
 * Exempts only BlackBox packages from Android 14/15 background FGS while-in-use
 * restrictions (`camera` / `microphone` / `location` FGS types) in `system_server`.
 */
class AospAndroid15FgsHookPlugin : RomHookPlugin {
    override val id: String = "aosp_android15_fgs"

    override fun shouldApply(classLoader: ClassLoader): Boolean =
        XposedReflectUtils.findClassOrNull("com.android.server.am.ActiveServices", classLoader) != null

    override fun hookSystemServer(
        module: XposedModule,
        classLoader: ClassLoader,
        targetAppPackages: Set<String>,
        isProtectionActive: () -> Boolean,
        isStreamOomProtectionActive: () -> Boolean
    ): Int {
        val activeServicesClass = XposedReflectUtils.findClassOrNull(
            "com.android.server.am.ActiveServices",
            classLoader
        ) ?: return 0

        val targetMethods = setOf(
            "canStartForegroundServiceLocked",
            "shouldAllowFgsWhileInUsePermissionLocked",
            "isBgFgsRestrictionExempted"
        )

        var hooked = 0
        for (method in activeServicesClass.declaredMethods) {
            if (method.name !in targetMethods) continue
            if (method.returnType != Boolean::class.javaPrimitiveType &&
                method.returnType != Boolean::class.javaObjectType
            ) {
                continue
            }
            val ok = XposedReflectUtils.hookProtective(module, method, id) { chain ->
                val result = chain.proceed()
                if (isProtectionActive() &&
                    XposedReflectUtils.extractPackageFromArgs(chain.args, targetAppPackages)
                ) {
                    true
                } else {
                    result
                }
            }
            if (ok) hooked++
        }
        module.log(Log.INFO, "BlackBoxSRT", "[$id] Hooked $hooked ActiveServices method(s)")
        return hooked
    }
}
