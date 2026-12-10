---
name: add-device-profile
description: >-
  Guides adding a new Android device and OEM ROM adaptation profile to BlackBox SRT,
  covering read-only ADB probing, OEM framework jar decompilation, DeviceProfile,
  RootKeepAliveAdapter, RomHookPlugin implementation, and verification. Use when
  adapting BlackBox SRT to a new phone, tablet, SoC, or OEM ROM (ColorOS, MIUI,
  HyperOS, OriginOS, OneUI, MagicOS, etc.).
---

# Add Device Profile & OEM ROM Adaptation

Follow this runbook when adding hardware camera/encoder presets, root keep-alive fallbacks, and LSPosed `system_server` guard hooks for a new Android device or OEM ROM.

## 1. Probe Device Hardware & ROM (Read-Only ADB)

Run the read-only probe script from the skill directory (optionally pass an ADB serial):

```bash
./.agents/skills/add-device-profile/scripts/probe_device.sh [serial]
```

Record the verified baseline:
- Identity & ROM props: `ro.product.manufacturer`, `ro.product.brand`, `ro.product.model`, `ro.product.device`, `ro.soc.model`, `ro.board.platform`, `ro.build.version.sdk`, and OEM ROM props (`ro.build.version.oplusrom`, `ro.mi.os.version.name`, `ro.miui.ui.version.name`, etc.).
- Cameras: rear/front IDs, `zoomRatioRange` (whether `0.6x` ultrawide is supported or minimum zoom is `1.0x`), and `availableVideoStabilizationModes` (`[0, 1]` for EIS).
- Hardware encoders: `c2.*` / `OMX.*` video encoders from `/vendor/etc/media_codecs*.xml`, checking whether hardware HEVC/AVC exist and whether hardware AV1 encode is absent (forbid `video/av01` if absent so MediaCodec never falls back to CPU).
- System services & CLI behavior: verify `service list`, `cmd deviceidle whitelist`, `am get-standby-bucket`, and OEM `cmd appops` operation names/numeric IDs (for example, MIUI uses `10008` instead of `AUTO_START`).

Never install APKs, wake screens, launch activities, or mutate device state during probing.

## 2. Pull & Decompile OEM Framework Jars

Pull `/system/framework/services.jar` and any OEM services jar (e.g., `oplus-services.jar`, `miui-services.jar`) into `/tmp/<rom>_inspect/` and decompile with `jadx`:

```bash
mkdir -p /tmp/rom_inspect
adb -s <serial> pull /system/framework/services.jar /tmp/rom_inspect/
adb -s <serial> pull /system/framework/miui-services.jar /tmp/rom_inspect/   # or oplus-services.jar
HOME=/tmp/jadx_home jadx -d /tmp/rom_inspect/oem_src /tmp/rom_inspect/miui-services.jar
```

Identify exact OEM freezer, smartpower, background cleaner, autostart, and service restart classes/methods. Consult [rom-hooks-checklist.md](./references/rom-hooks-checklist.md) for verified ColorOS and MIUI/HyperOS targets and mandatory safety invariants.

## 3. Implement Profile, Root Adapter & Guard Hook Plugin

1. **ROM detection (`DeviceProfile.kt`)**: if the target ROM uses a new system property, update `DeviceMatchContext.resolveRomInfo(...)` / `fromCurrentDevice()`.
2. **Device profile (`app/src/main/java/io/blackbox/srt/device/profiles/<Device>Profile.kt`)**:
   - Implement `DeviceProfile` (`priority = 100`, unique `id`).
   - Match exact `model` / `device` codename first, plus `brand + socModel + romName` fallback.
   - Set `cameraPreferences()` (`preferredCameraId`, `defaultZoomRatio`, `preferWideAngle`, EIS, 720p@24fps) and `encoderPreferences()` (`preferredMimeTypes`, `forbiddenMimeTypes`).
3. **Root adapter (`app/src/main/java/io/blackbox/srt/device/root/<Rom>RootKeepAliveAdapter.kt`)**:
   - Extend `GenericRootKeepAliveAdapter` with only non-destructive, reversible `extraCommands` and matching `extraRevertCommands`.
4. **LSPosed plugin (`app/src/main/java/io/blackbox/srt/xposed/plugins/<Rom>GuardHookPlugin.kt`)**:
   - Implement `RomHookPlugin`, strictly scoping all hooks to `targetAppPackages` + `isProtectionActive()` + `XposedInterface.ExceptionMode.PROTECTIVE`.
   - For batch `int[] uids` / `int[] pids` methods returning `List<Integer>`, copy non-target entries into a new `IntArray` instead of mutating or dropping non-target entries.
   - **Never hook `forceStopPackage`** (or `signalStopProcessesLocked` when `allowRestart == false`) so manual user force-stop always succeeds.

## 4. Wire Registry, Xposed Module & Adaptive UI

1. Register the new `DeviceProfile` inside `DeviceProfileRegistry.registerDefaults()`.
2. Add the new `RomHookPlugin` instance to `BlackBoxXposedModule.plugins`.
3. Verify `MainActivity.kt` lens chips adapt to `app.deviceProfile.cameraPreferences().preferWideAngle` (hiding `0.6x` ultrawide on devices without ultrawide support).

## 5. Verify with Tests, Build & Post-Reboot Check

1. Add JVM unit tests in `app/src/test/java/io/blackbox/srt/device/DeviceProfileRegistryTest.kt` (matching, camera/encoder prefs, `resolveRomInfo`, non-collision) and `app/src/test/java/io/blackbox/srt/xposed/<Rom>GuardHookPluginTest.kt` (reflection matching & `IntArray` filtering).
2. Run unit tests and build release APK:
   ```bash
   ./gradlew testDebugUnitTest assembleRelease
   ```
3. After user installs and enables `system` scope in LSPosed + reboots the target device, verify cleanly (read-only):
   - `adb -s <serial> logcat -d -s BlackBoxSRT` shows `[<plugin_id>] Hooked <N> ... method(s)` with zero exceptions.
   - App diagnostics section displays the expected `DeviceProfile.id` and `LSPosed API 102 (system ✓)`.
