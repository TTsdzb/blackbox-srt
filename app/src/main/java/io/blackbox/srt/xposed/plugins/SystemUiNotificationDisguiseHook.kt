package io.blackbox.srt.xposed.plugins

import android.app.Notification
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.View
import io.blackbox.srt.service.NotificationFactory
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method

/**
 * `com.android.systemui`-scoped notification disguise hook (strictly `ExceptionMode.PROTECTIVE`).
 *
 * Inspection of HyperOS/MIUI (`MiuiSystemUI.apk`) and AOSP SystemUI shows that SystemUI ignores or
 * overwrites `system_server`'s `android.appInfo` / `android.substName` in several places:
 * 1. `NotificationContentInflater$AsyncInflationTask#updateApplicationInfo(StatusBarNotification)`
 *    overwrites `notification.extras["android.appInfo"]` from `sbn.getPackageName()`.
 * 2. `NotificationContentInflaterInjector#initAppInfo(NotificationEntry, PackageManager)` resolves
 *    `ExpandedNotification.mAppName` / `mAppIcon` directly from `sbn.getPackageName()`.
 * 3. `NotificationUtil#getSmallIcon(ExpandedNotification, int)` substitutes the status bar icon
 *    with `AppIconsManager.getAppIconBitmap(sbn.getPackageName(), userId)`.
 * 4. `ExpandableNotificationRow#initialize(...)` caches `mAppName` for notification menus.
 *
 * This hook only alters display metadata (app icon, header app name, status bar icon) for
 * `sbn.packageName in targetAppPackages && sbn.id == 1042 && config.enabled`, leaving `sbn.key`
 * and package identity untouched so collection tracking and cancellation remain intact.
 */
