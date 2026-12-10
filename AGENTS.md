# AGENTS.md

Non-discoverable constraints and landmines for working in this repository.

## Device & ROM Adaptation Workflow
- Follow `.agents/skills/add-device-profile/SKILL.md` whenever adding a phone, tablet, SoC, or OEM ROM profile.

## Signing, Secrets & ADB Safety
- `signing.properties` and `*.jks` are local-only: never commit, print, read, or overwrite them.
- `app/build.gradle.kts` silently falls back to debug signing when `signing.properties` is absent; verify release builds with `/home/liusq/Android/Sdk/build-tools/35.0.1/apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk` and check `META-INF/xposed/module.prop` + `scope.list` before shipping.
- Treat connected ADB devices as strictly read-only unless explicitly asked: never install APKs, wake screens, launch activities, or mutate device state.

## LSPosed API 102 & Keep-Alive Landmines
- `app/src/main/resources/META-INF/xposed/module.prop` sets `staticScope=true` (`system` + `com.android.systemui`): never add runtime `requestScope()` calls or scope-prompt UI buttons.
- Never hook `forceStopPackage` (or `signalStopProcessesLocked` when `allowRestart == false`) in `system_server` plugins; manual user force-stop must always remain functional.
- In batch `int[] uids` / `int[] pids` hooks (such as MIUI/HyperOS `Greeze` / `SmartPower`), always filter into a newly allocated `IntArray` preserving non-target entries rather than returning an empty array or mutating in place.
- Keep `StreamSettings.applyRootKeepAlive` defaulting to `false`; any `su` command added to a `RootKeepAliveAdapter` must be scoped solely to `packageName` / current PID and paired with a symmetric `revert()`.

## Streaming, GL Preview & Hardware Constraints
- StreamPack 3.2.1 defers `setTargetRotation()` while streaming until `stopStream()`. Pass the live rotation from `DisplayManager.getDisplay(Display.DEFAULT_DISPLAY).rotation` as `defaultRotation` at stream startup in `StreamPackEngine.kt`—never hardcode `Surface.ROTATION_0` (portrait-natural tablets held in landscape will otherwise encode sideways portrait video).
- Never acquire `StreamPackEngine.mutex` in preview surface attach/resize/detach paths (`mutex` is held across blocking SRT `open()` calls); use `previewLock`, and keep `WatermarkSurfaceProcessor.detachPreviewSurfaceSync()` bounded (500 ms) so `onSurfaceTextureDestroyed` destroys the preview `EGLSurface` before `surface.release()` without ANRing the UI thread.
- Always pass encoder `(referenceWidth, referenceHeight)`—not preview viewport dimensions—to `WatermarkSurfaceProcessor.drawOverlayQuad(...)` so watermark sizing and placement in the live preview match the encoded SRT output.
- MediaMTX requires SRT `passphrase` and `pbkeylen` as top-level query parameters in `SrtUriBuilder`; never embed them inside `streamid=publish:<path>`.
- Gate `0.6x` ultrawide UI options on `DeviceProfile.cameraPreferences().preferWideAngle`, and keep `video/av01` in `forbiddenMimeTypes` on SoCs lacking hardware AV1 encode (e.g., SM8550, SM8475).
