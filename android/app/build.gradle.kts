import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.chaquo.python")
}

val repoRoot: File = rootProject.projectDir.parentFile
val pythonStageDirName = "python-src"

// Copy the shared Python core into a generated directory containing a `core`
// package, so Chaquopy can bundle `core.*` without exposing the whole repo.
val stagePythonCore = tasks.register<Sync>("stagePythonCore") {
    from(File(repoRoot, "core")) {
        include("*.py")
    }
    into(layout.buildDirectory.dir("$pythonStageDirName/core"))
}

tasks.configureEach {
    if (name.contains("Python") && name != stagePythonCore.name) {
        dependsOn(stagePythonCore)
    }
}

android {
    namespace = "io.github.mahansa.cliptool"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.mahansa.cliptool"
        minSdk = 24
        targetSdk = 35
        val releaseVersionName = providers.gradleProperty("cliptoolVersionName").orNull
            ?: System.getenv("CLIPTOOL_VERSION_NAME")
        val releaseVersionCode = (providers.gradleProperty("cliptoolVersionCode").orNull
            ?: System.getenv("CLIPTOOL_VERSION_CODE"))?.toIntOrNull()
        versionCode = releaseVersionCode ?: 1
        versionName = releaseVersionName?.takeIf { it.isNotBlank() } ?: "1.0.0"
    }

    // One APK per ABI (equivalent to ABI splits, but compatible with
    // Chaquopy's requirement for ndk.abiFilters).  Outputs:
    //   app-arm64-*.apk   -> arm64-v8a
    //   app-armv7-*.apk   -> armeabi-v7a
    flavorDimensions += "abi"
    productFlavors {
        create("arm64") {
            dimension = "abi"
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
        create("armv7") {
            dimension = "abi"
            ndk {
                abiFilters += "armeabi-v7a"
            }
        }
    }

    val keystorePath = System.getenv("CLIPTOOL_KEYSTORE_PATH")
    signingConfigs {
        if (!keystorePath.isNullOrBlank() && File(keystorePath).exists()) {
            create("release") {
                storeFile = File(keystorePath)
                storePassword = System.getenv("CLIPTOOL_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("CLIPTOOL_KEY_ALIAS")
                keyPassword = System.getenv("CLIPTOOL_KEY_PASSWORD")
            }
        }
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
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    sourceSets {
        getByName("main") {
            // Reuse the desktop dashboard directly from static/ as WebView assets.
            assets.srcDirs(File(repoRoot, "static"))
        }
    }

    packaging {
        // Extract native libraries on install so FFmpegKit's transitive
        // .so dependencies resolve from nativeLibraryDir on every device.
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

chaquopy {
    defaultConfig {
        version = "3.11"
        val buildPython = providers.gradleProperty("buildPython").orNull
            ?: System.getenv("CLIPTOOL_BUILD_PYTHON")
        if (!buildPython.isNullOrBlank()) {
            buildPython(buildPython)
        }
        pip {
            // Keep the APK lightweight: only pure-Python yt-dlp is needed.
            install("yt-dlp>=2026.10.26")
        }
    }
    sourceSets {
        getByName("main") {
            srcDir("build/$pythonStageDirName")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    // 16KB-compatible full-GPL FFmpeg (libx264 + MediaCodec + AAC + libass).
    implementation("com.antonkarpenko:ffmpeg-kit-full-gpl:3.0.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
