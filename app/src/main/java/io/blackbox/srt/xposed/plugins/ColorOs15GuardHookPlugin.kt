package io.blackbox.srt.xposed.plugins

import android.util.Log
import io.blackbox.srt.xposed.RomHookPlugin
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method

/**
 * ColorOS 15 / OPlus guard exemption strictly scoped to BlackBox packages.
 *
 * Hook points were verified against OnePlus Ace 3 ColorOS 15 `/system/framework/oplus-services.jar`:
 * - [com.android.server.hans.OplusHansImportance] (`isImportantPkg`)
 * - [com.android.server.hans.freeze.HansCGroup] (`hansFreezeLocked`, `freezeByCgroupV2`)
 * - [com.android.server.am.OplusHansManager] (firewall deny, socket destruction, whitelists, restrictions)
 * - [com.android.server.hans.config.AbnormalKillPolicyManager] (`killAbnormalApp`)
 * - [com.android.server.am.OplusAthenaAmManager] (`proactiveCleanUpProcess*`; leaves `forceStopPackage` untouched)
 * - [com.android.server.am.OplusOsenseKillAction] (`supportProactiveClean`)
 * - [com.android.server.am.ActiveServicesExtImpl] (`checkAllowIfAppStartModeNotNormal`, `delayRestartServices`, `interceptStartServiceLockedAfterStartMode`)
 */
class ColorOs15GuardHookPlugin : RomHookPlugin {
    override val id: String = "coloros15_guard"

    private val candidateClasses = listOf(
        CLASS_HANS_IMPORTANCE,
        CLASS_HANS_CGROUP,
        CLASS_HANS_MANAGER,
        CLASS_ABNORMAL_KILL,
        CLASS_ATHENA_AM_MANAGER,
        CLASS_OSENSE_KILL_ACTION,
        CLASS_ACTIVE_SERVICES_EXT
    )

    override fun shouldApply(classLoader: ClassLoader): Boolean {
        return candidateClasses.any { XposedReflectUtils.findClassOrNull(it, classLoader) != null }
    }

    override fun hookSystemServer(
        module: XposedModule,
        classLoader: ClassLoader,
        targetAppPackages: Set<String>,
        isProtectionActive: () -> Boolean,
        isStreamOomProtectionActive: () -> Boolean
    ): Int {
        var hooked = 0

        XposedReflectUtils.findClassOrNull(CLASS_HANS_IMPORTANCE, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module = module,
                clazz = clazz,
                methodNames = setOf("isImportantPkg"),
                returnValue = true,
                targetAppPackages = targetAppPackages,
                isProtectionActive = isProtectionActive,
                paramCountFilter = 4
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_HANS_CGROUP, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module = module,
                clazz = clazz,
                methodNames = setOf("hansFreezeLocked", "freezeByCgroupV2"),
                returnValue = false,
                targetAppPackages = targetAppPackages,
                isProtectionActive = isProtectionActive
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_HANS_MANAGER, classLoader)?.let { clazz ->
            hooked += hookHansFirewallDeny(module, clazz, targetAppPackages, isProtectionActive)
            hooked += hookVoidShortCircuit(
                module = module,
                clazz = clazz,
                methodNames = setOf("nwPowerDestroySocketForProc"),
                targetAppPackages = targetAppPackages,
                isProtectionActive = isProtectionActive
            )
            hooked += hookBooleanShortCircuit(
                module = module,
                clazz = clazz,
                methodNames = setOf(
                    "isOnDeviceIdleWhitelist",
                    "inCachedFreezeWhiteList",
                    "inCachedFreezeKillWhiteList",
                    "isAllowStart",
                    "isAllowBootStart",
                    "isAllowStartService",
                    "isAllowBindService"
                ),
                returnValue = true,
                targetAppPackages = targetAppPackages,
                isProtectionActive = isProtectionActive
            )
            hooked += hookBooleanShortCircuit(
                module = module,
                clazz = clazz,
                methodNames = setOf(
                    "restrictRStateNonKeyProcsNet",
                    "checkStartServiceIfRestricted",
                    "checkBumpServiceIfRestricted",
                    "checkAlarmIfRestricted"
                ),
                returnValue = false,
                targetAppPackages = targetAppPackages,
                isProtectionActive = isProtectionActive
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_ABNORMAL_KILL, classLoader)?.let { clazz ->
            hooked += hookVoidShortCircuit(
                module = module,
                clazz = clazz,
                methodNames = setOf("killAbnormalApp"),
                targetAppPackages = targetAppPackages,
                isProtectionActive = isProtectionActive
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_ATHENA_AM_MANAGER, classLoader)?.let { clazz ->
            hooked += hookVoidShortCircuit(
                module = module,
                clazz = clazz,
                methodNames = setOf("proactiveCleanUpProcessWithCheck", "proactiveCleanUpProcess"),
                targetAppPackages = targetAppPackages,
                isProtectionActive = isProtectionActive
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_OSENSE_KILL_ACTION, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module = module,
                clazz = clazz,
                methodNames = setOf("supportProactiveClean"),
                returnValue = false,
                targetAppPackages = targetAppPackages,
                isProtectionActive = isProtectionActive
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_ACTIVE_SERVICES_EXT, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module = module,
                clazz = clazz,
                methodNames = setOf("checkAllowIfAppStartModeNotNormal"),
                returnValue = true,
                targetAppPackages = targetAppPackages,
                isProtectionActive = isProtectionActive
            )
            hooked += hookBooleanShortCircuit(
                module = module,
                clazz = clazz,
                methodNames = setOf("delayRestartServices", "interceptStartServiceLockedAfterStartMode"),
                returnValue = false,
                targetAppPackages = targetAppPackages,
                isProtectionActive = isProtectionActive
            )
        }

        module.log(Log.INFO, "BlackBoxSRT", "[$id] Hooked $hooked ColorOS 15 guard method(s)")
        return hooked
    }

    private fun hookHansFirewallDeny(
        module: XposedModule,
        clazz: Class<*>,
        targetAppPackages: Set<String>,
        isProtectionActive: () -> Boolean
    ): Int {
        var count = 0
        for (method in clazz.declaredMethods) {
            if (method.name != "nwPowerSetFirewall") continue
            if (method.returnType != Void.TYPE || method.parameterTypes.size != 4) continue
            if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                    val allow = chain.getArg(1) as? Boolean
                    if (allow == false &&
                        isProtectionActive() &&
                        XposedReflectUtils.extractPackageFromArgs(chain.args, targetAppPackages)
                    ) {
                        null
                    } else {
                        chain.proceed()
                    }
                }
            ) {
                count++
            }
        }
        return count
    }

