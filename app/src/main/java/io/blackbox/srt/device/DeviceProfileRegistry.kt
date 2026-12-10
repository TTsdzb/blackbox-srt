package io.blackbox.srt.device

import io.blackbox.srt.device.profiles.GenericDeviceProfile
import io.blackbox.srt.device.profiles.OnePlusAce3ColorOs15Profile
import io.blackbox.srt.device.profiles.XiaomiPad6ProProfile
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Central registry for [DeviceProfile] implementations.
 * Profiles are evaluated in descending order of [DeviceProfile.priority].
 */
object DeviceProfileRegistry {
    private val profiles = CopyOnWriteArrayList<DeviceProfile>()

    init {
        registerDefaults()
    }

    fun registerDefaults() {
        profiles.clear()
        profiles.add(OnePlusAce3ColorOs15Profile())
        profiles.add(XiaomiPad6ProProfile())
        profiles.add(GenericDeviceProfile())
    }

    fun register(profile: DeviceProfile) {
        profiles.removeAll { it.id == profile.id }
        profiles.add(profile)
    }

    fun all(): List<DeviceProfile> = profiles.sortedByDescending { it.priority }

    fun resolve(ctx: DeviceMatchContext = DeviceMatchContext.fromCurrentDevice()): DeviceProfile {
        return profiles
            .sortedByDescending { it.priority }
            .firstOrNull { it.matches(ctx) }
            ?: GenericDeviceProfile()
    }
}
