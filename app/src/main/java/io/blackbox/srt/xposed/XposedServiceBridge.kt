package io.blackbox.srt.xposed

import android.content.SharedPreferences
import android.util.Log
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class XposedServiceState(
    val connected: Boolean = false,
    val frameworkName: String = "",
    val frameworkVersion: String = "",
    val apiVersion: Int = 0,
    val scopeContainsSystemServer: Boolean = false,
    val scopeContainsSystemUi: Boolean = false,
    val remotePrefsSupported: Boolean = false,
    val scopeList: List<String> = emptyList()
)

/**
 * Bridges the app UI/service process with the LSPosed API 102 framework service
 * via `io.github.libxposed:service` (`XposedServiceHelper`).
 */
object XposedServiceBridge {
    private const val TAG = "XposedServiceBridge"
    const val SYSTEM_SERVER_SCOPE = "system"
    const val SYSTEM_UI_SCOPE = "com.android.systemui"
    const val PREFS_GROUP = "blackbox_keepalive"
    const val KEY_KEEPALIVE_ENABLED = "keepalive_enabled"
    const val KEY_STREAM_ACTIVE = "stream_active"
    const val KEY_NOTIF_DISGUISE_ENABLED = "notif_disguise_enabled"
    const val KEY_NOTIF_DISGUISE_PKG = "notif_disguise_pkg"
    const val KEY_NOTIF_DISGUISE_LABEL = "notif_disguise_label"

    private val _state = MutableStateFlow(XposedServiceState())
    val state: StateFlow<XposedServiceState> = _state.asStateFlow()

    @Volatile
    private var registered = false

    @Volatile
    private var boundService: XposedService? = null

    fun init() {
        if (registered) return
        registered = true
        runCatching {
            XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
                override fun onServiceBind(service: XposedService) {
                    boundService = service
                    refreshState(service)
                    Log.i(
                        TAG,
                        "Bound to ${service.frameworkName} ${service.frameworkVersion} (API ${service.apiVersion})"
                    )
                }

                override fun onServiceDied(service: XposedService) {
                    if (boundService === service) {
                        boundService = null
                        _state.value = XposedServiceState()
                    }
                    Log.w(TAG, "XposedService disconnected")
                }
            })
        }.onFailure { t ->
            Log.w(TAG, "XposedServiceHelper register failed: ${t.message}")
        }
    }

    fun refreshScope() {
        boundService?.let { refreshState(it) }
    }

    fun requestSystemServerScope(onResult: (Boolean, String) -> Unit) {
        requestScope(listOf(SYSTEM_SERVER_SCOPE), onResult)
    }

    fun requestSystemUiScope(onResult: (Boolean, String) -> Unit) {
        requestScope(listOf(SYSTEM_UI_SCOPE), onResult)
    }

    private fun requestScope(scopes: List<String>, onResult: (Boolean, String) -> Unit) {
        val service = boundService ?: run {
            onResult(false, "未连接到 LSPosed API 102 服务")
            return
        }
        runCatching {
            service.requestScope(
                scopes,
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: MutableList<String>) {
                        refreshState(service)
                        onResult(true, "已授权作用域: ${approved.joinToString()}")
                    }

                    override fun onScopeRequestFailed(message: String) {
                        onResult(false, "作用域请求失败: $message")
                    }
                }
            )
        }.onFailure { t ->
            onResult(false, t.message ?: t.javaClass.simpleName)
        }
    }

    /**
     * Pushes in-memory keep-alive flags to LSPosed remote preferences so system_server hooks
     * adjust behavior dynamically without touching disk configs or invoking `su`.
     */
    fun syncKeepAlivePreference(enabled: Boolean, streamActive: Boolean) {
        editRemotePreferences("syncKeepAlivePreference") { edit ->
            edit.putBoolean(KEY_KEEPALIVE_ENABLED, enabled)
                .putBoolean(KEY_STREAM_ACTIVE, streamActive)
        }
    }

    /**
     * Pushes ongoing notification disguise config to LSPosed remote preferences for
     * `system_server` and `com.android.systemui` hooks.
     */
    fun syncNotificationDisguisePreference(
        enabled: Boolean,
        targetPackage: String,
        customLabel: String
    ) {
        editRemotePreferences("syncNotificationDisguisePreference") { edit ->
            edit.putBoolean(KEY_NOTIF_DISGUISE_ENABLED, enabled)
                .putString(KEY_NOTIF_DISGUISE_PKG, targetPackage)
                .putString(KEY_NOTIF_DISGUISE_LABEL, customLabel)
        }
    }

    private fun editRemotePreferences(
        caller: String,
        block: (SharedPreferences.Editor) -> Unit
    ) {
        val service = boundService ?: return
        if ((service.frameworkProperties and XposedService.PROP_CAP_REMOTE) == 0L) return
        runCatching {
            val prefs: SharedPreferences = service.getRemotePreferences(PREFS_GROUP)
            prefs.edit().apply(block).apply()
        }.onFailure { t ->
            Log.w(TAG, "$caller failed: ${t.message}")
        }
    }

    private fun refreshState(service: XposedService) {
        val scope = runCatching { service.scope }.getOrDefault(emptyList())
        val remoteSupported =
            (service.frameworkProperties and XposedService.PROP_CAP_REMOTE) != 0L
        _state.value = XposedServiceState(
            connected = true,
            frameworkName = service.frameworkName,
            frameworkVersion = service.frameworkVersion,
            apiVersion = service.apiVersion,
            scopeContainsSystemServer = SYSTEM_SERVER_SCOPE in scope,
            scopeContainsSystemUi = SYSTEM_UI_SCOPE in scope,
            remotePrefsSupported = remoteSupported,
            scopeList = scope
        )
    }
}
