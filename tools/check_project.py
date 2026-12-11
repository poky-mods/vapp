#!/usr/bin/env python3
"""Local sanity checks that do not need the Android SDK or Gradle.

The dev sandbox has no Android SDK, so this script is the only feedback loop
available before CI. It checks: XML well-formedness, manifest/resource
cross-references, layout ids vs the Kotlin bindings that use them, that no
third-party UI widget crept back in, resource references, the version catalog,
module wiring, and that the signing keystore can be opened.
"""
import glob
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.normpath(os.path.dirname(os.path.abspath(__file__)) + "/..")
os.chdir(ROOT)

errors = []
checked = 0

# --- XML well-formedness ---------------------------------------------------
for path in glob.glob("**/*.xml", recursive=True):
    if "/build/" in path or path.startswith(".git/") or path.startswith(".ref/"):
        continue
    checked += 1
    try:
        ET.parse(path)
    except Exception as exc:  # noqa: BLE001
        errors.append(f"XML {path}: {exc}")

# --- Manifest / resource cross references ---------------------------------
manifest_path = "app/src/main/AndroidManifest.xml"
manifest = open(manifest_path, encoding="utf-8").read()
for ref, expect in [
    ("@xml/data_extraction_rules", "app/src/main/res/xml/data_extraction_rules.xml"),
    ("@xml/backup_rules", "app/src/main/res/xml/backup_rules.xml"),
    ("@mipmap/ic_launcher_round", "app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml"),
    ("@style/Theme.VApp", "app/src/main/res/values/themes.xml"),
]:
    if ref not in manifest:
        errors.append(f"manifest does not reference {ref}")
    if not os.path.isfile(expect):
        errors.append(f"missing resource file {expect}")

# Every activity declared in the manifest must exist as a Kotlin class.
for activity in re.findall(r'android:name="\.([\w.]+)"', manifest):
    kt = activity.replace(".", "/") + ".kt"
    hits = glob.glob(f"app/src/main/java/**/{kt}", recursive=True)
    if not hits and not activity.startswith("VApp"):
        errors.append(f"manifest activity without source: {activity}")
    elif not hits:
        pass  # Application class lives next to MainActivity; checked below.

# --- Layout ids vs Kotlin bindings ----------------------------------------
binding_map = {
    "app/src/main/res/layout/activity_main.xml": (
        "app/src/main/java/com/vapp/app/MainActivity.kt",
        ["viewPager", "dots_indicator", "fab", "toolbar_layout"],
        ["binding.viewPager", "binding.dotsIndicator", "binding.fab"],
    ),
    "app/src/main/res/layout/fragment_apps.xml": (
        "app/src/main/java/com/vapp/app/view/apps/AppsFragment.kt",
        ["recyclerView", "emptyView"],
        ["binding.recyclerView", "binding.emptyView"],
    ),
    "app/src/main/res/layout/activity_list.xml": (
        "app/src/main/java/com/vapp/app/view/list/ListActivity.kt",
        ["searchView", "recyclerView", "emptyView"],
        ["binding.searchView", "binding.recyclerView", "binding.emptyView"],
    ),
    "app/src/main/res/layout/item_app.xml": (
        "app/src/main/java/com/vapp/app/view/apps/AppsAdapter.kt",
        ["icon", "cornerLabel", "name"],
        ["binding.icon", "binding.cornerLabel", "binding.name"],
    ),
}

for layout_path, (kt_path, view_ids, binding_refs) in binding_map.items():
    layout_xml = open(layout_path, encoding="utf-8").read()
    for view_id in view_ids:
        if f'@+id/{view_id}"' not in layout_xml:
            errors.append(f"{layout_path} missing @+id/{view_id}")
    source = open(kt_path, encoding="utf-8").read()
    for binding_ref in binding_refs:
        if binding_ref not in source:
            errors.append(f"{kt_path} does not use {binding_ref}")

# --- No third-party UI libraries / vendored AARs --------------------------
FORBIDDEN = [
    "com.github.nukc.stateview",
    "com.tbuonomo.viewpagerdotsindicator",
    "com.othershe.cornerlabelview",
    "com.ferfalk.simplesearchview",
    "org.osmdroid",
    "com.gitee.cbfg5210",
    "top.niunaijun",
]
for layout_path in glob.glob("app/src/main/res/layout/*.xml"):
    layout_xml = open(layout_path, encoding="utf-8").read()
    for widget in FORBIDDEN:
        if widget in layout_xml:
            errors.append(f"{layout_path} uses forbidden widget {widget}")

if os.path.isdir("app/libs"):
    for aar in glob.glob("app/libs/*.aar"):
        errors.append(f"vendored AAR still present: {aar}")

