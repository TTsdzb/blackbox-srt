# OEM ROM Guard Hooks Checklist

Verified `system_server` hook patterns across supported OEM frameworks. Always verify exact class names, method names, and parameter signatures against the target device's decompiled `/system/framework/<oem>-services.jar` before adding hooks.

## Mandatory Safety Invariants

1. **Scope strictly to BlackBox packages**: only alter behavior when `isProtectionActive()` is true and arguments/UIDs/PIDs resolve to `targetAppPackages` (`io.blackbox.srt`, `io.blackbox.srt.debug`).
2. **Never hook `forceStopPackage`**: never hook `ActivityManagerService.forceStopPackage*`, `ProcessManagerService.forceStopPackage`, `ProcessCleanerBase.forceStopPackage`, `ProcessKiller.forceStopPackage`, or `AutoStartManagerService.signalStopProcessesLocked` (when `allowRestart == false`), so manual user force-stop always terminates the app.
3. **Preserve batch array & return invariants**: for batch APIs taking `int[] uids` or `int[] pids` and returning `List<Integer>` (e.g., `GreezeManagerService.freezeUids` / `freezePids`), copy non-target IDs into a fresh `IntArray` and call `chain.proceed(newArgs)` instead of mutating the caller's array or short-circuiting unrelated UIDs/PIDs.
4. **Always use `ExceptionMode.PROTECTIVE`**: hook via `XposedReflectUtils.hookProtective(...)` so unexpected OEM OTA signature changes degrade gracefully instead of crashing `system_server`.
5. **Distinguish positional `int` args**: only map `Int` arguments to `uid` at verified parameter indices (`uidArgIndices`) so `userId`, `policy`, `pid`, or caller flags are never mistaken for UIDs.

---

## ColorOS (`oplus-services.jar` — OnePlus Ace 3 / SM8550)

Verified in `ColorOs15GuardHookPlugin.kt`:
- `com.android.server.hans.OplusHansImportance`: `isImportantPkg` (4 params) -> `true`
- `com.android.server.hans.freeze.HansCGroup`: `hansFreezeLocked`, `freezeByCgroupV2` -> `false`
- `com.android.server.am.OplusHansManager`:
  - `nwPowerSetFirewall` (`allow == false`) -> skip deny
  - `nwPowerDestroySocketForProc` -> skip
  - `isOnDeviceIdleWhitelist`, `inCachedFreezeWhiteList`, `inCachedFreezeKillWhiteList`, `isAllowStart`, `isAllowBootStart`, `isAllowStartService`, `isAllowBindService` -> `true`
  - `restrictRStateNonKeyProcsNet`, `checkStartServiceIfRestricted`, `checkBumpServiceIfRestricted`, `checkAlarmIfRestricted` -> `false`
- `com.android.server.hans.config.AbnormalKillPolicyManager`: `killAbnormalApp` -> skip
- `com.android.server.am.OplusAthenaAmManager`: `proactiveCleanUpProcessWithCheck`, `proactiveCleanUpProcess` -> skip (`forceStopPackage` untouched)
- `com.android.server.am.OplusOsenseKillAction`: `supportProactiveClean` -> `false`
- `com.android.server.am.ActiveServicesExtImpl`: `checkAllowIfAppStartModeNotNormal` -> `true`; `delayRestartServices`, `interceptStartServiceLockedAfterStartMode` -> `false`

Root CLI verified notes:
- `cmd appops set <pkg> AUTO_START allow` works on ColorOS 15.

---

## MIUI 14 / HyperOS (`miui-services.jar` — Xiaomi Pad 6 Pro / SM8475)

Verified in `MiuiHyperOsGuardHookPlugin.kt` (Android 13 / MIUI 14 `V140`):
- `com.miui.server.greeze.GreezeManagerService`:
  - `freezeProcess(RunningProcess, ...)` -> `false`
  - `freezeAction(int uid, ...)` -> `false`
  - `freezeUids(int[] uids, ...)` & `freezePids(int[] pids, ...)` -> filter target UIDs/PIDs into fresh `IntArray`
  - `closeSocketForAurogon(int)` / `closeSocketForAurogon(int[])` -> skip / filter
  - `isNeedCachedAlarmForAurogon(int uid)` -> `false`
  - `updateAurogonUidRule(int uid, boolean allow)` (`allow == true` restricts in extreme mode) -> skip only when `allow == true`
- `com.miui.server.greeze.AurogonImmobulusMode`:
  - `checkAppStatusForFreeze`, `freezeActionForImmobulus`, `freezeActionForLaunchMode`, `isNeedRestictNetworkPolicy` (note MIUI spelling `Restict`) -> `false`
  - `forceStopAppForImmobulus` (Aurogon's automated wakeup killer, distinct from user `forceStopPackage`) -> skip
- `com.miui.server.smartpower.PowerFrozenManager`: `frozenProcess` -> `false`
- `com.miui.server.smartpower.SmartPowerPolicyManager`:
  - `isProcessHibernationWhiteList`, `isAppHibernationWhiteList`, `isNoRestrictApp` -> `true`
  - `shouldInterceptProviderLocked`, `shouldInterceptBroadcastLocked`, `shouldInterceptAlarmLocked`, `shouldInterceptService` -> `false`
- `com.android.server.am.SmartPowerService`: `shouldInterceptAlarm`, `shouldInterceptBroadcast`, `shouldInterceptProvider`, `shouldInterceptService` -> `false`
- `com.android.server.am.ProcessManagerService`:
  - `isInWhiteList`, `isAllowAutoStart` -> `true`
  - `isTrimMemoryEnable`, `isForceStopEnable` -> `false` (prevents background cleaner escalation to `KILL_LEVEL_FORCE_STOP`; `forceStopPackage` untouched)
- `com.android.server.am.ProcessCleanerBase`: `isInWhiteListLock` -> `true`
- `com.android.server.am.ProcessMemoryCleaner`: `killProcess`, `killPackage` -> `0L`
- `com.android.server.am.ProcessKiller`: `killApplication` -> `false`; `killBackgroundApplication`, `trimMemory` -> skip (`forceStopPackage` untouched)
- `com.android.server.am.PeriodicCleanerService`: `canCleanPackage` -> `false`
- `com.android.server.am.AutoStartManagerService` & `AutoStartManagerServiceStubImpl`: `isAllowStartService`, `canRestartServiceLocked` -> `true` (`signalStopProcessesLocked` untouched)
- `com.android.server.am.ActiveServiceManagementImpl`: `canRestartServiceLocked`, `canBindService` -> `true`

Root CLI verified notes:
- Binder service name is `greezer` (`dumpsys greezer`), NOT `greeze`.
- `cmd appops set <pkg> AUTO_START allow` fails on MIUI 14; use numeric op `10008` (`cmd appops set <pkg> 10008 allow` / `default`).
