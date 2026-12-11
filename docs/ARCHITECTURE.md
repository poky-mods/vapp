# Architecture

VApp runs unmodified third-party APKs **inside its own process**, without patching or
re-signing them. This document explains how that works.

## Process model

```
com.vapp                        <- host process :app (targetSdk 35)
  └─ com.vapp:vp0 … :vp3         <- guest slots, declared by :vapp's manifest
```

- The host process only runs the UI (the cloned-app grid, settings).
- Each guest runs in a pooled process `:vpN`. `VClient` holds the identity of the guest
  currently executing on the calling thread: `packageName`, `userId`, `processName`.
- Binder services (PMS/AMS) live in the host process and are reached from guest
  processes through a `ServiceManager` hook, so `PackageManager`/`ActivityManager`
  calls inside a guest are answered by the engine, not by the real system.

## How a guest activity is launched

This is the core of the design and the part most easily broken by a "simplification".

```
guest code: startActivity(intent)
  │
  ├─ ActivityManagerHook (IActivityManager proxy)  ── guest thread only
  │     └─ VActivityManagerService.remapForHost
  │           • reserve slot (package, userId)
  │           • resolve the guest ActivityInfo from its APK archive
  │           • StubIntentFactory.build → Intent(StubActivityP<slot><Variant>)
  │                 extras: EXTRA_TARGET_INTENT, EXTRA_TARGET_INFO
  │
  ├─ ActivityTaskManager accepts it: the stub IS a declared host component
  │
  ├─ StubActivityP<slot><Variant>.onCreate
  │     • boot the guest: LoadedApkBuilder (real LoadedApk + Application)
  │     • re-launch itself once (EXTRA_TRAMPOLINE_ATTEMPTED guards a loop)
  │
  ├─ ActivityThreadHook (mH callback)
  │     • LaunchActivityItem: mIntent → guest intent, mInfo → guest ActivityInfo
  │     • NewIntentItem: re-wrap as ReferrerIntent
  │     • ActivityResultItem: guest class loader on mData
  │
  └─ the framework instantiates the GUEST's activity from the guest loader
```

The stub is a **carrier, not the UI**. By the time the framework acts on the launch it
has the guest intent and the guest `ActivityInfo`, so the activity that ends up on screen
owns a real window token, a real task entry and a real lifecycle — because the framework
launched it exactly as it launches an installed app.

An earlier implementation created the guest `Activity` by hand and called the hidden
`Activity.attach(...)`. That can never be correct: the launch path owns the window token
and task record, and anything reconstructed from outside produces a window that is not
part of a task. `tools/check_project.py` now fails if that approach reappears.

## Why a real `LoadedApk`

`LoadedApkBuilder` calls `ActivityThread.getPackageInfoNoCheck`, letting the **framework**
build the `LoadedApk`, then redirects its fields at the guest (`mApplicationInfo`,
`mPackageName`, `mAppDir`, `mResDir`, splits, `mLibDir`, `mDataDir`, `mClassLoader`) and
calls `getResources()` so a genuine `AssetManager2`-backed `Resources` is constructed.

Everything else follows from that:

- the framework resolves guest activity classes through `mPackages` registration;
- the guest `Application` is created by `makeApplication`, with a context pointing at the
  slot's data directory *by construction* — no path rewriting needed;
- `BoundApplicationPatch` then makes `ActivityThread.currentPackageName()` and
  `/proc/self/cmdline` report the guest.

## Stub pool dimensioning

A stub expresses a guest activity's manifest properties through its **class declaration**,
because launch mode and orientation cannot be set on a class at runtime. Each slot
therefore declares five stubs: default, `SingleTop`, `SingleTask`, `Portrait`, `Landscape`.

`LaunchPolicy.variantFor(launchMode, orientation)` picks one, with launch mode taking
precedence (a stub cannot be both `singleTask` and `portrait`, so orientation is applied
on resume instead). The checker asserts:

```
Engine.PROCESS_POOL_SIZE  ==  manifest :vpN count  ==  4
manifest stubs            ==  slots × 5 variants
```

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
   the engine cannot start at all.
3. **Guest targetSdk spoofing** — every guest's `ApplicationInfo.targetSdkVersion` is
   rewritten to the value from *its own* manifest, so cloned apps see the targetSdk they
   were built against.

## Storage isolation

Two clones of one package must not share save files. Isolation is layered:

| Layer | Mechanism |
|---|---|
| App-private dirs | `VContext` redirects `getFilesDir`, `getCacheDir`, `getDatabasePath`, `getExternalFilesDir`, `getObbDir` to `GuestDirs` |
| SharedPreferences | namespaced `vapp_<userId>_<pkg>_<name>` |
| External paths | `StorageIsolation` proxies `libcore.io.Libcore.os`, rewriting `/sdcard/...` for guest threads only |

`StoragePathPolicy` holds the path mapping itself (pure JVM, unit-tested): a naive
`contains("/sdcard")` would also rewrite `/data/data/x/sdcard_backup`, and a
non-idempotent prefix replace produces `<slot>/external/external/...`.

Not hooked yet: volume enumeration (`StorageManager.getStorageVolumes`). Path rewriting
covers the actual file access; volume listing would need a different technique.

## Third-party policy

- No code from NewBlackbox's `Bcore` module (Java, AIDL or native) is used.
- No `me.weishu:free_reflection` — replaced by `HiddenApi`/`Reflect`.
- The UI takes a **design** reference from NewBlackbox only. No source or resources are
  copied, and no third-party UI libraries are used.
- The engine **architecture** is adapted from Paradox VM (Apache-2.0): real `LoadedApk`,
  `mH` launch rewriting, stub pooling, render watchdog. No archive file is copied and no
  native code is used. See `NOTICE` and `docs/REFERENCE.md`.

## Status

| Stage | State |
|---|---|
| 4 Bootstrap | `HiddenApi`, `Engine`, `VClient`, `HackAppComponentFactory`, `GuestClassLoader` |
| 5 PMS | `ApkArchive`, `InstallTable`, `VPaths`, `GuestPackage`, `GuestResolver`, `VPackageManagerService`, `PackageManagerHook` |
| 6 AMS | `ActivitySlot`, `VActivityManagerService`, `StubIntentFactory`, `ActivityManagerHook` |
| 7 Guest env | `LoadedApkBuilder`, `BoundApplicationPatch`, `ActivityThreadHook`, `VInstrumentation`, `StubActivities`, `GuestRuntime`, `GuestResources`, `VContext`, `GuestDirs` |
| 7b Isolation | `StorageIsolation`, `policy/StoragePathPolicy` |
| 8 Components | **not started** — service/provider/receiver proxies, notifications, `PendingIntent` |

### What is verified and what is not

Verified here: `python3 tools/check_project.py` (static consistency, pool ↔ manifest ↔
variants, no `attach` hack, policy purity, policy tests present) and the JVM policy tests
via `./gradlew test` on CI.

**Not verified:** anything that needs a device. The reflection targets are chosen by name
and by arity precisely because their signatures move between API levels, and the
`LoadedApk` field set differs on some OEM ROMs — but a build passing here is not evidence
that a clone launches. Expect the first device run to need adjustment in
`LoadedApkBuilder.patchLoadedApk` and `ActivityThreadHook`.
