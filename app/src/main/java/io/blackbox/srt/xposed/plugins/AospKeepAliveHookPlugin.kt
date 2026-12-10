package io.blackbox.srt.xposed.plugins

import android.util.Log
import io.blackbox.srt.xposed.RomHookPlugin
import io.github.libxposed.api.XposedModule

/**
 * Pure in-memory `system_server` keep-alive plugin replacing `su` commands:
 * 1. Doze whitelist (`DeviceIdleController`)
 * 2. App Standby active bucket (`AppStandbyController`)
 * 3. LMKD / OOM adj clamping while actively streaming (`ProcessStateRecord.setCurAdj`)
 *
 * All hooks are strictly gated to [targetAppPackages] and require zero disk/database writes.
 */
class AospKeepAliveHookPlugin : RomHookPlugin {
    override val id: String = "aosp_inmemory_keepalive"

    override fun shouldApply(classLoader: ClassLoader): Boolean = true

    override fun hookSystemServer(
        module: XposedModule,
        classLoader: ClassLoader,
        targetAppPackages: Set<String>,
        isProtectionActive: () -> Boolean,
        isStreamOomProtectionActive: () -> Boolean
    ): Int {
        var hooked = 0
        hooked += hookDozeWhitelist(module, classLoader, targetAppPackages, isProtectionActive)
        hooked += hookAppStandby(module, classLoader, targetAppPackages, isProtectionActive)
        hooked += hookProcessAdj(module, classLoader, targetAppPackages, isStreamOomProtectionActive)
        module.log(Log.INFO, "BlackBoxSRT", "[$id] Installed $hooked in-memory keep-alive hook(s)")
        return hooked
    }

    private fun hookDozeWhitelist(
        module: XposedModule,
        classLoader: ClassLoader,
        targetPackages: Set<String>,
        isProtectionActive: () -> Boolean
    ): Int {
        val controller = XposedReflectUtils.findClassOrNull(
            "com.android.server.DeviceIdleController",
            classLoader
        ) ?: return 0

        val methodNames = setOf(
            "isPowerSaveWhitelistAppInternal",
            "isPowerSaveWhitelistApp",
            "isPowerSaveWhitelistExceptIdleAppInternal"
        )

        var count = 0
        for (method in controller.declaredMethods) {
            if (method.name !in methodNames) continue
            if (method.returnType != Boolean::class.javaPrimitiveType &&
                method.returnType != Boolean::class.javaObjectType
            ) {
                continue
            }
            if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                    val orig = chain.proceed()
                    if (isProtectionActive() &&
                        XposedReflectUtils.extractPackageFromArgs(chain.args, targetPackages)
                    ) {
                        true
                    } else {
                        orig
                    }
                }
            ) {
                count++
            }
        }
        return count
    }

    private fun hookAppStandby(
        module: XposedModule,
        classLoader: ClassLoader,
        targetPackages: Set<String>,
        isProtectionActive: () -> Boolean
    ): Int {
        val standby = XposedReflectUtils.findClassOrNull(
            "com.android.server.usage.AppStandbyController",
            classLoader
        ) ?: return 0

        var count = 0
        for (method in standby.declaredMethods) {
            when (method.name) {
                "isAppIdleFiltered" -> {
                    if (method.returnType == Boolean::class.javaPrimitiveType ||
                        method.returnType == Boolean::class.javaObjectType
                    ) {
                        if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                                val orig = chain.proceed()
                                if (isProtectionActive() &&
                                    XposedReflectUtils.extractPackageFromArgs(chain.args, targetPackages)
                                ) {
                                    false
                                } else {
                                    orig
                                }
                            }
                        ) {
                            count++
                        }
                    }
                }

                "getAppStandbyBucket" -> {
                    if (method.returnType == Int::class.javaPrimitiveType ||
                        method.returnType == Int::class.javaObjectType
                    ) {
                        if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                                val orig = chain.proceed()
                                if (isProtectionActive() &&
                                    XposedReflectUtils.extractPackageFromArgs(chain.args, targetPackages)
                                ) {
                                    STANDBY_BUCKET_ACTIVE
                                } else {
                                    orig
                                }
                            }
                        ) {
                            count++
                        }
                    }
                }
            }
        }
        return count
    }

    private fun hookProcessAdj(
        module: XposedModule,
        classLoader: ClassLoader,
        targetPackages: Set<String>,
        isStreamOomProtectionActive: () -> Boolean
    ): Int {
        val candidateClasses = listOf(
            "com.android.server.am.ProcessStateRecord",
            "com.android.server.am.ProcessRecord"
        )
        var count = 0
        for (className in candidateClasses) {
            val clazz = XposedReflectUtils.findClassOrNull(className, classLoader) ?: continue
            for (method in clazz.declaredMethods) {
                if (method.name != "setCurAdj") continue
                val params = method.parameterTypes
                if (params.size != 1 || params[0] != Int::class.javaPrimitiveType) continue
                if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                        val proposedAdj = chain.getArg(0) as? Int
                        if (proposedAdj != null &&
                            proposedAdj > PERSISTENT_SERVICE_ADJ &&
                            isStreamOomProtectionActive() &&
                            XposedReflectUtils.extractPackageFromProcessObject(
                                chain.thisObject,
                                targetPackages
                            )
                        ) {
                            chain.proceed(arrayOf<Any?>(PERSISTENT_SERVICE_ADJ))
                        } else {
                            chain.proceed()
                        }
                    }
                ) {
                    count++
                }
            }
        }
        return count
    }

    companion object {
        private const val STANDBY_BUCKET_ACTIVE = 10
        private const val PERSISTENT_SERVICE_ADJ = -700
    }
}
