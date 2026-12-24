import com.android.build.gradle.internal.api.BaseVariantOutputImpl

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    id("taiyoshi.native-engine")
}

android {
    namespace = "app.taiyoshi"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.taiyoshi"
        minSdk = 21
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    // --- Signing: supplied via env in CI (TAIYOSHI_STORE_FILE/…), optional locally
    val storeFilePath = System.getenv("TAIYOSHI_STORE_FILE")
        ?: (project.findProperty("taiyoshi.storeFile") as String?)
    signingConfigs {
        if (storeFilePath != null) {
            create("release") {
                storeFile = file(storeFilePath)
                storePassword = System.getenv("TAIYOSHI_STORE_PASSWORD")
                keyAlias = System.getenv("TAIYOSHI_KEY_ALIAS")
                keyPassword = System.getenv("TAIYOSHI_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            // Debug and release stay fully separate configurations.
            isMinifyEnabled = false
        }
    }

    // --- Mandatory multi-architecture split: 4 ABI APKs + genuine universal
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    // Artifact naming: Taiyoshi-armv7.apk, Taiyoshi-arm64.apk,
    // Taiyoshi-x86.apk, Taiyoshi-x86_64.apk, Taiyoshi-universal.apk
    applicationVariants.configureEach {
        outputs.all {
            val output = this as BaseVariantOutputImpl
            val abi = filters.firstOrNull()?.filterIdentifier ?: "all"
            val mapped = when (abi) {
                "armeabi-v7a" -> "armv7"
                "arm64-v8a" -> "arm64"
                "x86" -> "x86"
                "x86_64" -> "x86_64"
                "universal" -> "universal"
                else -> abi
            }
            output.outputFileName = "Taiyoshi-$mapped.apk"
        }
    }

    sourceSets {
        getByName("main") {
            // Native libraries produced by scripts/compile-native.sh via the
            // taiyoshi.native-engine convention plugin.
            jniLibs.srcDir(layout.buildDirectory.dir("native-libs"))
        }
    }
}

dependencies {
    // Internal modules
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:database"))
    implementation(project(":core:network"))
    implementation(project(":core:preferences"))
    implementation(project(":core:security"))
    implementation(project(":domain:extensions"))
    implementation(project(":domain:repositories"))
    implementation(project(":domain:compatibility"))
    implementation(project(":domain:updates"))
    implementation(project(":domain:creator"))
    implementation(project(":data"))

    implementation(project(":feature:home"))
    implementation(project(":feature:explore"))
    implementation(project(":feature:installed"))
    implementation(project(":feature:repositories"))
    implementation(project(":feature:creator"))
    implementation(project(":feature:settings"))

    // Jetpack
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.navigation.compose)
    implementation(libs.work.runtime.ktx)
    implementation(libs.coil.compose)

    // Debug tooling
    debugImplementation(libs.compose.ui.tooling)
}
