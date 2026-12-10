package io.blackbox.srt.xposed.plugins

import android.content.pm.ApplicationInfo
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Shared defensive reflection & package-matching helpers for API 102 system_server plugins.
 */
internal object XposedReflectUtils {
    private const val TAG = "BlackBoxSRT-Xposed"

    fun findClassOrNull(name: String, classLoader: ClassLoader): Class<*>? {
        return runCatching { Class.forName(name, false, classLoader) }.getOrNull()
    }

    fun findFieldRecursive(clazz: Class<*>, fieldName: String): Field? {
        var cur: Class<*>? = clazz
        while (cur != null) {
            runCatching {
                return cur.getDeclaredField(fieldName).apply { isAccessible = true }
            }
            cur = cur.superclass
        }
        return null
    }

    fun matchesPackageOrProcess(value: String?, targetPackages: Set<String>): Boolean {
        if (value.isNullOrEmpty()) return false
        return targetPackages.any { pkg -> value == pkg || value.startsWith("$pkg:") }
    }

    fun extractPackageFromArgs(args: List<Any?>, targetPackages: Set<String>): Boolean {
        for (arg in args) {
            if (arg == null) continue
            when (arg) {
                is String -> if (matchesPackageOrProcess(arg, targetPackages)) return true
                is ApplicationInfo -> if (arg.packageName in targetPackages) return true
                else -> {
                    for (fieldName in CANDIDATE_PACKAGE_FIELDS) {
                        val value = readStringField(arg, fieldName)
                        if (matchesPackageOrProcess(value, targetPackages)) return true
                    }
                    val infoPkg = readAppInfoPackage(arg)
                    if (infoPkg != null && infoPkg in targetPackages) return true
                }
            }
        }
        return false
    }

    fun extractPackageFromProcessObject(obj: Any?, targetPackages: Set<String>): Boolean {
        if (obj == null) return false
        readAppInfoPackage(obj)?.let { if (it in targetPackages) return true }
        val appObj = runCatching { findFieldRecursive(obj.javaClass, "mApp")?.get(obj) }.getOrNull()
        if (appObj != null) {
            readAppInfoPackage(appObj)?.let { if (it in targetPackages) return true }
            readStringField(appObj, "processName")?.let { proc ->
                if (matchesPackageOrProcess(proc, targetPackages)) {
                    return true
                }
            }
        }
        val procName = readStringField(obj, "processName")
        if (matchesPackageOrProcess(procName, targetPackages)) {
            return true
        }
        return false
    }

    fun hookProtective(
        module: XposedModule,
        method: Method,
        pluginId: String,
        hooker: XposedInterface.Hooker
    ): Boolean {
        return try {
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            true
        } catch (t: Throwable) {
            module.log(
                Log.WARN,
                TAG,
                "[$pluginId] Failed to hook ${method.declaringClass.simpleName}.${method.name}",
                t
            )
            false
        }
    }

    private val CANDIDATE_PACKAGE_FIELDS = listOf(
        "pkgName",
        "packageName",
        "mPkgName",
        "mPackageName",
        "processName"
    )

    private fun readStringField(obj: Any, fieldName: String): String? {
        val field = findFieldRecursive(obj.javaClass, fieldName) ?: return null
        return runCatching { field.get(obj) as? String }.getOrNull()
    }

    private fun readAppInfoPackage(obj: Any): String? {
        for (fieldName in listOf("info", "appInfo")) {
            val infoField = findFieldRecursive(obj.javaClass, fieldName) ?: continue
            val appInfo = runCatching { infoField.get(obj) as? ApplicationInfo }.getOrNull()
            if (appInfo?.packageName != null) {
                return appInfo.packageName
            }
        }
        return null
    }
}
