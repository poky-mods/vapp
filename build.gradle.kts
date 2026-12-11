// Root build script: declares the plugins once, applies them per module.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false

    // Gives the root project `clean`, `assemble`, `build` and `check`.
    // Running `./gradlew clean` matches the task name in every module too.
    base
}

allprojects {
    group = "com.vapp"
    version = "0.1.0"
}
