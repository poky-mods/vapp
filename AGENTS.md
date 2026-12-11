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

## Engine (`:vapp`, package `com.vapp.core`)
- `engine/` — bootstrap and process model: `HiddenApi` (own hidden-API exemption),
  `Engine`, `VClient` (thread-local guest identity), `StubActivity0..7`,
  `HackAppComponentFactory`, `GuestClassLoader`, `Reflect`, `PackageManagerHook`.
- `pm/` — the cloner core: `ApkArchive` (parse an APK without installing it),
  `InstallTable` (JSON, atomic temp+rename), `VPaths` (single source of the on-disk
  layout), `GuestPackage`, `GuestResolver` (PackageInfo/ApplicationInfo rewrite),
  `VPackageManagerService`.
- `VAppCore` is the only public surface — add APIs there, never leak engine internals.
- `PackageManagerHook` is keyed on `VClient` identity and delegates unknown binder calls
  untouched, so an unsupported API degrades to stock behaviour instead of throwing.
- Current limitation: only the base APK is copied, so split-APK apps cannot be cloned.

## Signing
- CI secrets: `VAPP_KEYSTORE_BASE64`, `VAPP_KEYSTORE_PASSWORD`, `VAPP_KEY_ALIAS`,
  `VAPP_KEY_PASSWORD`. CI decodes the key to `keystore/ci-release.jks`.
- `keystore.properties`, `keystore/*.jks`, `android-signing-bundle.zip` are untracked.
- Precedence: env `VAPP_*` > `keystore.properties` > built-in default. Missing key =>
  release builds unsigned instead of failing.
