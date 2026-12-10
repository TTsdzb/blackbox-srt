package io.blackbox.srt.xposed.plugins

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.util.Log
import io.blackbox.srt.xposed.RomHookPlugin
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method

/**
 * MIUI 14 / HyperOS guard exemption strictly scoped to BlackBox packages.
 *
 * Hook points were bytecode-verified against Xiaomi Pad 6 Pro MIUI 14 (`miui-services.jar`):
 * - [com.miui.server.greeze.GreezeManagerService] (`freezeProcess`, `freezeAction`, `freezePids`,
 *   `freezeUids`, `closeSocketForAurogon`, `isNeedCachedAlarmForAurogon`, `updateAurogonUidRule`)
 * - [com.miui.server.greeze.AurogonImmobulusMode] (`checkAppStatusForFreeze`,
 *   `freezeActionForImmobulus`, `freezeActionForLaunchMode`, `isNeedRestictNetworkPolicy`,
 *   `forceStopAppForImmobulus`)
 * - [com.miui.server.smartpower.PowerFrozenManager] (`frozenProcess`)
 * - [com.miui.server.smartpower.SmartPowerPolicyManager] (`isProcessHibernationWhiteList`,
 *   `isAppHibernationWhiteList`, `isNoRestrictApp`, `shouldIntercept*Locked`, `shouldInterceptService`)
 * - [com.android.server.am.SmartPowerService] (`shouldInterceptAlarm`, `shouldInterceptBroadcast`,
 *   `shouldInterceptProvider`, `shouldInterceptService`)
 * - [com.android.server.am.ProcessManagerService] (`isInWhiteList`, `isAllowAutoStart`,
 *   `isTrimMemoryEnable`, `isForceStopEnable`)
 * - [com.android.server.am.ProcessCleanerBase] (`isInWhiteListLock`)
 * - [com.android.server.am.ProcessMemoryCleaner] (`killProcess`, `killPackage`)
 * - [com.android.server.am.ProcessKiller] (`killApplication`, `killBackgroundApplication`, `trimMemory`)
 * - [com.android.server.am.PeriodicCleanerService] (`canCleanPackage`)
 * - [com.android.server.am.AutoStartManagerService] (`isAllowStartService`, `canRestartServiceLocked`)
 * - [com.android.server.am.AutoStartManagerServiceStubImpl] (`isAllowStartService`)
 * - [com.android.server.am.ActiveServiceManagementImpl] (`canRestartServiceLocked`, `canBindService`)
 *
 * Deliberately NEVER hooks `forceStopPackage` or `signalStopProcessesLocked` so user-initiated
 * manual force-stop continues to terminate the process cleanly.
 */
class MiuiHyperOsGuardHookPlugin : RomHookPlugin {
    override val id: String = "miui_hyperos_guard"

