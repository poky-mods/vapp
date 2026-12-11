# Project notes

## Build environment
- No Android SDK, no Gradle on this dev sandbox (only JDK 8 for `keytool`). Never try to
  `./gradlew assemble*` here — it cannot work. Builds run on GitHub Actions:
  `.github/workflows/android.yml` (JDK 17 + Android SDK preinstalled on `ubuntu-24.04`).
- Workflow has three independent parallel jobs (`debug`, `test`, `release`), no `needs`.
  Artifacts only — no GitHub Releases are published.
- Offline sanity check that *does* work here: `python3 tools/check_project.py`
  (XML well-formedness, manifest/resource cross-refs, view ids vs bindings, string refs,
  workflow YAML, version catalog, and that `keytool` can open the signing keystore).

## Modules
- `:app` — thin application shell only (`com.vapp.app`). All cloner logic belongs in `:vapp`.
- `:vapp` — Android library, namespace `com.vapp.core`, public facade `VAppCore`.
  Ships `consumer-rules.pro`; keep the public API R8-safe.
- Version catalog: `gradle/libs.versions.toml` (AGP 8.7.3, Kotlin 2.0.21, compileSdk 35, minSdk 26).

## Signing
- Signing values are GitHub repo secrets: `VAPP_KEYSTORE_BASE64`, `VAPP_KEYSTORE_PASSWORD`,
  `VAPP_KEY_ALIAS`, `VAPP_KEY_PASSWORD`. CI decodes the key to `keystore/ci-release.jks`.
- `keystore.properties`, `keystore/*.jks` and `android-signing-bundle.zip` are untracked;
  never commit plaintext passwords or the keystore to the public repo.
- Precedence for every signing value: env var `VAPP_*` > `keystore.properties` > built-in default.
  Missing key => release builds unsigned instead of failing.
- Generating a key with JDK 8 `keytool` is extremely slow in this sandbox (Zero VM, interpreted);
  prefer OpenSSL from KeySigner's AOSP test material (`github.com/muhammadrizwan87/keysigner`,
  `keysigner/lib/testkey.pk8` + `testkey.x509.pem`) when a fresh throwaway key is needed.
