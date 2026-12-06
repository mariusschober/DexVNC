plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.mariusschober.dexvnc"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "io.github.mariusschober.dexvnc"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                // FLEXIBLE_PAGE_SIZES: 16 KB-aligned LOAD segments (NDK r27; default from r28).
                // Android 15+ warns about debuggable apps without them, and 16 KB-page devices need them.
                arguments += listOf("-DANDROID_STL=c++_static", "-DANDROID_ARM_NEON=TRUE", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
                cppFlags += listOf("-std=c++17")
            }
        }
    }

    buildTypes {
        debug {
            // Native code is always optimised: never judge latency on -O0.
            externalNativeBuild { cmake { arguments += "-DCMAKE_BUILD_TYPE=RelWithDebInfo" } }
            // scripts/deploy.sh starts the viewer with `am start`, which needs an exported activity.
            manifestPlaceholders["viewerExported"] = "true"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
            manifestPlaceholders["viewerExported"] = "false"
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { buildConfig = true }

    testOptions { unitTests.isReturnDefaultValues = true }

    packaging { jniLibs { useLegacyPackaging = false } }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    // SSH tunnel to VNC servers that listen on localhost only (see ssh/SshTunnel.kt).
    implementation("com.github.mwiede:jsch:2.28.9")
    testImplementation("junit:junit:4.13.2")
}