for build_script in ["app/build.gradle.kts", "vapp/build.gradle.kts"]:
    text = open(build_script, encoding="utf-8").read()
    for dep in ["material.dialogs", "corner.label", "simple.search", "dots.indicator", "rv.adapter", "osmdroid"]:
        if dep in text:
            errors.append(f"{build_script} still depends on {dep}")

# No reference-project code may leak outside .ref/
for source in glob.glob("app/src/main/java/**/*.kt", recursive=True) + glob.glob(
    "vapp/src/main/java/**/*.kt", recursive=True
):
    text = open(source, encoding="utf-8").read()
    if "top.niunaijun" in text:
        errors.append(f"{source} references reference-project package")

# --- strings referenced from Kotlin exist ---------------------------------
strings = open("app/src/main/res/values/strings.xml", encoding="utf-8").read()
for kt_file in glob.glob("app/src/main/java/**/*.kt", recursive=True):
    kt_source = open(kt_file, encoding="utf-8").read()
    for name in re.findall(r"R\.string\.(\w+)", kt_source):
        if f'name="{name}"' not in strings:
            errors.append(f"missing string resource: {name}")

# --- Layout resource references resolve -----------------------------------
# Strings, colors and styles are declared *inside* values/*.xml; drawables,
# mipmaps and layouts exist as files.
declared = {"string": set(), "color": set(), "style": set(), "drawable": set(), "mipmap": set(), "layout": set()}
for values_file in glob.glob("app/src/main/res/values/*.xml"):
    values_xml = open(values_file, encoding="utf-8").read()
    declared["string"].update(re.findall(r'<string name="(\w+)"', values_xml))
    declared["color"].update(re.findall(r'<color name="(\w+)"', values_xml))
    declared["style"].update(re.findall(r'<style name="([\w.]+)"', values_xml))
for folder in ("drawable", "drawable-anydpi", "mipmap-anydpi-v26", "layout"):
    for path in glob.glob(f"app/src/main/res/{folder}/*"):
        stem = os.path.basename(path).split(".")[0]
        kind = "layout" if folder == "layout" else ("drawable" if folder.startswith("drawable") else "mipmap")
        declared[kind].add(stem)
for density in glob.glob("app/src/main/res/drawable-*"):
    for path in glob.glob(density + "/*"):
        declared["drawable"].add(os.path.basename(path).split(".")[0])
for density in glob.glob("app/src/main/res/mipmap-*"):
    for path in glob.glob(density + "/*"):
        declared["mipmap"].add(os.path.basename(path).split(".")[0])

for layout_path in glob.glob("app/src/main/res/layout/*.xml"):
    layout_xml = open(layout_path, encoding="utf-8").read()
    for kind in ("string", "color", "drawable", "mipmap", "style", "layout"):
        for name in sorted(set(re.findall(rf"@{kind}/(\w+)", layout_xml))):
            if name not in declared[kind]:
                errors.append(f"{layout_path}: missing @{kind}/{name}")

# --- Custom view classes referenced from layouts exist --------------------
for layout_path in glob.glob("app/src/main/res/layout/*.xml"):
    layout_xml = open(layout_path, encoding="utf-8").read()
    for fqcn in re.findall(r"<(com\.vapp\.[\w.]+)", layout_xml):
        kt = "app/src/main/java/" + fqcn.replace(".", "/") + ".kt"
        if not os.path.isfile(kt):
            errors.append(f"{layout_path}: missing custom view {fqcn}")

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

# --- SDK matrix: app targets 35, library targets 28 ----------------------
app_build = open("app/build.gradle.kts", encoding="utf-8").read()
vapp_build = open("vapp/build.gradle.kts", encoding="utf-8").read()
if not re.search(r"targetSdk\s*=\s*35", app_build):
    errors.append("app module must target SDK 35")
if not re.search(r"targetSdk\s*=\s*28", vapp_build):
    errors.append("vapp module must target SDK 28")
if not re.search(r"compileSdk\s*=\s*35", app_build):
    errors.append("app module must compile against SDK 35")

# --- Version catalog references resolve ----------------------------------
try:
    import tomllib

    with open("gradle/libs.versions.toml", "rb") as fh:
        catalog = tomllib.load(fh)
    libs = catalog.get("libraries", {})
    plugins = catalog.get("plugins", {})
    for script in ["build.gradle.kts", "app/build.gradle.kts", "vapp/build.gradle.kts"]:
        text = open(script, encoding="utf-8").read()
        for ref in set(re.findall(r"libs\.plugins\.([\w.]+)", text)):
            if ref.replace(".", "-") not in plugins:
                errors.append(f"{script}: unknown plugin alias {ref}")
        for ref in set(re.findall(r"libs\.([\w.]+)", text)):
            if ref.startswith("plugins."):
                continue
            if ref.replace(".", "-") not in libs:
                errors.append(f"{script}: unknown library alias {ref}")
