# Architecture

VApp runs unmodified third-party APKs **inside its own process**, without patching or
re-signing them. This document explains how that works and the one place where our
setup deliberately differs from the reference.

## Process model

```
com.vapp                      <- host process :app (targetSdk 35)
  └─ com.vapp:p0 … com.vapp:p7 <- guest slots, declared by :vapp's manifest
```

- The host process only runs the UI (the cloned-app grid, settings).
- Each guest runs in a pooled process `:pN`. `VActivityThread` (thread-local) holds
  the identity of the guest currently executing in that process: `packageName`,
  `userId`, `processName`.
- Binder services (PMS/AMS) live in the host process and are reached from guest
  processes through a `ServiceManager` hook, so `PackageManager`/`ActivityManager`
  calls inside a guest are answered by the engine, not by the real system.

## Subsystems (built in this order)

| Stage | Subsystem | Owns |
|---|---|---|
| 4 | Bootstrap | hidden-API exemption, process pool, binder registry, `HackAppComponentFactory` |
| 5 | PMS | APK parsing, per-user install table, `IPackageManager` hook |
| 6 | AMS | `startActivity` → stub mapping, task/launchMode translation, results |
| 7 | Guest env | `DexClassLoader`, `Resources`, `ContextImpl`, per-clone data dirs |
| 8 | Components | Service/Provider/Receiver/Job/VPN proxies, native libs, settings parity |

Stub components are declared **once** in `:vapp`'s manifest and reused by every guest
through a slot table, so the host manifest stays free of per-app component declarations.

## The targetSdk question

The requirement is: host targets 35, `:vapp` targets 28.

A **library's `targetSdk` is not honoured at runtime.** Android reads
`targetSdkVersion` from the installed APK, and that is always `:app`'s value (35). So
`:vapp` declaring `targetSdk = 28` documents intent but changes nothing on-device by
itself.

To actually get the pre-29 behaviour the engine needs while the host targets 35:

1. **Legacy storage** — `android:requestLegacyExternalStorage="true"` in the host
   manifest keeps direct `/sdcard` paths working.
2. **Hidden-API exemption** — `com.vapp.core.engine.HiddenApi` reflectively calls
   `VMRuntime.setHiddenApiExemptions([ "L" ])` after unsealing the reflection filters.
   Without this, a targetSdk-35 host is hard-blocked from `ActivityThread` internals and
   the engine cannot start at all. This is the highest-risk piece of the whole project
   and is implemented first (Stage 4).
3. **Guest targetSdk spoofing** — every guest's `ApplicationInfo.targetSdkVersion` is
   rewritten to the value from *its own* manifest, so cloned apps see the targetSdk they
   were built against. This matters far more for compatibility than the host's value.

## Third-party policy

- No code from the reference's `Bcore` module (Java, AIDL or native) is used.
- No `me.weishu:free_reflection` — replaced by `HiddenApi`/`Reflect`.
- The UI takes a **design** reference from NewBlackbox (app grid + installer screen +
  colour tokens) only. No source or resources are copied, and no third-party UI
  libraries are used — the widgets are ours. See `NOTICE` and `docs/REFERENCE.md`.

## Status

| Stage | State |
|---|---|
| 4 Bootstrap | `HiddenApi`, `Engine`, `VClient`, `StubActivity0..7`, `HackAppComponentFactory`, `GuestClassLoader` |
| 5 PMS | `ApkArchive`, `InstallTable`, `VPaths`, `GuestPackage`, `GuestResolver`, `VPackageManagerService`, `PackageManagerHook` |
| 6 AMS | not started — `launchApk` refuses guest targets instead of starting them unsandboxed |
| 7 Guest env | class loader registry exists; `DexClassLoader`/`Resources`/`ContextImpl` work pending |
| 8 Components | not started |

Known limitation at this stage: only the **base** APK is copied, so split-APK apps
cannot be cloned yet.