    private fun hookBooleanShortCircuit(
        module: XposedModule,
        clazz: Class<*>,
        methodNames: Set<String>,
        returnValue: Boolean,
        targetAppPackages: Set<String>,
        isProtectionActive: () -> Boolean,
        paramCountFilter: Int? = null
    ): Int {
        var count = 0
        for (method in clazz.declaredMethods) {
            if (method.name !in methodNames) continue
            if (!isBooleanReturnType(method)) continue
            if (paramCountFilter != null && method.parameterTypes.size != paramCountFilter) continue
            if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                    if (isProtectionActive() &&
                        XposedReflectUtils.extractPackageFromArgs(chain.args, targetAppPackages)
                    ) {
                        returnValue
                    } else {
                        chain.proceed()
                    }
                }
            ) {
                count++
            }
        }
        return count
    }

    private fun hookVoidShortCircuit(
        module: XposedModule,
        clazz: Class<*>,
        methodNames: Set<String>,
        targetAppPackages: Set<String>,
        isProtectionActive: () -> Boolean
    ): Int {
        var count = 0
        for (method in clazz.declaredMethods) {
            if (method.name !in methodNames) continue
            if (method.returnType != Void.TYPE) continue
            if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                    if (isProtectionActive() &&
                        XposedReflectUtils.extractPackageFromArgs(chain.args, targetAppPackages)
                    ) {
                        null
                    } else {
                        chain.proceed()
                    }
                }
            ) {
                count++
            }
        }
        return count
    }

    private fun isBooleanReturnType(method: Method): Boolean =
        method.returnType == Boolean::class.javaPrimitiveType ||
            method.returnType == Boolean::class.javaObjectType

    companion object {
        private const val CLASS_HANS_IMPORTANCE = "com.android.server.hans.OplusHansImportance"
        private const val CLASS_HANS_CGROUP = "com.android.server.hans.freeze.HansCGroup"
        private const val CLASS_HANS_MANAGER = "com.android.server.am.OplusHansManager"
        private const val CLASS_ABNORMAL_KILL = "com.android.server.hans.config.AbnormalKillPolicyManager"
        private const val CLASS_ATHENA_AM_MANAGER = "com.android.server.am.OplusAthenaAmManager"
        private const val CLASS_OSENSE_KILL_ACTION = "com.android.server.am.OplusOsenseKillAction"
        private const val CLASS_ACTIVE_SERVICES_EXT = "com.android.server.am.ActiveServicesExtImpl"
    }
}
