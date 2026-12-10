package io.blackbox.srt.xposed.plugins

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserHandle
import io.blackbox.srt.service.NotificationFactory

/**
 * Runtime configuration for ongoing notification identity disguise across
 * `system_server` and `com.android.systemui`.
 */
data class NotificationDisguiseConfig(
    val enabled: Boolean = true,
    val targetPackage: String = DEFAULT_TARGET_PACKAGE,
    val customLabel: String = ""
) {
    companion object {
        const val DEFAULT_TARGET_PACKAGE = "com.google.android.gms"
        const val TARGET_NOTIFICATION_ID = NotificationFactory.NOTIFICATION_ID
        // Framework @hide / @SystemApi extras from android.app.Notification
        const val EXTRA_BUILDER_APPLICATION_INFO = "android.appInfo"
        const val EXTRA_SUBSTITUTE_APP_NAME = "android.substName"
    }
}

/**
 * Pure-JVM testable policy helpers for notification disguise matching,
 * target package fallback ordering, and display label resolution.
 */
internal object NotificationDisguisePolicy {
    private val FALLBACK_PACKAGES = listOf(
        NotificationDisguiseConfig.DEFAULT_TARGET_PACKAGE,
        "com.android.providers.downloads",
        "android"
    )

    fun candidatePackages(targetPackage: String): List<String> {
        val trimmed = targetPackage.trim()
        return buildList {
            if (trimmed.isNotEmpty()) add(trimmed)
            addAll(FALLBACK_PACKAGES)
        }.distinct()
    }

    fun resolveDisplayLabel(
        customLabel: String,
        resolvedTargetLabel: String?,
        fallbackPackage: String
    ): String {
        val custom = customLabel.trim()
        if (custom.isNotEmpty()) return custom
        val localized = resolvedTargetLabel?.trim().orEmpty()
        return localized.ifEmpty { fallbackPackage }
    }

    fun shouldDisguise(
        config: NotificationDisguiseConfig,
        pkg: String?,
        notificationId: Int,
        targetAppPackages: Set<String>,
        expectedNotificationId: Int = NotificationDisguiseConfig.TARGET_NOTIFICATION_ID
    ): Boolean {
        return config.enabled &&
            notificationId == expectedNotificationId &&
            !pkg.isNullOrEmpty() &&
            pkg in targetAppPackages
    }
}

/**
 * Shared Android reflection/PackageManager resolution helpers used by both
 * [AospNotificationDisguiseHookPlugin] and [SystemUiNotificationDisguiseHook].
 */
internal object NotificationDisguiseResolver {
    data class ResolvedTarget(
        val applicationInfo: ApplicationInfo,
        val displayLabel: String
    )

    fun resolveTarget(
        pm: PackageManager,
        config: NotificationDisguiseConfig,
        userId: Int = 0
    ): ResolvedTarget? {
        for (candidate in NotificationDisguisePolicy.candidatePackages(config.targetPackage)) {
            val ai = getApplicationInfoCompat(pm, candidate, userId) ?: continue
            val localized = runCatching { pm.getApplicationLabel(ai)?.toString() }.getOrNull()
            val label = NotificationDisguisePolicy.resolveDisplayLabel(
                customLabel = config.customLabel,
                resolvedTargetLabel = localized,
                fallbackPackage = ai.packageName
            )
            return ResolvedTarget(applicationInfo = ai, displayLabel = label)
        }
        return null
    }

    fun getContextFromObject(obj: Any?): Context? {
        if (obj == null) return null
        val viaMethod = runCatching {
            obj.javaClass.getMethod("getContext").apply { isAccessible = true }.invoke(obj) as? Context
        }.getOrNull()
        if (viaMethod != null) return viaMethod
        val field = XposedReflectUtils.findFieldRecursive(obj.javaClass, "mContext") ?: return null
        return runCatching { field.get(obj) as? Context }.getOrNull()
    }

    private fun getApplicationInfoCompat(
        pm: PackageManager,
        packageName: String,
        userId: Int
    ): ApplicationInfo? {
        if (userId > 0) {
            val asUser = runCatching {
                val method = pm.javaClass.getMethod(
                    "getApplicationInfoAsUser",
                    String::class.java,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType
                )
                method.invoke(pm, packageName, 0, userId) as? ApplicationInfo
            }.getOrNull()
            if (asUser != null) return asUser
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
        }.getOrNull()
    }

    fun resolveUserId(userHandle: UserHandle?): Int {
        if (userHandle == null) return 0
        return runCatching {
            UserHandle::class.java.getMethod("getIdentifier").invoke(userHandle) as? Int
        }.getOrNull() ?: 0
    }
}