class SystemUiNotificationDisguiseHook(
    private val configProvider: () -> NotificationDisguiseConfig = { NotificationDisguiseConfig() }
) {
    fun hookSystemUi(
        module: XposedModule,
        classLoader: ClassLoader,
        targetAppPackages: Set<String>
    ): Int {
        var hooked = 0
        hooked += hookUpdateApplicationInfo(module, classLoader, targetAppPackages)
        hooked += hookMiuiInitAppInfo(module, classLoader, targetAppPackages)
        hooked += hookMiuiGetSmallIcon(module, classLoader, targetAppPackages)
        hooked += hookExpandableNotificationRowInit(module, classLoader, targetAppPackages)
        hooked += hookNotificationBuilderHeaderAppName(module, classLoader)
        module.log(Log.INFO, TAG, "[$HOOK_ID] Installed $hooked SystemUI notification disguise hook(s)")
        return hooked
    }

    private fun hookUpdateApplicationInfo(
        module: XposedModule,
        classLoader: ClassLoader,
        targetAppPackages: Set<String>
    ): Int {
        val taskClass = XposedReflectUtils.findClassOrNull(CLASS_ASYNC_INFLATION_TASK, classLoader)
            ?: return 0
        var count = 0
        for (method in taskClass.declaredMethods) {
            if (method.name != "updateApplicationInfo") continue
            val sbnIdx = method.parameterTypes.indexOfFirst {
                StatusBarNotification::class.java.isAssignableFrom(it)
            }
            if (sbnIdx < 0) continue

            if (XposedReflectUtils.hookProtective(module, method, HOOK_ID) { chain ->
                    val result = chain.proceed()
                    val sbn = chain.args.getOrNull(sbnIdx) as? StatusBarNotification
                        ?: return@hookProtective result
                    val config = configProvider()
                    if (!NotificationDisguisePolicy.shouldDisguise(
                            config = config,
                            pkg = sbn.packageName,
                            notificationId = sbn.id,
                            targetAppPackages = targetAppPackages
                        )
                    ) {
                        return@hookProtective result
                    }

                    val context = NotificationDisguiseResolver.getContextFromObject(chain.thisObject)
                        ?: return@hookProtective result
                    val pm = context.packageManager ?: return@hookProtective result
                    val userId = NotificationDisguiseResolver.resolveUserId(sbn.user)
                    val resolved = NotificationDisguiseResolver.resolveTarget(pm, config, userId)
                        ?: return@hookProtective result

                    val notification = sbn.notification
                    notification.extras.putParcelable(
                        NotificationDisguiseConfig.EXTRA_BUILDER_APPLICATION_INFO,
                        resolved.applicationInfo
                    )
                    notification.extras.putString(
                        NotificationDisguiseConfig.EXTRA_SUBSTITUTE_APP_NAME,
                        resolved.displayLabel
                    )
                    result
                }
            ) {
                count++
            }
        }
        return count
    }

    private fun hookMiuiInitAppInfo(
        module: XposedModule,
        classLoader: ClassLoader,
        targetAppPackages: Set<String>
    ): Int {
        val injectorClass = XposedReflectUtils.findClassOrNull(CLASS_INFLATER_INJECTOR, classLoader)
            ?: return 0
        var count = 0
        for (method in injectorClass.declaredMethods) {
            if (method.name != "initAppInfo") continue
            val params = method.parameterTypes
            if (params.size < 2 || !PackageManager::class.java.isAssignableFrom(params[1])) continue

            if (XposedReflectUtils.hookProtective(module, method, HOOK_ID) { chain ->
                    val result = chain.proceed()
                    val entry = chain.args.getOrNull(0) ?: return@hookProtective result
                    val pm = chain.args.getOrNull(1) as? PackageManager ?: return@hookProtective result
                    val sbn = extractSbnFromEntry(entry) ?: return@hookProtective result

                    val config = configProvider()
                    if (!NotificationDisguisePolicy.shouldDisguise(
                            config = config,
                            pkg = sbn.packageName,
                            notificationId = sbn.id,
                            targetAppPackages = targetAppPackages
                        )
                    ) {
                        return@hookProtective result
                    }

                    val userId = NotificationDisguiseResolver.resolveUserId(sbn.user)
                    val resolved = NotificationDisguiseResolver.resolveTarget(pm, config, userId)
                        ?: return@hookProtective result

                    invokeSingleArg(sbn, "setAppName", String::class.java, resolved.displayLabel)
                    val appIcon = resolveMiuiAppIcon(
                        injectorClass = injectorClass,
                        classLoader = classLoader,
                        appInfo = resolved.applicationInfo,
                        pm = pm,
                        userId = userId
                    )
                    if (appIcon != null) {
                        invokeSingleArg(sbn, "setAppIcon", Drawable::class.java, appIcon)
                    }
                    result
                }
            ) {
                count++
            }
        }
        return count
    }

    private fun hookMiuiGetSmallIcon(
        module: XposedModule,
        classLoader: ClassLoader,
        targetAppPackages: Set<String>
    ): Int {
        val notifUtilClass = XposedReflectUtils.findClassOrNull(CLASS_NOTIFICATION_UTIL, classLoader)
            ?: return 0
        var count = 0
        for (method in notifUtilClass.declaredMethods) {
            if (method.name != "getSmallIcon") continue
            val params = method.parameterTypes
            if (params.size != 2 || !StatusBarNotification::class.java.isAssignableFrom(params[0])) {
                continue
            }
            if (params[1] != Int::class.javaPrimitiveType) continue

            if (XposedReflectUtils.hookProtective(module, method, HOOK_ID) { chain ->
                    val sbn = chain.args.getOrNull(0) as? StatusBarNotification
                        ?: return@hookProtective chain.proceed()
                    val argUserId = chain.args.getOrNull(1) as? Int ?: 0
                    val config = configProvider()
                    if (!NotificationDisguisePolicy.shouldDisguise(
                            config = config,
                            pkg = sbn.packageName,
                            notificationId = sbn.id,
                            targetAppPackages = targetAppPackages
                        )
                    ) {
                        return@hookProtective chain.proceed()
                    }

                    val shouldSubstitute = checkShouldSubstituteSmallIcon(notifUtilClass, sbn)
                    if (shouldSubstitute) {
                        val context = resolveSystemUiContext(classLoader)
                        val pm = context?.packageManager
                        val sbnUserId = NotificationDisguiseResolver.resolveUserId(sbn.user)
                        val effectiveUserId = if (sbnUserId >= 0) sbnUserId else argUserId
                        val targetPkg = if (pm != null) {
                            NotificationDisguiseResolver.resolveTarget(pm, config, effectiveUserId)
                                ?.applicationInfo?.packageName
                        } else {
                            NotificationDisguisePolicy.candidatePackages(config.targetPackage).firstOrNull()
                        }
                        if (targetPkg != null) {
                            val bitmap = resolveMiuiAppIconBitmap(classLoader, targetPkg, effectiveUserId)
                            if (bitmap != null) {
                                return@hookProtective Icon.createWithBitmap(bitmap)
                            }
                        }
                    }

                    sbn.notification.smallIcon ?: chain.proceed()
                }
            ) {
                count++
            }
        }
        return count
    }

    private fun hookExpandableNotificationRowInit(
        module: XposedModule,
        classLoader: ClassLoader,
        targetAppPackages: Set<String>
    ): Int {
        val rowClass = XposedReflectUtils.findClassOrNull(CLASS_EXPANDABLE_ROW, classLoader)
            ?: return 0
        var count = 0
        for (method in rowClass.declaredMethods) {
            if (method.name != "initialize") continue
            val params = method.parameterTypes
            if (params.size < 3 || params[2] != String::class.java) continue

            if (XposedReflectUtils.hookProtective(module, method, HOOK_ID) { chain ->
                    val entry = chain.args.getOrNull(0) ?: return@hookProtective chain.proceed()
                    val sbn = extractSbnFromEntry(entry) ?: return@hookProtective chain.proceed()
                    val config = configProvider()
                    if (!NotificationDisguisePolicy.shouldDisguise(
                            config = config,
                            pkg = sbn.packageName,
                            notificationId = sbn.id,
                            targetAppPackages = targetAppPackages
                        )
                    ) {
                        return@hookProtective chain.proceed()
                    }

                    val context = (chain.thisObject as? View)?.context
                        ?: NotificationDisguiseResolver.getContextFromObject(chain.thisObject)
                        ?: resolveSystemUiContext(classLoader)
                        ?: return@hookProtective chain.proceed()
                    val pm = context.packageManager ?: return@hookProtective chain.proceed()
                    val userId = NotificationDisguiseResolver.resolveUserId(sbn.user)
                    val resolved = NotificationDisguiseResolver.resolveTarget(pm, config, userId)
                        ?: return@hookProtective chain.proceed()

                    val updatedArgs = chain.args.toTypedArray()
                    updatedArgs[2] = resolved.displayLabel
                    chain.proceed(updatedArgs)
                }
            ) {
                count++
            }
        }
        return count
    }

    private fun hookNotificationBuilderHeaderAppName(
        module: XposedModule,
        classLoader: ClassLoader
    ): Int {
        val builderClass = XposedReflectUtils.findClassOrNull(CLASS_NOTIFICATION_BUILDER, classLoader)
            ?: return 0
        val method: Method = runCatching {
            builderClass.getDeclaredMethod("loadHeaderAppName")
        }.getOrNull() ?: return 0

        val ok = XposedReflectUtils.hookProtective(module, method, HOOK_ID) { chain ->
            val result = chain.proceed()
            val config = configProvider()
            val custom = config.customLabel.trim()
            if (!config.enabled || custom.isEmpty()) {
                return@hookProtective result
            }
            val nField = XposedReflectUtils.findFieldRecursive(builderClass, "mN")
                ?: return@hookProtective result
            val notification = runCatching { nField.get(chain.thisObject) as? Notification }
                .getOrNull() ?: return@hookProtective result
            if (notification.channelId == NotificationFactory.CHANNEL_ID &&
                notification.extras?.getString(NotificationDisguiseConfig.EXTRA_SUBSTITUTE_APP_NAME) == custom
            ) {
                custom
            } else {
                result
            }
        }
        return if (ok) 1 else 0
    }

    private fun extractSbnFromEntry(entry: Any): StatusBarNotification? {
        val viaMethod = runCatching {
            entry.javaClass.getMethod("getSbn").invoke(entry) as? StatusBarNotification
        }.getOrNull()
        if (viaMethod != null) return viaMethod
        val field = XposedReflectUtils.findFieldRecursive(entry.javaClass, "mSbn") ?: return null
        return runCatching { field.get(entry) as? StatusBarNotification }.getOrNull()
    }

    private fun checkShouldSubstituteSmallIcon(
        notifUtilClass: Class<*>,
        sbn: StatusBarNotification
    ): Boolean {
        return runCatching {
            val method = notifUtilClass.declaredMethods.firstOrNull {
                it.name == "shouldSubstituteSmallIcon" &&
                    it.parameterTypes.size == 1 &&
                    it.parameterTypes[0].isAssignableFrom(sbn.javaClass)
            } ?: return@runCatching false
            method.isAccessible = true
            (method.invoke(null, sbn) as? Boolean) == true
        }.getOrDefault(false)
    }

    private fun resolveMiuiAppIcon(
        injectorClass: Class<*>,
        classLoader: ClassLoader,
        appInfo: ApplicationInfo,
        pm: PackageManager,
        userId: Int
    ): Drawable? {
        val manager = resolveAppIconsManager(classLoader, injectorClass)
        if (manager != null) {
            val icon = runCatching {
                val method = manager.javaClass.getMethod(
                    "getAppIcon",
                    ApplicationInfo::class.java,
                    PackageManager::class.java,
                    Int::class.javaPrimitiveType
                )
                method.invoke(manager, appInfo, pm, userId) as? Drawable
            }.getOrNull()
            if (icon != null) return icon
        }
        return runCatching { pm.getApplicationIcon(appInfo) }.getOrNull()
    }

    private fun resolveMiuiAppIconBitmap(
        classLoader: ClassLoader,
        targetPkg: String,
        userId: Int
    ): Bitmap? {
        val injectorClass = XposedReflectUtils.findClassOrNull(CLASS_INFLATER_INJECTOR, classLoader)
        val manager = resolveAppIconsManager(classLoader, injectorClass) ?: return null
        return runCatching {
            val method = manager.javaClass.getMethod(
                "getAppIconBitmap",
                String::class.java,
                Int::class.javaPrimitiveType
            )
            method.invoke(manager, targetPkg, userId) as? Bitmap
        }.getOrNull()
    }

    private fun resolveAppIconsManager(
        classLoader: ClassLoader,
        injectorClass: Class<*>?
    ): Any? {
        if (injectorClass != null) {
            val fromField = runCatching {
                val field = injectorClass.getDeclaredField("sAppIconManager")
                field.isAccessible = true
                field.get(null)
            }.getOrNull()
            if (fromField != null) return fromField
        }
        val appIconsClass = XposedReflectUtils.findClassOrNull(CLASS_APP_ICONS_MANAGER, classLoader)
            ?: return null
        val depClass = XposedReflectUtils.findClassOrNull(CLASS_DEPENDENCY, classLoader)
            ?: return null
        return runCatching {
            depClass.getMethod("get", Class::class.java).invoke(null, appIconsClass)
        }.getOrNull()
    }

    private fun resolveSystemUiContext(classLoader: ClassLoader): Context? {
        val appClass = XposedReflectUtils.findClassOrNull(CLASS_SYSTEMUI_APPLICATION, classLoader)
            ?: return null
        return runCatching {
            appClass.getMethod("getContext").invoke(null) as? Context
        }.getOrNull()
    }

    private fun invokeSingleArg(target: Any, methodName: String, argType: Class<*>, value: Any) {
        runCatching {
            val method = target.javaClass.getMethod(methodName, argType)
            method.invoke(target, value)
        }
    }

    companion object {
        private const val TAG = "BlackBoxSRT"
        private const val HOOK_ID = "systemui_notification_disguise"
        const val TARGET_PROCESS_PACKAGE = "com.android.systemui"

        private const val CLASS_ASYNC_INFLATION_TASK =
            "com.android.systemui.statusbar.notification.row.NotificationContentInflater\$AsyncInflationTask"
        private const val CLASS_INFLATER_INJECTOR =
            "com.android.systemui.statusbar.notification.row.NotificationContentInflaterInjector"
        private const val CLASS_NOTIFICATION_UTIL =
            "com.android.systemui.statusbar.notification.NotificationUtil"
        private const val CLASS_EXPANDABLE_ROW =
            "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow"
        private const val CLASS_APP_ICONS_MANAGER =
            "com.miui.systemui.graphics.AppIconsManager"
        private const val CLASS_DEPENDENCY =
            "com.android.systemui.Dependency"
        private const val CLASS_SYSTEMUI_APPLICATION =
            "com.android.systemui.SystemUIApplication"
        private const val CLASS_NOTIFICATION_BUILDER =
            "android.app.Notification\$Builder"
    }
}
