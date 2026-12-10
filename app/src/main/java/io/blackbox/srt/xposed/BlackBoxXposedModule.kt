package io.blackbox.srt.xposed

import android.content.SharedPreferences
import android.util.Log
import io.blackbox.srt.xposed.plugins.AospAndroid15FgsHookPlugin
import io.blackbox.srt.xposed.plugins.AospKeepAliveHookPlugin
import io.blackbox.srt.xposed.plugins.AospNotificationDisguiseHookPlugin
import io.blackbox.srt.xposed.plugins.ColorOs15GuardHookPlugin
import io.blackbox.srt.xposed.plugins.MiuiHyperOsGuardHookPlugin
import io.blackbox.srt.xposed.plugins.NotificationDisguiseConfig
import io.blackbox.srt.xposed.plugins.SystemUiNotificationDisguiseHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

/**
 * LSPosed / libxposed API 102 module entry point bundled inside the main APK.
 *
 * Keep-alive & NMS hooks run inside `system_server` (`system`), and notification rendering
 * disguise hooks are statically scoped via `module.prop` (`staticScope=true`) + `scope.list`
 * inside `com.android.systemui`, affecting only `io.blackbox.srt` / `io.blackbox.srt.debug`.
 */
class BlackBoxXposedModule : XposedModule() {

    private val targetAppPackages = setOf(
        "io.blackbox.srt",
        "io.blackbox.srt.debug"
    )

    private val plugins: List<RomHookPlugin> = listOf(
        AospAndroid15FgsHookPlugin(),
        AospKeepAliveHookPlugin(),
        ColorOs15GuardHookPlugin(),
        MiuiHyperOsGuardHookPlugin(),
        AospNotificationDisguiseHookPlugin { disguiseConfig }
    )

    private val systemUiDisguiseHook = SystemUiNotificationDisguiseHook { disguiseConfig }

    @Volatile
    private var keepAliveEnabled = true

    @Volatile
    private var streamActive = false

    @Volatile
    private var disguiseConfig = NotificationDisguiseConfig()

    @Volatile
    private var isSystemServerProcess = false

    @Volatile
    private var systemServerClassLoader: ClassLoader? = null

    @Volatile
    private var systemUiClassLoader: ClassLoader? = null

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, _ ->
        readFlags(prefs)
    }

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        super.onModuleLoaded(param)
        isSystemServerProcess = param.isSystemServer
        initRemotePrefs()
        log(
            Log.INFO,
            TAG,
            "Module loaded in ${param.processName} (systemServer=${param.isSystemServer}), API $apiVersion"
        )
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        super.onSystemServerStarting(param)
        isSystemServerProcess = true
        initRemotePrefs()
        systemServerClassLoader = param.classLoader
        val totalHooks = installSystemServerHooks(param.classLoader)
        log(Log.INFO, TAG, "SystemServer hooks initialized ($totalHooks total hooks)")
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        super.onPackageReady(param)
        if (param.packageName == SystemUiNotificationDisguiseHook.TARGET_PROCESS_PACKAGE && param.isFirstPackage) {
            isSystemServerProcess = false
            initRemotePrefs()
            systemUiClassLoader = param.classLoader
            val count = systemUiDisguiseHook.hookSystemUi(this, param.classLoader, targetAppPackages)
            log(Log.INFO, TAG, "SystemUI hooks initialized ($count total hooks)")
        }
    }

    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        param.setSavedInstanceState(if (isSystemServerProcess) systemServerClassLoader else systemUiClassLoader)
        return true
    }

    override fun onHotReloaded(param: XposedModuleInterface.HotReloadedParam) {
        super.onHotReloaded(param)
        for (handle in param.oldHookHandles) {
            runCatching { handle.unhook() }
        }
        initRemotePrefs()
        if (isSystemServerProcess) {
            val cl = (param.savedInstanceState as? ClassLoader)
                ?: Thread.currentThread().contextClassLoader
                ?: ClassLoader.getSystemClassLoader()
            systemServerClassLoader = cl
            val totalHooks = installSystemServerHooks(cl)
            log(
                Log.INFO,
                TAG,
                "Hot-reloaded module in system_server; cleaned ${param.oldHookHandles.size} old handle(s), re-installed $totalHooks hook(s)"
            )
        } else if (systemUiClassLoader != null || param.savedInstanceState != null) {
            val cl = (param.savedInstanceState as? ClassLoader)
                ?: systemUiClassLoader
                ?: Thread.currentThread().contextClassLoader
            if (cl != null) {
                systemUiClassLoader = cl
                val count = systemUiDisguiseHook.hookSystemUi(this, cl, targetAppPackages)
                log(
                    Log.INFO,
                    TAG,
                    "Hot-reloaded SystemUI hooks; cleaned ${param.oldHookHandles.size} old handle(s), re-installed $count hook(s)"
                )
            }
        } else {
            log(Log.INFO, TAG, "Hot-reloaded module; cleaned ${param.oldHookHandles.size} old handle(s)")
        }
    }

    private fun installSystemServerHooks(classLoader: ClassLoader): Int {
        var totalHooks = 0
        for (plugin in plugins) {
            runCatching {
                if (plugin.shouldApply(classLoader)) {
                    totalHooks += plugin.hookSystemServer(
                        module = this,
                        classLoader = classLoader,
                        targetAppPackages = targetAppPackages,
                        isProtectionActive = { keepAliveEnabled },
                        isStreamOomProtectionActive = { keepAliveEnabled && streamActive }
                    )
                }
            }.onFailure { t ->
                log(Log.WARN, TAG, "Plugin ${plugin.id} error", t)
            }
        }
        return totalHooks
    }

    private fun initRemotePrefs() {
        if ((frameworkProperties and XposedInterface.PROP_CAP_REMOTE) == 0L) return
        runCatching {
            val prefs = getRemotePreferences(XposedServiceBridge.PREFS_GROUP)
            readFlags(prefs)
            prefs.registerOnSharedPreferenceChangeListener(prefListener)
        }.onFailure { t ->
            log(Log.WARN, TAG, "RemotePreferences unavailable, using defaults: ${t.message}")
        }
    }

    private fun readFlags(prefs: SharedPreferences) {
        keepAliveEnabled = prefs.getBoolean(XposedServiceBridge.KEY_KEEPALIVE_ENABLED, true)
        streamActive = prefs.getBoolean(XposedServiceBridge.KEY_STREAM_ACTIVE, false)
        disguiseConfig = NotificationDisguiseConfig(
            enabled = prefs.getBoolean(XposedServiceBridge.KEY_NOTIF_DISGUISE_ENABLED, true),
            targetPackage = prefs.getString(
                XposedServiceBridge.KEY_NOTIF_DISGUISE_PKG,
                NotificationDisguiseConfig.DEFAULT_TARGET_PACKAGE
            ) ?: NotificationDisguiseConfig.DEFAULT_TARGET_PACKAGE,
            customLabel = prefs.getString(XposedServiceBridge.KEY_NOTIF_DISGUISE_LABEL, "") ?: ""
        )
    }

    companion object {
        private const val TAG = "BlackBoxSRT"
    }
}
