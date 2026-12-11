# Project notes

## Build environment
- No Android SDK, no Gradle on this dev sandbox (only JDK 8 for `keytool`). Never try to
  `./gradlew assemble*` here — it cannot work. Builds run on GitHub Actions:
  `.github/workflows/android.yml` (JDK 17 + Android SDK on `ubuntu-24.04`).
- Offline sanity check that *does* work here: `python3 tools/check_project.py`
  (XML, manifest/resource refs, layout ids vs Kotlin bindings, resource refs, custom
  views, SDK matrix, version catalog, forbidden deps, workflow YAML, keystore).

## Modules
- `:app` — application shell (`com.vapp.app`), targetSdk **35**.
- `:vapp` — Android library, namespace `com.vapp.core`, targetSdk **28**, public facade
  `VAppCore`. All engine work belongs here.
- Version catalog: `gradle/libs.versions.toml` (AGP 8.7.3, Kotlin 2.0.21, compileSdk 35, minSdk 26).

## UI policy (important)
- The UI takes only a **design** reference from NewBlackbox (`kind` = app grid +
  installer screen + colour tokens). Do **not** copy its source code.
- **No third-party UI widgets and no vendored AARs.** Grid dots, corner badge and search
  are our own views in `app/src/main/java/com/vapp/app/widget/`.
- `tools/check_project.py` fails the build check if a forbidden widget/package reappears.
- `tools/port_ui.py` is a retired tombstone — do not resurrect the copy approach.

## Reference
- `ALEX5402/NewBlackbox` (Apache-2.0) cloned to gitignored `.ref/NewBlackbox`, pinned in
  `docs/REFERENCE.md`. Study only: never built, never committed, never imported.
- Paradox VM archive `uploads/paradox-vm-main-1.zip` (Apache-2.0), unpacked to gitignored
  `.ref/pvm/`. Only its in-process container (`.../vspace/`) is relevant: the engine
  architecture (real `LoadedApk`, `mH` launch rewriting, stub pool) is adapted from it.
  Its ptrace/VM engine and native C/C++ are **not** used. See `NOTICE` and
  `docs/REFERENCE.md` for the exact scope.

## Engine (`:vapp`, package `com.vapp.core`)
- `engine/` — bootstrap and guest boot: `HiddenApi` (own hidden-API exemption), `Engine`
  (installs hooks in order), `VClient` (thread-local guest identity), `Reflect`,
  `HackAppComponentFactory`, `GuestClassLoader`, `GuestResources`, `GuestRuntime`
  (+`GuestRuntimes`), `VContext`, `LoadedApkBuilder`, `BoundApplicationPatch`,
  `ActivityThreadHook`, `VInstrumentation`, `StubActivities`, `StorageIsolation`,
  `PackageManagerHook`, `ActivityManagerHook`.
- `pm/` — the cloner core: `ApkArchive` (parse an APK without installing it),
  `InstallTable` (JSON, atomic temp+rename), `VPaths` (single source of the on-disk
  layout), `GuestDirs` (per-slot tree), `GuestPackage`, `GuestResolver`
  (PackageInfo/ApplicationInfo rewrite), `VPackageManagerService`.
- `ams/` — `ActivitySlot` + `VActivityManagerService` (reserve a slot, resolve the guest
  `ActivityInfo`, release on destroy) and `StubIntentFactory` (the stub intent carrying
  `EXTRA_TARGET_INTENT` / `EXTRA_TARGET_INFO`).
- `policy/` — **pure JVM, no Android imports** (enforced by `tools/check_project.py`):
  `LaunchPolicy` (stub variant per launch mode/orientation), `RenderWatchdogPolicy`,
  `UidMismatchPolicy`, `StoragePathPolicy`. Each has a JVM test.
- `VAppCore` is the only public surface — add APIs there, never leak engine internals.

### How a guest launch works (do not "simplify" this)
1. `VActivityManagerService.launch` reserves a slot and builds a **stub intent** whose
   extras carry the real target intent + `ActivityInfo`.
2. The system starts `StubActivityP<slot><Variant>` (a declared host component).
3. The stub boots the guest (`Engine.runtimeForSlot` → `LoadedApkBuilder`) and
   re-launches itself **once** (`EXTRA_TRAMPOLINE_ATTEMPTED` guards a loop).
4. `ActivityThreadHook` rewrites the pending launch record in `mH`: `mIntent` → guest
   intent, `mInfo` → guest `ActivityInfo`.
5. The framework then instantiates the **guest's own** activity from the guest loader.
   The stub is a carrier, not the UI.

- Never reintroduce a hand-rolled `Activity.attach(...)`: the checker rejects it. The
  framework must own the launch, otherwise the activity has no window token or task.
- `NewIntentItem.mIntents` must be re-wrapped as `ReferrerIntent` — `deliverNewIntents`
  casts every element, so a plain `Intent` there is a `ClassCastException`.
- `LoadedApkBuilder` must run on the **main thread**; it touches `ActivityThread` globals.
- Pool size: `Engine.PROCESS_POOL_SIZE = 4` ↔ manifest `:vp0..:vp3` ↔ 5 variants each.
  The checker enforces all three.
- Guest data isolation is per slot: `VContext` redirects storage entry points,
  SharedPreferences are namespaced `vapp_<userId>_<pkg>_<name>`, and `StorageIsolation`
  rewrites external paths (`/sdcard/...`) at the `libcore.os` boundary for guest threads.
- Split APKs are supported: splits are copied next to the base APK and passed to
  both the `DexClassLoader` (`GuestPackage.dexPath`) and `ApplicationInfo`.
- Unit tests in `:vapp` are pure JVM (`GuestDirsTest`, `GuestPackageTest`, `policy/*`) —
  keep them free of Android calls so `./gradlew test` needs no emulator.
- Not implemented (deliberately): service/provider/receiver proxies with authority
  remapping, notification and `PendingIntent` proxying. `VActivityManagerService` only
  handles activities.

## Build pitfalls worth remembering
- `android:appComponentFactory` is ours (`HackAppComponentFactory`); androidx.core ships
  its own, so the app manifest must keep `tools:replace="android:appComponentFactory"`.
  Override only the **public** `instantiate*` methods — the `*Compat` overloads are
  `@hide` and missing from the SDK stubs; the framework's `*Compat` delegates to the
  public ones.
- Hidden framework members never compile when referenced directly
  (`ApplicationInfo.credentialProtectedDataDir`, …). Go through `HiddenApi`
  (`setFieldQuietly` / `invokeQuietly`).
- `continue`/`break` inside a lambda is experimental in Kotlin 2.0 — use a `for` loop
  with a plain `try/catch` instead.

## Signing
- CI secrets: `VAPP_KEYSTORE_BASE64`, `VAPP_KEYSTORE_PASSWORD`, `VAPP_KEY_ALIAS`,
  `VAPP_KEY_PASSWORD`. CI decodes the key to `keystore/ci-release.jks`.
- `keystore.properties`, `keystore/*.jks`, `android-signing-bundle.zip` are untracked.
- Precedence: env `VAPP_*` > `keystore.properties` > built-in default. Missing key =>
  release builds unsigned instead of failing.