except ImportError:
    print("tomllib unavailable, skipped catalog check")

# --- Keystore check (optional locally; CI supplies secrets) ---------------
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
        cmd = ["keytool", "-list", "-keystore", key_path, "-storepass", store_pass, "-alias", alias]
        res = subprocess.run(cmd, capture_output=True, text=True, timeout=180)
        if res.returncode != 0:
            errors.append("keytool cannot open the keystore: " + (res.stderr or res.stdout).strip())
        else:
            print("keystore OK ->", alias, "in", key_path)

# --- Workflow YAML --------------------------------------------------------
try:
    import yaml

    with open(".github/workflows/android.yml", encoding="utf-8") as fh:
        wf = yaml.safe_load(fh)
    if not wf.get("jobs"):
        errors.append("workflow has no jobs")
    else:
        print("workflow jobs:", ", ".join(wf["jobs"]))
except ImportError:
    print("pyyaml unavailable, skipped workflow check")
except FileNotFoundError:
    print("workflow missing, skipped")

# --- Engine: guest process pool must match the engine constant ------------
vapp_manifest = open("vapp/src/main/AndroidManifest.xml", encoding="utf-8").read()
stub_processes = sorted(set(re.findall(r'android:process="(:vp\d+)"', vapp_manifest)))
engine_kt = open("vapp/src/main/java/com/vapp/core/engine/Engine.kt", encoding="utf-8").read()
pool_constant = re.search(r"PROCESS_POOL_SIZE\s*=\s*(\d+)", engine_kt)
if not pool_constant:
    errors.append("Engine.kt does not declare PROCESS_POOL_SIZE")
elif len(stub_processes) != int(pool_constant.group(1)):
    errors.append(
        f"process pool mismatch: manifest has {len(stub_processes)}, "
        f"engine expects {pool_constant.group(1)}"
    )

# Stub components live together in StubActivities.kt. Every class the manifest
# names must be declared there, and every pool slot must declare every launch
# variant, otherwise a guest with that launch mode silently gets the wrong stub.
stub_source = open(
    "vapp/src/main/java/com/vapp/core/engine/StubActivities.kt", encoding="utf-8"
).read()
manifest_stubs = re.findall(r'android:name="\.engine\.(StubActivityP\w+)"', vapp_manifest)
for stub in manifest_stubs:
    if f"class {stub}" not in stub_source:
        errors.append(f"StubActivities.kt does not declare {stub}")

STUB_VARIANTS = ["", "SingleTop", "SingleTask", "Portrait", "Landscape"]
pool_size = int(pool_constant.group(1)) if pool_constant else 0
for slot in range(pool_size):
    for variant in STUB_VARIANTS:
        name = f"StubActivityP{slot}{variant}"
        if name not in manifest_stubs:
            errors.append(f"manifest is missing stub component {name}")

# The engine must never resurrect the hand-rolled Activity.attach approach: the
# framework launches guest activities itself once a LoadedApk is registered.
obsolete_bridge = "vapp/src/main/java/com/vapp/core/engine/GuestActivityBridge.kt"
if os.path.exists(obsolete_bridge):
    errors.append("obsolete GuestActivityBridge.kt is back (superseded by LoadedApkBuilder)")
for path in glob.glob("vapp/src/main/java/com/vapp/core/**/*.kt", recursive=True):
    if re.search(r'"attach"', open(path, encoding="utf-8").read()):
        errors.append(f"removed Activity.attach hack still present: {path}")

# The policy objects are the JVM-testable part of the launch path. They must not
# import Android, or the unit tests stop needing only a plain JVM.
for path in sorted(glob.glob("vapp/src/main/java/com/vapp/core/policy/*.kt")):
    if re.search(r"^import android\.", open(path, encoding="utf-8").read(), re.M):
        errors.append(f"policy file must stay JVM-pure (no android imports): {path}")
for policy in ("LaunchPolicy", "RenderWatchdogPolicy", "UidMismatchPolicy"):
    test = f"vapp/src/test/java/com/vapp/core/policy/{policy}Test.kt"
    if not os.path.isfile(test):
        errors.append(f"missing JVM test for policy: {test}")

# --- Engine: appComponentFactory must be wired to a real class -----------
factory = re.search(r'android:appComponentFactory="([\w.]+)"', manifest)
if not factory:
    errors.append("manifest does not set android:appComponentFactory")
else:
    fqcn = factory.group(1)
    expected = "vapp/src/main/java/" + fqcn.replace(".", "/") + ".kt"
    if not os.path.isfile(expected):
        errors.append(f"appComponentFactory class missing: {fqcn}")

# --- Report ---------------------------------------------------------------
print(f"xml files checked: {checked}")
if errors:
    print(f"\nFAILED ({len(errors)}):")
    for err in errors:
        print(" -", err)
    sys.exit(1)

print("all local checks passed")
