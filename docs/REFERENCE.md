# References

Two external references, both read-only. **Never built, never committed, never
linked into VApp.** `.ref/` is gitignored.

## 1. NewBlackbox — UI design

| | |
|---|---|
| Repo | https://github.com/ALEX5402/NewBlackbox |
| Pinned commit | `89b59836c66f173756a4ae258cf379a957649820` |
| Commit date | 2026-07-19 |
| Licence | Apache-2.0 |

```sh
git clone https://github.com/ALEX5402/NewBlackbox .ref/NewBlackbox
git -C .ref/NewBlackbox checkout 89b59836c66f173756a4ae258cf379a957649820
```

### What we take

| Area | Decision |
|---|---|
| App grid / installer screen | **Design only** — layout and colour tokens re-implemented in `app/src/main/res`. |
| Widgets (corner badge, pager dots, search) | Re-implemented as our own views in `app/src/main/java/com/vapp/app/widget/`. |
| Third-party widgets/AARs | **Not taken.** `tools/check_project.py` fails if one reappears. |

### What we do NOT take

`Bcore/` — the reference's virtualization engine (~500 Java files plus its AIDL
and native hooking layer). VApp's engine (`com.vapp.core`) is independent.

## 2. Paradox VM — engine architecture

| | |
|---|---|
| Source | `uploads/paradox-vm-main-1.zip` (project archive) |
| Unpacked to | `.ref/pvm/paradox-vm-main` (gitignored) |
| Licence | Apache-2.0 (`LICENSE` in the archive) |
| Relevant module | `app/src/main/java/com/paradox/vm/vspace/` (~16.8k LOC) |

The archive contains two engines. Only the in-process container (`vspace/`) is
relevant to VApp; the ptrace/VM engine (`engine/`, `native/`, `guest-art`) is a
different product and is not used at all.

### What we take — architecture, re-expressed as our own code

| Technique | Where it landed in VApp |
|---|---|
| Real `LoadedApk` via `ActivityThread.getPackageInfoNoCheck` | `engine/LoadedApkBuilder.kt` |
| `mBoundApplication` + `Process.setArgV0` identity patch | `engine/BoundApplicationPatch.kt` |
| Stub intent carrying target intent + `ActivityInfo` | `ams/StubIntentFactory.kt` |
| `mH` callback rewriting `LaunchActivityItem` / `NewIntentItem` / `ActivityResultItem` | `engine/ActivityThreadHook.kt` |
| `Instrumentation` subclass for guest instantiation and lifecycle fix-ups | `engine/VInstrumentation.kt` |
| Stub pool: process slot × launch variant | `engine/StubActivities.kt`, `policy/LaunchPolicy.kt` |
| Three-state render watchdog (rendered / splash / stalled) | `policy/RenderWatchdogPolicy.kt` |
| Per-slot external storage redirection | `policy/StoragePathPolicy.kt`, `engine/StorageIsolation.kt` |
| Recoverable uid/package-mismatch classification | `policy/UidMismatchPolicy.kt` |

### What we do NOT take

- Every native component (`paradox_vmd`, `paradox_loader`, `paradox_vbinderd`,
  `paradox_servicemgr`, `paradox_system_server`, `paradox_guest_fb`,
  `paradox_fbbridge`, `guest-art`). No NDK, no C/C++ engine code.
- microG / GMS / Play Games brokerage, credential-manager interception, the
  companion-package loader.
- The Jetpack Compose UI.
- No archive file is copied into `:vapp`; the techniques above are rewritten
  against VApp's own module layout.

## Architecture notes worth remembering

- Guest processes are declared as a pool `:vp0 … :vpN` in the **library** manifest;
  the host process stays clean.
- Every stub class is `BaseStubActivity` plus a variant suffix, so a guest
  activity's launch mode and orientation can be expressed by the *class chosen*,
  not by a runtime flag.
- A stub is a carrier, not the UI: on a cold process it boots the guest and
  re-launches itself once; the second launch is rewritten to the guest activity
  before the framework acts on it.
- `targetSdkVersion 28` for the **library**, 35 for the host: image and
  orientation behaviour of older guests depends on it.
