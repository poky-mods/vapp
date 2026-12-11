#!/usr/bin/env python3
"""Local sanity checks that do not need the Android SDK or Gradle."""
import glob
import os
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.abspath(__file__)) + "/.."
ROOT = os.path.normpath(ROOT)
os.chdir(ROOT)

errors = []
checked = 0

# --- XML well-formedness ---------------------------------------------------
for path in glob.glob("**/*.xml", recursive=True):
    if "/build/" in path or path.startswith(".git/"):
        continue
    checked += 1
    try:
        ET.parse(path)
    except Exception as exc:  # noqa: BLE001
        errors.append(f"XML {path}: {exc}")

# --- Manifest / resource cross references ---------------------------------
manifest = open("app/src/main/AndroidManifest.xml", encoding="utf-8").read()
for attr, ref in [
    ("@xml/data_extraction_rules", "app/src/main/res/xml/data_extraction_rules.xml"),
    ("@xml/backup_rules", "app/src/main/res/xml/backup_rules.xml"),
    ("@mipmap/ic_launcher\"", "app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml"),
    ("@mipmap/ic_launcher_round", "app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml"),
    ("@style/Theme.VApp", "app/src/main/res/values/themes.xml"),
]:
    if attr not in manifest:
        errors.append(f"manifest does not reference {attr}")
    if not os.path.isfile(ref):
        errors.append(f"missing resource file {ref}")

# --- Kotlin bindings vs view ids ------------------------------------------
layout = open("app/src/main/res/layout/activity_main.xml", encoding="utf-8").read()
for view_id in ["appIcon", "appTitle", "appSubtitle", "coreCard", "coreStatus", "placeholderButton"]:
    if f'@+id/{view_id}' not in layout:
        errors.append(f"layout missing @+id/{view_id}")

activity = open("app/src/main/java/com/vapp/app/MainActivity.kt", encoding="utf-8").read()
for binding_ref in ["binding.coreStatus", "binding.placeholderButton"]:
    if binding_ref not in activity:
        errors.append(f"MainActivity uses unknown binding {binding_ref}")

# --- strings referenced from Kotlin exist ---------------------------------
strings = open("app/src/main/res/values/strings.xml", encoding="utf-8").read()
import re

for name in re.findall(r"R\.string\.(\w+)", activity):
    if f'name="{name}"' not in strings:
        errors.append(f"missing string resource: {name}")

# --- Every file a build script points at exists ---------------------------
for script, refs in {
    "app/build.gradle.kts": ["proguard-rules.pro"],
    "vapp/build.gradle.kts": ["proguard-rules.pro", "consumer-rules.pro"],
}.items():
    base = os.path.dirname(script)
    for ref in refs:
        if not os.path.isfile(os.path.join(base, ref)):
            errors.append(f"{script} references missing {ref}")

# --- Modules declared in settings + dirs present --------------------------
settings = open("settings.gradle.kts", encoding="utf-8").read()
for module in ["app", "vapp"]:
    if f'include(":{module}")' not in settings:
        errors.append(f"settings.gradle.kts does not include :{module}")
    if not os.path.isdir(module):
        errors.append(f"module directory missing: {module}")

# --- Keystore check (optional locally; CI supplies secrets) ---------------
# Passwords are supplied by repository secrets in CI and may be exported as
# env vars locally. The properties file is an untracked template.
props = {}
if os.path.isfile("keystore.properties"):
    for line in open("keystore.properties", encoding="utf-8"):
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            k, v = line.split("=", 1)
            props[k] = v

key_path = (
    os.environ.get("VAPP_KEYSTORE_FILE")
    or props.get("storeFile")
    or "keystore/android-release-key.jks"
)
if not os.path.isfile(key_path):
    print("local signing keystore not present, skipped keytool check")
else:
    store_pass = os.environ.get("VAPP_KEYSTORE_PASSWORD") or props.get("storePassword", "")
    alias = os.environ.get("VAPP_KEY_ALIAS") or props.get("keyAlias", "")
    if not store_pass:
        print("keystore password not available locally, skipped keytool check")
    else:
        cmd = [
            "keytool", "-list",
            "-keystore", key_path,
            "-storepass", store_pass,
            "-alias", alias,
        ]
        res = subprocess.run(cmd, capture_output=True, text=True, timeout=180)
        if res.returncode != 0:
            errors.append("keytool cannot open the keystore: " + (res.stderr or res.stdout).strip())
        else:
            print("keystore OK ->", alias, "in", key_path)

