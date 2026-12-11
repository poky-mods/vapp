plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

// `vapp` is the core of the cloner: engine, patch pipeline, models.
// The app module must stay a thin shell that only consumes this library.
android {
    namespace = "com.vapp.core"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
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
        freeCompilerArgs += listOf("-Xjvm-default=all")
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    // `api` so consumers can use the core's public types without re-declaring them.
    api(libs.androidx.core.ktx)
}
