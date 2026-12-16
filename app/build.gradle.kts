plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.hvplayer.app"
    // compileSdk/targetSdk 34 for the MVP test build (proven with AGP 8.5.2).
    // Play Store requires targetSdk 36 for new apps from 31 Aug 2026 —
    // bump AGP + SDK before Play submission (see README).
    compileSdk = 34

    defaultConfig {
        applicationId = "com.hvplayer.app"
        // Android 7.0+: budget phones in PK/IN stay in. PiP needs API 26,
        // guarded at runtime.
        minSdk = 24
        targetSdk = 34
        versionCode = 16
        versionName = "0.4.0"
    }

    // Permanent signing: credentials ONLY from environment
    // (HV_KEYSTORE_PATH / HV_KEYSTORE_PASSWORD / HV_KEY_ALIAS /
    // HV_KEY_PASSWORD) — never committed. Local: ~/workspace/.secrets/
    // hv-signing.env loaded by build-hv.py. CI: GitHub secrets.
    // Both debug and release use the same permanent key when present,
    // so updates install over the old app without uninstall.
    signingConfigs {
        create("permanent") {
            val ksPath = System.getenv("HV_KEYSTORE_PATH")
            if (!ksPath.isNullOrBlank()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("HV_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("HV_KEY_ALIAS") ?: "hvplayer"
                keyPassword = System.getenv("HV_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Minify ON for size (<20MB target). Keep rules in
            // proguard-rules.pro. Signed with the permanent key
            // (env-provided, see signingConfigs above).
            if (!System.getenv("HV_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("permanent")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            if (!System.getenv("HV_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("permanent")
            }
            isMinifyEnabled = false
        }
    }

    // Split APKs by ABI keep each download small on budget phones.
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86_64")
            isUniversalApk = true
        }
    }

    lint {
        // Offline local toolchain has no lint-gradle artifact cached;
        // release APK must still build locally with the permanent key.
        checkReleaseBuilds = false
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // AndroidX Media3 (ExoPlayer). All Media3 artifacts share one version.
    // AC3/EAC3/DTS: Jellyfin's Media3 FFmpeg decoder extension
    // (org.jellyfin.media3, GPL-3.0, matches Media3 1.3.1). Native
    // libffmpegJNI.so includes ac3/eac3/dca decoders. Source:
    // https://github.com/jellyfin/jellyfin-androidx-media
    val media3Version = "1.3.1"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    implementation("androidx.media3:media3-exoplayer-dash:$media3Version")
    implementation("androidx.media3:media3-session:$media3Version")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.3.1+2")
}
