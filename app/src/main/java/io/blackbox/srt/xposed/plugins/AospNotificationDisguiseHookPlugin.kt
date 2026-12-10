package io.blackbox.srt.xposed.plugins

import android.app.Notification
import android.util.Log
import io.blackbox.srt.xposed.RomHookPlugin
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method

/**
 * Spoofs display metadata (`android.appInfo` and `android.substName`) on BlackBox's ongoing
 * foreground notification inside `system_server`'s `NotificationManagerService#fixNotification`.
 *
 * Safety invariant: `fixNotification` runs after `pkg` resolution and before
 * `mAmi.applyForegroundServiceNotification(...)` / `NotificationRecord` tracking, and this hook
 * never mutates `pkg`, `opPkg`, `uid`, or `id`, preserving FGS lifecycle (`startForeground` /
 * `stopForeground`) and notification channel lookup.
 */
class AospNotificationDisguiseHookPlugin(
    private val configProvider: () -> NotificationDisguiseConfig = { NotificationDisguiseConfig() }
) : RomHookPlugin {

    override val id: String = "aosp_notification_disguise"

    override fun shouldApply(classLoader: ClassLoader): Boolean =
        XposedReflectUtils.findClassOrNull(CLASS_NMS, classLoader) != null

    override fun hookSystemServer(
        module: XposedModule,
        classLoader: ClassLoader,
        targetAppPackages: Set<String>,
        isProtectionActive: () -> Boolean,
        isStreamOomProtectionActive: () -> Boolean
    ): Int {
        val nmsClass = XposedReflectUtils.findClassOrNull(CLASS_NMS, classLoader) ?: return 0

        var hooked = 0
        for (method in nmsClass.declaredMethods) {
            if (method.name != METHOD_FIX_NOTIFICATION) continue
            val indices = resolveParamIndices(method) ?: continue
            val ok = XposedReflectUtils.hookProtective(module, method, id) { chain ->
                val result = chain.proceed()
                val args = chain.args
                val notification = args.getOrNull(indices.notificationIndex) as? Notification
                    ?: return@hookProtective result
                val pkg = args.getOrNull(indices.pkgIndex) as? String
                val idArg = args.getOrNull(indices.idIndex) as? Int ?: return@hookProtective result
                val userId = indices.userIdIndex?.let { args.getOrNull(it) as? Int } ?: 0

                val config = configProvider()
                if (!NotificationDisguisePolicy.shouldDisguise(
                        config = config,
                        pkg = pkg,
                        notificationId = idArg,
                        targetAppPackages = targetAppPackages
                    )
                ) {
                    return@hookProtective result
                }

                applyDisguiseToNotification(chain.thisObject, notification, config, userId)
                result
            }
            if (ok) hooked++
        }

        module.log(Log.INFO, TAG, "[$id] Hooked $hooked NotificationManagerService.fixNotification overload(s)")
        return hooked
    }

    private fun applyDisguiseToNotification(
        nmsInstance: Any?,
        notification: Notification,
        config: NotificationDisguiseConfig,
        userId: Int
    ) {
        val context = NotificationDisguiseResolver.getContextFromObject(nmsInstance) ?: return
        val pm = context.packageManager ?: return
        val resolved = NotificationDisguiseResolver.resolveTarget(pm, config, userId) ?: return

        notification.extras.putParcelable(
            NotificationDisguiseConfig.EXTRA_BUILDER_APPLICATION_INFO,
            resolved.applicationInfo
        )
        notification.extras.putString(
            NotificationDisguiseConfig.EXTRA_SUBSTITUTE_APP_NAME,
            resolved.displayLabel
        )
    }

    private data class ParamIndices(
        val notificationIndex: Int,
        val pkgIndex: Int,
        val idIndex: Int,
        val userIdIndex: Int?
    )

    private fun resolveParamIndices(method: Method): ParamIndices? {
        val params = method.parameterTypes
        val notifIdx = params.indexOfFirst { it == Notification::class.java }
        val pkgIdx = params.indexOfFirst { it == String::class.java }
        val intIndices = params.withIndex()
            .filter { it.value == Int::class.javaPrimitiveType || it.value == Int::class.javaObjectType }
            .map { it.index }
        if (notifIdx < 0 || pkgIdx < 0 || intIndices.isEmpty()) return null
        return ParamIndices(
            notificationIndex = notifIdx,
            pkgIndex = pkgIdx,
            idIndex = intIndices[0],
            userIdIndex = intIndices.getOrNull(1)
        )
    }

    companion object {
        private const val TAG = "BlackBoxSRT"
        private const val CLASS_NMS = "com.android.server.notification.NotificationManagerService"
        private const val METHOD_FIX_NOTIFICATION = "fixNotification"
    }
}