    private val candidateClasses = listOf(
        CLASS_GREEZE_MANAGER,
        CLASS_AUROGON_IMMOBULUS,
        CLASS_POWER_FROZEN_MANAGER,
        CLASS_SMART_POWER_POLICY,
        CLASS_SMART_POWER_SERVICE,
        CLASS_PROCESS_MANAGER,
        CLASS_PROCESS_CLEANER_BASE,
        CLASS_PROCESS_MEMORY_CLEANER,
        CLASS_PROCESS_KILLER,
        CLASS_PERIODIC_CLEANER,
        CLASS_AUTO_START_MANAGER,
        CLASS_AUTO_START_STUB,
        CLASS_ACTIVE_SERVICE_MGMT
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
        val resolver = SystemServerUidResolver(classLoader)

        XposedReflectUtils.findClassOrNull(CLASS_GREEZE_MANAGER, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("freezeProcess"), false,
                targetAppPackages, isProtectionActive, resolver
            )
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("freezeAction", "isNeedCachedAlarmForAurogon"), false,
                targetAppPackages, isProtectionActive, resolver, uidArgIndices = intArrayOf(0)
            )
            hooked += hookGreezeFreezeUids(module, clazz, targetAppPackages, isProtectionActive, resolver)
            hooked += hookGreezeFreezePids(module, clazz, classLoader, targetAppPackages, isProtectionActive, resolver)
            hooked += hookGreezeCloseSocket(module, clazz, targetAppPackages, isProtectionActive, resolver)
            hooked += hookGreezeUpdateNetworkRule(module, clazz, targetAppPackages, isProtectionActive, resolver)
        }

        XposedReflectUtils.findClassOrNull(CLASS_AUROGON_IMMOBULUS, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module, clazz,
                setOf("checkAppStatusForFreeze", "freezeActionForImmobulus", "freezeActionForLaunchMode"),
                false, targetAppPackages, isProtectionActive, resolver
            )
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("isNeedRestictNetworkPolicy"),
                false, targetAppPackages, isProtectionActive, resolver, uidArgIndices = intArrayOf(0)
            )
            hooked += hookVoidShortCircuit(
                module, clazz, setOf("forceStopAppForImmobulus"),
                targetAppPackages, isProtectionActive, resolver
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_POWER_FROZEN_MANAGER, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("frozenProcess"), false,
                targetAppPackages, isProtectionActive, resolver, uidArgIndices = intArrayOf(0)
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_SMART_POWER_POLICY, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module, clazz,
                setOf("isProcessHibernationWhiteList", "isAppHibernationWhiteList", "isNoRestrictApp"),
                true, targetAppPackages, isProtectionActive, resolver, uidArgIndices = intArrayOf(0)
            )
            hooked += hookBooleanShortCircuit(
                module, clazz,
                setOf(
                    "shouldInterceptProviderLocked",
                    "shouldInterceptBroadcastLocked",
                    "shouldInterceptAlarmLocked"
                ),
                false, targetAppPackages, isProtectionActive, resolver, uidArgIndices = intArrayOf(0)
            )
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("shouldInterceptService"),
                false, targetAppPackages, isProtectionActive, resolver
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_SMART_POWER_SERVICE, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("shouldInterceptAlarm", "shouldInterceptProvider"),
                false, targetAppPackages, isProtectionActive, resolver, uidArgIndices = intArrayOf(0)
            )
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("shouldInterceptBroadcast", "shouldInterceptService"),
                false, targetAppPackages, isProtectionActive, resolver
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_PROCESS_MANAGER, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("isInWhiteList"),
                true, targetAppPackages, isProtectionActive, resolver
            )
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("isAllowAutoStart"),
                true, targetAppPackages, isProtectionActive, resolver, uidArgIndices = intArrayOf(1)
            )
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("isTrimMemoryEnable", "isForceStopEnable"),
                false, targetAppPackages, isProtectionActive, resolver
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_PROCESS_CLEANER_BASE, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("isInWhiteListLock"),
                true, targetAppPackages, isProtectionActive, resolver
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_PROCESS_MEMORY_CLEANER, classLoader)?.let { clazz ->
            hooked += hookLongShortCircuit(
                module, clazz, setOf("killProcess", "killPackage"),
                0L, targetAppPackages, isProtectionActive, resolver
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_PROCESS_KILLER, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("killApplication"),
                false, targetAppPackages, isProtectionActive, resolver
            )
            hooked += hookVoidShortCircuit(
                module, clazz, setOf("killBackgroundApplication", "trimMemory"),
                targetAppPackages, isProtectionActive, resolver
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_PERIODIC_CLEANER, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("canCleanPackage"),
                false, targetAppPackages, isProtectionActive, resolver
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_AUTO_START_MANAGER, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("isAllowStartService"),
                true, targetAppPackages, isProtectionActive, resolver, uidArgIndices = intArrayOf(3)
            )
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("canRestartServiceLocked"),
                true, targetAppPackages, isProtectionActive, resolver, uidArgIndices = intArrayOf(1)
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_AUTO_START_STUB, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("isAllowStartService"),
                true, targetAppPackages, isProtectionActive, resolver
            )
        }

        XposedReflectUtils.findClassOrNull(CLASS_ACTIVE_SERVICE_MGMT, classLoader)?.let { clazz ->
            hooked += hookBooleanShortCircuit(
                module, clazz, setOf("canRestartServiceLocked", "canBindService"),
                true, targetAppPackages, isProtectionActive, resolver
            )
        }

        module.log(Log.INFO, "BlackBoxSRT", "[$id] Hooked $hooked MIUI/HyperOS guard method(s)")
        return hooked
    }

    /**
     * Filters only target UIDs out of `freezeUids(int[] uids, ...)` into a fresh `IntArray`
     * so non-target UIDs and `List<Integer>` return invariants are completely preserved.
     */
    private fun hookGreezeFreezeUids(
        module: XposedModule,
        clazz: Class<*>,
        targetAppPackages: Set<String>,
        isProtectionActive: () -> Boolean,
        resolver: SystemServerUidResolver
    ): Int {
        var count = 0
        for (method in clazz.declaredMethods) {
            if (method.name != "freezeUids") continue
            val params = method.parameterTypes
            if (params.isEmpty() || params[0] != IntArray::class.java) continue
            if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                    val uids = chain.getArg(0) as? IntArray
                    if (uids != null && uids.isNotEmpty() && isProtectionActive()) {
                        val filtered = MiuiGuardMatchHelper.filterIntArray(uids) { uid ->
                            MiuiGuardMatchHelper.matchesUid(uid, targetAppPackages) {
                                resolver.packagesForUid(it, chain.thisObject)
                            }
                        }
                        if (filtered != null) {
                            val newArgs = chain.args.toTypedArray()
                            newArgs[0] = filtered
                            chain.proceed(newArgs)
                        } else {
                            chain.proceed()
                        }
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

    /**
     * Filters only target PIDs out of `freezePids(int[] pids, ...)` into a fresh `IntArray`
     * so non-target PIDs and `List<Integer>` return invariants are completely preserved.
     */
    private fun hookGreezeFreezePids(
        module: XposedModule,
        clazz: Class<*>,
        classLoader: ClassLoader,
        targetAppPackages: Set<String>,
        isProtectionActive: () -> Boolean,
        resolver: SystemServerUidResolver
    ): Int {
        var count = 0
        for (method in clazz.declaredMethods) {
            if (method.name != "freezePids") continue
            val params = method.parameterTypes
            if (params.isEmpty() || params[0] != IntArray::class.java) continue
            if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                    val pids = chain.getArg(0) as? IntArray
                    if (pids != null && pids.isNotEmpty() && isProtectionActive()) {
                        val procMap = resolver.snapshotGreezeProcsByPid(classLoader)
                        val filtered = MiuiGuardMatchHelper.filterIntArray(pids) { pid ->
                            val procObj = procMap[pid]
                            if (procObj != null &&
                                MiuiGuardMatchHelper.matchesObject(
                                    procObj,
                                    targetAppPackages,
                                    { resolver.packagesForUid(it, chain.thisObject) }
                                )
                            ) {
                                true
                            } else {
                                val uid = resolver.uidForPid(pid)
                                uid > 0 && MiuiGuardMatchHelper.matchesUid(uid, targetAppPackages) {
                                    resolver.packagesForUid(it, chain.thisObject)
                                }
                            }
                        }
                        if (filtered != null) {
                            val newArgs = chain.args.toTypedArray()
                            newArgs[0] = filtered
                            chain.proceed(newArgs)
                        } else {
                            chain.proceed()
                        }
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

    private fun hookGreezeCloseSocket(
        module: XposedModule,
        clazz: Class<*>,
        targetAppPackages: Set<String>,
        isProtectionActive: () -> Boolean,
        resolver: SystemServerUidResolver
    ): Int {
        var count = 0
        for (method in clazz.declaredMethods) {
            if (method.name != "closeSocketForAurogon" || method.returnType != Void.TYPE) continue
            val params = method.parameterTypes
            if (params.size != 1) continue
            when (params[0]) {
                Int::class.javaPrimitiveType -> {
                    if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                            val uid = chain.getArg(0) as? Int
                            if (uid != null &&
                                isProtectionActive() &&
                                MiuiGuardMatchHelper.matchesUid(uid, targetAppPackages) {
                                    resolver.packagesForUid(it, chain.thisObject)
                                }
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

                IntArray::class.java -> {
                    if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                            val uids = chain.getArg(0) as? IntArray
                            if (uids != null && uids.isNotEmpty() && isProtectionActive()) {
                                val filtered = MiuiGuardMatchHelper.filterIntArray(uids) { uid ->
                                    MiuiGuardMatchHelper.matchesUid(uid, targetAppPackages) {
                                        resolver.packagesForUid(it, chain.thisObject)
                                    }
                                }
                                when {
                                    filtered == null -> chain.proceed()
                                    filtered.isEmpty() -> null
                                    else -> {
                                        val newArgs = chain.args.toTypedArray()
                                        newArgs[0] = filtered
                                        chain.proceed(newArgs)
                                    }
                                }
                            } else {
                                chain.proceed()
                            }
                        }
                    ) {
                        count++
                    }
                }
            }
        }
        return count
    }

    private fun hookGreezeUpdateNetworkRule(
        module: XposedModule,
        clazz: Class<*>,
        targetAppPackages: Set<String>,
        isProtectionActive: () -> Boolean,
        resolver: SystemServerUidResolver
    ): Int {
        var count = 0
        for (method in clazz.declaredMethods) {
            if (method.name != "updateAurogonUidRule" || method.returnType != Void.TYPE) continue
            val params = method.parameterTypes
            if (params.size != 2 ||
                params[0] != Int::class.javaPrimitiveType ||
                params[1] != Boolean::class.javaPrimitiveType
            ) {
                continue
            }
            if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                    val uid = chain.getArg(0) as? Int
                    // In GreezeManagerService, allow=true restricts uid network in extreme mode;
                    // allow=false clears the restriction (e.g. on foreground switch) and must pass.
                    val restrict = chain.getArg(1) as? Boolean
                    if (restrict == true &&
                        uid != null &&
                        isProtectionActive() &&
                        MiuiGuardMatchHelper.matchesUid(uid, targetAppPackages) {
                            resolver.packagesForUid(it, chain.thisObject)
                        }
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
        resolver: SystemServerUidResolver,
        uidArgIndices: IntArray = intArrayOf()
    ): Int {
        var count = 0
        for (method in clazz.declaredMethods) {
            if (method.name !in methodNames) continue
            if (!isBooleanReturnType(method)) continue
            if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                    if (isProtectionActive() &&
                        MiuiGuardMatchHelper.matchesArgs(
                            args = chain.args,
                            targetPackages = targetAppPackages,
                            uidArgIndices = uidArgIndices,
                            uidPackagesResolver = { resolver.packagesForUid(it, chain.thisObject) }
                        )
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

    private fun hookLongShortCircuit(
        module: XposedModule,
        clazz: Class<*>,
        methodNames: Set<String>,
        returnValue: Long,
        targetAppPackages: Set<String>,
        isProtectionActive: () -> Boolean,
        resolver: SystemServerUidResolver
    ): Int {
        var count = 0
        for (method in clazz.declaredMethods) {
            if (method.name !in methodNames) continue
            if (method.returnType != Long::class.javaPrimitiveType &&
                method.returnType != Long::class.javaObjectType
            ) {
                continue
            }
            if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                    if (isProtectionActive() &&
                        MiuiGuardMatchHelper.matchesArgs(
                            args = chain.args,
                            targetPackages = targetAppPackages,
                            uidPackagesResolver = { resolver.packagesForUid(it, chain.thisObject) }
                        )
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
        isProtectionActive: () -> Boolean,
        resolver: SystemServerUidResolver
    ): Int {
        var count = 0
        for (method in clazz.declaredMethods) {
            if (method.name !in methodNames) continue
            if (method.returnType != Void.TYPE) continue
            if (XposedReflectUtils.hookProtective(module, method, id) { chain ->
                    if (isProtectionActive() &&
                        MiuiGuardMatchHelper.matchesArgs(
                            args = chain.args,
                            targetPackages = targetAppPackages,
                            uidPackagesResolver = { resolver.packagesForUid(it, chain.thisObject) }
                        )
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
        private const val CLASS_GREEZE_MANAGER = "com.miui.server.greeze.GreezeManagerService"
        private const val CLASS_AUROGON_IMMOBULUS = "com.miui.server.greeze.AurogonImmobulusMode"
        private const val CLASS_POWER_FROZEN_MANAGER = "com.miui.server.smartpower.PowerFrozenManager"
        private const val CLASS_SMART_POWER_POLICY = "com.miui.server.smartpower.SmartPowerPolicyManager"
        private const val CLASS_SMART_POWER_SERVICE = "com.android.server.am.SmartPowerService"
        private const val CLASS_PROCESS_MANAGER = "com.android.server.am.ProcessManagerService"
        private const val CLASS_PROCESS_CLEANER_BASE = "com.android.server.am.ProcessCleanerBase"
        private const val CLASS_PROCESS_MEMORY_CLEANER = "com.android.server.am.ProcessMemoryCleaner"
        private const val CLASS_PROCESS_KILLER = "com.android.server.am.ProcessKiller"
        private const val CLASS_PERIODIC_CLEANER = "com.android.server.am.PeriodicCleanerService"
        private const val CLASS_AUTO_START_MANAGER = "com.android.server.am.AutoStartManagerService"
        private const val CLASS_AUTO_START_STUB = "com.android.server.am.AutoStartManagerServiceStubImpl"
        private const val CLASS_ACTIVE_SERVICE_MGMT = "com.android.server.am.ActiveServiceManagementImpl"
    }
}

/**
 * Private `system_server` reflection bridge for resolving UIDs and PIDs to package names.
 */
private class SystemServerUidResolver(classLoader: ClassLoader) {
    private val appGlobalsGetPmMethod: Method? = runCatching {
        Class.forName("android.app.AppGlobals", false, classLoader)
            .getMethod("getPackageManager")
    }.getOrNull()

    private val processGetUidForPidMethod: Method? = runCatching {
        Class.forName("android.os.Process", false, classLoader)
            .getMethod("getUidForPid", Int::class.javaPrimitiveType)
    }.getOrNull()

    private val greezeGetProcessListMethod: Method? = runCatching {
        Class.forName("com.miui.server.greeze.GreezeServiceUtils", false, classLoader)
            .getMethod("getProcessList")
    }.getOrNull()

    @Volatile
    private var iPmGetPackagesForUidMethod: Method? = null

    @Volatile
    private var iPmGetNameForUidMethod: Method? = null

    fun packagesForUid(uid: Int, hostObject: Any?): Array<String>? {
        if (!MiuiGuardMatchHelper.isAppUid(uid)) return null

        val ipm = runCatching { appGlobalsGetPmMethod?.invoke(null) }.getOrNull()
        if (ipm != null) {
            val getPkgs = iPmGetPackagesForUidMethod ?: runCatching {
                ipm.javaClass.getMethod("getPackagesForUid", Int::class.javaPrimitiveType)
            }.getOrNull()?.also { iPmGetPackagesForUidMethod = it }
            val pkgs = runCatching { getPkgs?.invoke(ipm, uid) as? Array<String> }.getOrNull()
            if (!pkgs.isNullOrEmpty()) return pkgs

            val getName = iPmGetNameForUidMethod ?: runCatching {
                ipm.javaClass.getMethod("getNameForUid", Int::class.javaPrimitiveType)
            }.getOrNull()?.also { iPmGetNameForUidMethod = it }
            val name = runCatching { getName?.invoke(ipm, uid) as? String }.getOrNull()
            if (!name.isNullOrEmpty()) return arrayOf(name)
        }

        if (hostObject != null) {
            val pm = runCatching {
                XposedReflectUtils.findFieldRecursive(hostObject.javaClass, "mPm")?.get(hostObject)
            }.getOrNull() ?: runCatching {
                val ctx = XposedReflectUtils.findFieldRecursive(hostObject.javaClass, "mContext")?.get(hostObject)
                ctx?.javaClass?.getMethod("getPackageManager")?.invoke(ctx)
            }.getOrNull()

            if (pm != null) {
                val pkgs = runCatching {
                    pm.javaClass.getMethod("getPackagesForUid", Int::class.javaPrimitiveType)
                        .invoke(pm, uid) as? Array<String>
                }.getOrNull()
                if (!pkgs.isNullOrEmpty()) return pkgs
            }
        }
        return null
    }

    fun uidForPid(pid: Int): Int {
        if (pid <= 0) return -1
        return runCatching { processGetUidForPidMethod?.invoke(null, pid) as? Int }.getOrNull() ?: -1
    }

    fun snapshotGreezeProcsByPid(classLoader: ClassLoader): Map<Int, Any> {
        val method = greezeGetProcessListMethod ?: return emptyMap()
        val list = runCatching { method.invoke(null) as? List<*> }.getOrNull() ?: return emptyMap()
        if (list.isEmpty()) return emptyMap()
        val result = HashMap<Int, Any>(list.size)
        for (item in list) {
            if (item == null) continue
            val pidField = XposedReflectUtils.findFieldRecursive(item.javaClass, "pid") ?: continue
            val pid = runCatching { pidField.getInt(item) }.getOrNull() ?: continue
            if (pid > 0) {
                result[pid] = item
            }
        }
        return result
    }
}

/**
 * Pure, testable MIUI/HyperOS argument, object, UID, and IntArray filtering helpers.
 */
internal object MiuiGuardMatchHelper {
    private const val PER_USER_RANGE = 100_000
    private const val FIRST_APPLICATION_UID = 10_000

    private val STRING_PACKAGE_FIELDS = listOf(
        "pkgName",
        "packageName",
        "mPkgName",
        "mPackageName",
        "processName",
        "mProcessName",
        "callerPkg",
        "callerProcessName",
        "mName"
    )

    private val APP_INFO_FIELDS = listOf("info", "appInfo", "mInfo")
    private val NESTED_PROCESS_FIELDS = listOf("mOwner", "mApp", "mProcessRecord")
    private val INT_UID_FIELDS = listOf("mUid", "uid", "callerUid")

    fun isAppUid(uid: Int): Boolean = uid >= FIRST_APPLICATION_UID && (uid % PER_USER_RANGE) >= FIRST_APPLICATION_UID

    fun matchesUid(
        uid: Int,
        targetPackages: Set<String>,
        uidPackagesResolver: (Int) -> Array<String>?
    ): Boolean {
        if (!isAppUid(uid)) return false
        val pkgs = uidPackagesResolver(uid) ?: return false
        return pkgs.any { pkg -> XposedReflectUtils.matchesPackageOrProcess(pkg, targetPackages) }
    }

    fun filterIntArray(raw: IntArray, shouldExclude: (Int) -> Boolean): IntArray? {
        var excludedCount = 0
        for (v in raw) {
            if (shouldExclude(v)) excludedCount++
        }
        if (excludedCount == 0) return null
        if (excludedCount == raw.size) return IntArray(0)
        val out = IntArray(raw.size - excludedCount)
        var idx = 0
        for (v in raw) {
            if (!shouldExclude(v)) {
                out[idx++] = v
            }
        }
        return out
    }

    fun matchesArgs(
        args: List<Any?>,
        targetPackages: Set<String>,
        uidArgIndices: IntArray = intArrayOf(),
        uidPackagesResolver: (Int) -> Array<String>? = { null }
    ): Boolean {
        for (arg in args) {
            if (matchesObject(arg, targetPackages, uidPackagesResolver)) return true
        }
        for (uidIdx in uidArgIndices) {
            val uid = args.getOrNull(uidIdx) as? Int ?: continue
            if (matchesUid(uid, targetPackages, uidPackagesResolver)) return true
        }
        return false
    }

    fun matchesObject(
        obj: Any?,
        targetPackages: Set<String>,
        uidPackagesResolver: (Int) -> Array<String>? = { null },
        depth: Int = 0
    ): Boolean {
        if (obj == null) return false
        return when (obj) {
            is String -> XposedReflectUtils.matchesPackageOrProcess(obj, targetPackages)
            is ApplicationInfo -> obj.packageName in targetPackages
            is ComponentName -> obj.packageName in targetPackages
            is Intent -> {
                val explicitPkg = obj.`package`
                val cmpPkg = obj.component?.packageName
                (explicitPkg != null && explicitPkg in targetPackages) ||
                    (cmpPkg != null && cmpPkg in targetPackages)
            }
            is Number, is Boolean, is Char -> false
            else -> matchesStructuredObject(obj, targetPackages, uidPackagesResolver, depth)
        }
    }

    private fun matchesStructuredObject(
        obj: Any,
        targetPackages: Set<String>,
        uidPackagesResolver: (Int) -> Array<String>?,
        depth: Int
    ): Boolean {
        for (fieldName in STRING_PACKAGE_FIELDS) {
            val value = readStringField(obj, fieldName)
            if (XposedReflectUtils.matchesPackageOrProcess(value, targetPackages)) return true
        }

        val pkgList = readStringArrayField(obj, "pkgList")
        if (pkgList != null && pkgList.any { XposedReflectUtils.matchesPackageOrProcess(it as? String, targetPackages) }) {
            return true
        }

        for (fieldName in APP_INFO_FIELDS) {
            val field = XposedReflectUtils.findFieldRecursive(obj.javaClass, fieldName) ?: continue
            val appInfo = runCatching { field.get(obj) as? ApplicationInfo }.getOrNull()
            if (appInfo?.packageName != null && appInfo.packageName in targetPackages) return true
        }

        if (depth < 1) {
            for (fieldName in NESTED_PROCESS_FIELDS) {
                val field = XposedReflectUtils.findFieldRecursive(obj.javaClass, fieldName) ?: continue
                val nested = runCatching { field.get(obj) }.getOrNull()
                if (nested != null &&
                    matchesObject(nested, targetPackages, uidPackagesResolver, depth + 1)
                ) {
                    return true
                }
            }
        }

        for (fieldName in INT_UID_FIELDS) {
            val field = XposedReflectUtils.findFieldRecursive(obj.javaClass, fieldName) ?: continue
            val uid = runCatching { field.getInt(obj) }.getOrNull()
            if (uid != null && matchesUid(uid, targetPackages, uidPackagesResolver)) return true
        }

        return false
    }

    private fun readStringField(obj: Any, fieldName: String): String? {
        val field = XposedReflectUtils.findFieldRecursive(obj.javaClass, fieldName) ?: return null
        return runCatching { field.get(obj) as? String }.getOrNull()
    }

    private fun readStringArrayField(obj: Any, fieldName: String): Array<*>? {
        val field = XposedReflectUtils.findFieldRecursive(obj.javaClass, fieldName) ?: return null
        return runCatching { field.get(obj) as? Array<*> }.getOrNull()
    }
}
