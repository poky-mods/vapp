import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// ---------------------------------------------------------------------------
// Release signing
//
// No keystore or password is committed. CI decodes the key from repository
// secrets (VAPP_*) into keystore/ci-release.jks before assembling.
//
// Precedence: environment variables (CI secrets) > keystore.properties > defaults.
// When no usable keystore is present the release build stays unsigned instead of
// failing, and debug keeps using the standard Android debug key.
// ---------------------------------------------------------------------------
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}

fun secret(envKey: String, propKey: String, default: String? = null): String? =
    System.getenv(envKey)?.takeIf { it.isNotBlank() }
        ?: keystoreProperties.getProperty(propKey)?.takeIf { it.isNotBlank() }
        ?: default

val releaseStoreFile = rootProject.file(
    secret("VAPP_KEYSTORE_FILE", "storeFile", "keystore/android-release-key.jks").orEmpty()
)
val releaseStoreType = secret("VAPP_KEYSTORE_TYPE", "storeType", "JKS").orEmpty()
val releaseStorePassword = secret("VAPP_KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias = secret("VAPP_KEY_ALIAS", "keyAlias", "release_05fb86ba63f3")
val releaseKeyPassword = secret("VAPP_KEY_PASSWORD", "keyPassword") ?: releaseStorePassword
val hasReleaseKeystore = releaseStoreFile.isFile && !releaseStorePassword.isNullOrBlank()

android {
    namespace = "com.vapp.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vapp"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        vectorDrawables.useSupportLibrary = true
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = releaseStoreFile
                storeType = releaseStoreType
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    // Both build types deliberately share one signing identity (release key),
    // so debug and release builds are signed by the same certificate.
    val releaseSigning = if (hasReleaseKeystore) signingConfigs.getByName("release") else null

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isMinifyEnabled = false
            // Falls back to the default debug key only when no signing secrets
            // are available (e.g. fork PRs), so assembleDebug never fails.
            if (releaseSigning != null) signingConfig = releaseSigning
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )

            // Only wire the release key when it actually exists; otherwise Gradle
            // emits app-release-unsigned.apk instead of failing configuration.
            signingConfig = releaseSigning
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-Xjvm-default=all")
    }

    buildFeatures {
        viewBinding = true
    }

    lint {
        // Skeleton stage: keep lint informative, never block CI on style.
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}

dependencies {
    // The cloner core lives in the `vapp` library module.
    implementation(project(":vapp"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.material)

    // don't test
}
