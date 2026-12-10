package io.blackbox.srt

import android.app.Application
import io.blackbox.srt.config.ConfigRepository
import io.blackbox.srt.device.DeviceMatchContext
import io.blackbox.srt.device.DeviceProfile
import io.blackbox.srt.device.DeviceProfileRegistry
import io.blackbox.srt.device.KeepAliveReport
import io.blackbox.srt.xposed.XposedServiceBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class BlackBoxApp : Application() {

    lateinit var matchContext: DeviceMatchContext
        private set

    lateinit var deviceProfile: DeviceProfile
        private set

    /**
     * Lazy so Direct Boot (`XposedProvider` pre-unlock init) never reads credential-encrypted
     * SharedPreferences before user unlock.
     */
    val configRepository: ConfigRepository by lazy {
        ConfigRepository(applicationContext, deviceProfile)
    }

    private val _keepAliveReport = MutableStateFlow<KeepAliveReport?>(null)
    val keepAliveReport: StateFlow<KeepAliveReport?> = _keepAliveReport.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        instance = this
        // Forkers can call DeviceProfileRegistry.register(MyCustomDeviceProfile()) here
        // before resolve() is invoked.
        matchContext = DeviceMatchContext.fromCurrentDevice()
        deviceProfile = DeviceProfileRegistry.resolve(matchContext)
        XposedServiceBridge.init()
    }

    fun updateKeepAliveReport(report: KeepAliveReport) {
        _keepAliveReport.value = report
    }

    companion object {
        @Volatile
        lateinit var instance: BlackBoxApp
            private set
    }
}
