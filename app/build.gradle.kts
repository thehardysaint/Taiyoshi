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

    // --- Signing: strict debug/release separation (docs/signing.md).
    //
    // Debug: platform debug keystore — temporary, auto-provisioned, never
    //        used for anything published.
    // Release: MUST use the persistent signing identity supplied via
    //        TAIYOSHI_STORE_* environment variables. A release build
    //        without them FAILS at packaging time unless the developer
    //        explicitly opts in with -Ptaiyoshi.allowUnsignedRelease=true
    //        for local experiments — no CI workflow sets that flag.
    val releaseEnv = mapOf(
        "storeFile" to System.getenv("TAIYOSHI_STORE_FILE"),
        "storePassword" to System.getenv("TAIYOSHI_STORE_PASSWORD"),
        "keyAlias" to System.getenv("TAIYOSHI_KEY_ALIAS"),
        "keyPassword" to System.getenv("TAIYOSHI_KEY_PASSWORD"),
    )
    val releaseSigningReady = releaseEnv.values.all { !it.isNullOrBlank() }
    val allowUnsignedRelease =
        (project.findProperty("taiyoshi.allowUnsignedRelease") as String?) == "true"

    signingConfigs {
        if (releaseSigningReady) {
            create("release") {
                storeFile = file(releaseEnv.getValue("storeFile")!!)
                storePassword = releaseEnv["storePassword"]
                keyAlias = releaseEnv["keyAlias"]
                keyPassword = releaseEnv["keyPassword"]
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

    if (!releaseSigningReady && !allowUnsignedRelease) {
        tasks.matching { it.name == "packageRelease" }.configureEach {
            doFirst {
                throw GradleException(
                    "Release signing is not configured. Set TAIYOSHI_STORE_FILE / " +
                        "TAIYOSHI_STORE_PASSWORD / TAIYOSHI_KEY_ALIAS / TAIYOSHI_KEY_PASSWORD " +
                        "(see docs/signing.md), or pass " +
                        "-Ptaiyoshi.allowUnsignedRelease=true for a local unsigned build.",
                )
            }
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
    // The ABI is read from AGP's default per-split file name
    // (e.g. app-arm64-v8a-release.apk / app-universal-release.apk);
    // renaming is idempotent so repeated configuration passes are safe.
    applicationVariants.configureEach {
        outputs.all {
            val output = this as BaseVariantOutputImpl
            if (!output.outputFileName.startsWith("Taiyoshi-")) {
                val defaultName = output.outputFileName
                val mapped = when {
                    defaultName.contains("armeabi-v7a") -> "armv7"
                    defaultName.contains("arm64-v8a") -> "arm64"
                    defaultName.contains("x86_64") -> "x86_64"
                    defaultName.contains("x86") -> "x86"
                    else -> "universal"
                }
                output.outputFileName = "Taiyoshi-$mapped.apk"
            }
        }
    }

    sourceSets {
        getByName("main") {
            // Native libraries produced by scripts/compile-native.sh via the
            // taiyoshi.native-engine convention plugin. They land in the
            // REPO-ROOT build/native-libs (rootDir), not app/build.
            jniLibs.srcDir(rootProject.layout.buildDirectory.dir("native-libs"))
        }
    }
}

dependencies {
    // Internal modules
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:database"))
    // TaiyoshiDatabase is a RoomDatabase; the composition root calls
    // database.close(), so Room's supertype must be on the app cp.
    implementation(libs.room.runtime)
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
    implementation(project(":feature:updates"))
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