# --- Workflow YAML + Gradle files -----------------------------------------
try:
    import yaml

    wf_path = ".github/workflows/android.yml"
    with open(wf_path, encoding="utf-8") as fh:
        wf = yaml.safe_load(fh)
    jobs = wf.get("jobs", {})
    expected_jobs = {"debug", "test", "release"}
    if set(jobs) != expected_jobs:
        errors.append(f"workflow must have exactly three jobs: {', '.join(sorted(expected_jobs))}")
    for name, job in jobs.items():
        if "steps" not in job:
            errors.append(f"workflow job {name} has no steps")
        if "needs" in job:
            errors.append(f"workflow job {name} must run independently (remove needs)")
        perms = job.get("permissions", {})
        if "contents" in perms and perms["contents"] not in ("read", "write", "none"):
            errors.append(f"workflow job {name} has invalid contents permission")
    top_perms = wf.get("permissions", {})
    if "contents" in top_perms and top_perms["contents"] not in ("read", "write", "none"):
        errors.append(f"workflow has invalid top-level contents permission")

    wf_text = open(wf_path, encoding="utf-8").read()

    def job_text(name):
        return yaml.safe_dump(jobs.get(name, {}), sort_keys=False)

    debug_text = job_text("debug")
    test_text = job_text("test")
    release_text = job_text("release")

    if "assembleDebug" not in debug_text:
        errors.append("debug job must assemble the debug APK")
    if "vapp-debug-apk" not in debug_text or "actions/upload-artifact@v4" not in debug_text:
        errors.append("debug job must upload the debug APK as an artifact")
    elif debug_text.index("assembleDebug") > debug_text.index("vapp-debug-apk"):
        errors.append("debug APK must be built before it is uploaded")

    if "testDebugUnitTest" not in test_text:
        errors.append("test job must run unit tests")
    if "unit-test-reports" not in test_text or "actions/upload-artifact@v4" not in test_text:
        errors.append("test job must upload test reports as an artifact")

    if "assembleRelease" not in release_text:
        errors.append("release job must assemble the release APK")
    if "vapp-release-apk" not in release_text or "actions/upload-artifact@v4" not in release_text:
        errors.append("release job must upload the release APK as an artifact")
    elif release_text.index("assembleRelease") > release_text.index("vapp-release-apk"):
        errors.append("release APK must be built before it is uploaded")
    if "vapp-core-aar" not in release_text:
        errors.append("release job must upload the core AAR as an artifact")
    for secret in [
        "secrets.VAPP_KEYSTORE_BASE64",
        "secrets.VAPP_KEYSTORE_PASSWORD",
        "secrets.VAPP_KEY_ALIAS",
        "secrets.VAPP_KEY_PASSWORD",
    ]:
        if secret not in release_text:
            errors.append(f"release job is missing {secret}")

    # Artifacts only: publishing a GitHub Release is explicitly forbidden.
    for forbidden in [
        "action-gh-release",
        "gh release create",
        "release-drafter",
        "softprops",
        "contents: write",
    ]:
        if forbidden in wf_text:
            errors.append(f"workflow must not publish GitHub Releases: found {forbidden}")
    # every gradlew invocation needs the wrapper on disk
    for path in ["gradlew", "gradle/wrapper/gradle-wrapper.jar",
                 "gradle/wrapper/gradle-wrapper.properties"]:
        if not os.path.isfile(path):
            errors.append(f"missing gradle wrapper file: {path}")
    if not os.access("gradlew", os.X_OK):
        errors.append("gradlew is not executable")
except ImportError:
    print("pyyaml missing, skipped workflow validation")

try:
    import tomllib

    with open("gradle/libs.versions.toml", "rb") as fh:
        catalog = tomllib.load(fh)
    plugins = catalog.get("plugins", {})
    for needed in ["android-application", "android-library", "kotlin-android"]:
        if needed not in plugins:
            errors.append(f"version catalog missing plugin alias {needed}")
    print("version catalog OK, plugins:", ", ".join(sorted(plugins)))
except ImportError:
    pass

# --- Every libs.* reference resolves in the version catalog ---------------
try:
    import tomllib

    with open("gradle/libs.versions.toml", "rb") as fh:
        _cat = tomllib.load(fh)
    known = set()
    for section in ("libraries", "plugins", "bundles"):
        for alias in _cat.get(section, {}):
            known.add((section, alias.replace("-", ".")))
    for script in glob.glob("**/build.gradle.kts", recursive=True) + ["settings.gradle.kts"]:
        text = open(script, encoding="utf-8").read()
        for ref in set(re.findall(r"\blibs\.((?:\w+\.)*\w+)", text)):
            parts = ref.split(".")
            section = "plugins" if parts[0] == "plugins" else "libraries"
            alias = ".".join(parts[1:] if section == "plugins" else parts)
            if (section, alias) not in known:
                errors.append(f"{script}: unresolved catalog reference libs.{ref}")
except ImportError:
    pass

print(f"xml files checked: {checked}")
if errors:
    print("\nFAILED:")
    for err in errors:
        print(" -", err)
    sys.exit(1)
print("all local checks passed")
