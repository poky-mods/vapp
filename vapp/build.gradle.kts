plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

// ---------------------------------------------------------------------------
// :vapp — the cloner core (virtualization engine).
//
// targetSdk is pinned to 28 on purpose. Note that a library's targetSdk is NOT
// honoured at runtime: Android reads targetSdkVersion from the installed APK,
// which is always :app's (35). The value documents engine intent and keeps the
// AAR correct for consumers that match it; the actual pre-29 behaviours the
// engine needs are requested explicitly in code (legacy external storage,
// hidden-API exemption, guest targetSdk spoofing). See docs/ARCHITECTURE.md.
// ---------------------------------------------------------------------------
android {
    namespace = "com.vapp.core"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        minSdk = 26
        targetSdk = 28

        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        // AIDL: the binder service layer (PMS/AMS) is defined in Stage 4+.
        aidl = true
        buildConfig = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging {
        // Guest native libraries are extracted and dlopen'd from the app's data
        // dir, which requires them to live uncompressed in the APK.
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // Kept intentionally tiny: the engine hooks the framework, not libraries.
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)

    // Pure-JVM tests only (paths, slot keying). No android mocks needed.
    testImplementation(libs.junit)
}
